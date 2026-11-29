package sh.hnet.messages.diag

import android.app.Application
import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import android.telephony.CarrierConfigManager
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

data class DiagState(
    val busy: Boolean = false,
    val summary: List<String> = emptyList(),
    val reportName: String? = null,
)

/** Reads the probe and keeps one report file per app run in Download/MessagesDiag, rewritten after every reading. */
class DiagViewModel(application: Application) : AndroidViewModel(application) {

    private val resolver = application.contentResolver
    private val json = Json { prettyPrint = true }
    private var reportUri: Uri? = null
    private val reportName = "messages-diag_${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))}.json"

    private val _state = MutableStateFlow(DiagState())
    val state: StateFlow<DiagState> = _state.asStateFlow()

    fun read() {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                val sections = withContext(Dispatchers.IO) { MessagingProbe(getApplication()).run() }
                _state.update { it.copy(summary = summarize(sections)) }
                // A report deleted in Files since the last reading leaves a stale URI: one new file, then the error on screen rather than a crash
                val saved = runCatching { save(JsonObject(sections)) }.recoverCatching {
                    reportUri = null
                    save(JsonObject(sections))
                }
                saved.exceptionOrNull()?.let { e -> _state.update { it.copy(summary = it.summary + text(R.string.msg_summary_error, REPORT_DIR, "${e.javaClass.simpleName}: ${e.message}")) } }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    private fun text(@StringRes id: Int, vararg args: Any): String = getApplication<Application>().getString(id, *args)

    private fun JsonElement?.obj(key: String): JsonElement? = (this as? JsonObject)?.get(key)

    private fun JsonElement?.str(key: String): String? = (obj(key) as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content

    private fun JsonElement?.int(key: String): Int? = str(key)?.toIntOrNull()

    private fun yesNo(value: String?): String = when (value) {
        "true" -> text(R.string.label_yes)
        "false" -> text(R.string.label_no)
        null -> "?"
        else -> value
    }

    /** The sum of a histogram's counts for the keys [keep] accepts. */
    private fun JsonElement?.sumOf(keep: (String) -> Boolean): Int = (this as? JsonObject)?.entries?.filter { keep(it.key) }?.sumOf { (it.value as? JsonPrimitive)?.content?.toIntOrNull() ?: 0 } ?: 0

    /** Characters one part holds, from a sample that fits one part (the units used plus the units left). */
    private fun capacity(sample: JsonElement?): String = if (sample.int("parts") == 1) ((sample.int("codeUnits") ?: 0) + (sample.int("remaining") ?: 0)).toString() else "?"

    /** The facts that decide the design, one line each; everything else is in the report. A section without access says so. */
    private fun summarize(sections: Map<String, JsonElement>): List<String> = buildList {
        val device = sections["device"]
        add(text(R.string.msg_summary_android, device.str("release") ?: "?", listOfNotNull(device.str("sdk"), device.str("sdkMinor")).joinToString(".").ifEmpty { "?" }, device.str("display") ?: "?"))
        val apps = sections["apps"]
        add(text(R.string.msg_summary_apps, apps.str("defaultSms") ?: text(R.string.label_none), apps.str("defaultDialer") ?: text(R.string.label_none)))

        val subscriptions = sections["subscriptions"]
        if (subscriptions.str("skipped") != null) add(text(R.string.msg_summary_no_access, text(R.string.label_section_phone)))
        (subscriptions.obj("subscriptions") as? JsonArray)?.forEach { sub ->
            val slot = sub.str("slot") ?: "?"
            val ownNumber = sub.obj("ownNumber")
            val numbers = when {
                ownNumber.str("skipped") != null -> text(R.string.msg_summary_no_access, text(R.string.label_section_own_numbers))
                else -> (ownNumber as? JsonObject)?.entries?.filter { (it.value as? JsonPrimitive)?.content.let { kind -> kind != null && kind != "empty" && !kind.startsWith("error") } }
                    ?.joinToString { "${it.key}: ${(it.value as JsonPrimitive).content}" }?.ifEmpty { null } ?: text(R.string.label_none)
            }
            val config = sub.obj("carrierConfig").obj("messaging")
            add(text(R.string.msg_summary_sim, slot, sub.str("carrierName") ?: "?", numbers, yesNo(sub.str("dataEnabled")), yesNo(config.str(CarrierConfigManager.ImsSms.KEY_SMS_OVER_IMS_SUPPORTED_BOOL))))
            val maxSize = config.int(CarrierConfigManager.KEY_MMS_MAX_MESSAGE_SIZE_INT)?.let { (it / 1024).toString() } ?: "?"
            add(text(R.string.msg_summary_mms, slot, maxSize, config.str(CarrierConfigManager.KEY_MMS_MAX_IMAGE_WIDTH_INT) ?: "?", config.str(CarrierConfigManager.KEY_MMS_MAX_IMAGE_HEIGHT_INT) ?: "?", yesNo(config.str(CarrierConfigManager.KEY_MMS_GROUP_MMS_ENABLED_BOOL)), yesNo(config.str(CarrierConfigManager.KEY_MMS_SMS_DELIVERY_REPORT_ENABLED_BOOL)), yesNo(config.str(CarrierConfigManager.KEY_MMS_MMS_DELIVERY_REPORT_ENABLED_BOOL))))
        }

        val encoding = sections["encoding"]
        add(text(R.string.msg_summary_encoding, capacity(encoding.obj("ascii160")), capacity(encoding.obj("polish70"))))

        val messages = sections["messages"]
        if (messages.str("skipped") != null) add(text(R.string.msg_summary_no_access, text(R.string.label_section_messages)))
        else {
            val threads = messages.obj("threads")
            val groups = threads.obj("recipients").sumOf { it != "0" && it != "1" }
            val mms = messages.obj("mms")
            add(text(R.string.msg_summary_messages, threads.str("total") ?: "?", groups, threads.str("archived") ?: "?", messages.obj("sms").str("total") ?: "?", mms.str("total") ?: "?", mms.obj("types").obj("notificationInd").let { (it as? JsonPrimitive)?.content } ?: "0"))
            val sent = messages.obj("sms").obj("sent")
            add(text(R.string.msg_summary_sent, sent.str("total") ?: "?", sent.str("unicode") ?: "?", sent.str("withPolishLetters") ?: "?", sent.str("fewerPartsWithoutPolish") ?: "?"))
            val parts = (messages.obj("parts").obj("types") as? JsonObject)?.entries?.take(5)?.joinToString { "${it.key}: ${(it.value as JsonPrimitive).content}" }
            add(text(R.string.msg_summary_parts, parts?.ifEmpty { null } ?: text(R.string.label_none)))
        }

        val addresses = sections["addresses"]
        if (addresses.str("skipped") == null) {
            val kinds = addresses.obj("kinds")
            add(text(R.string.msg_summary_addresses, addresses.str("total") ?: "?", addresses.str("inContacts") ?: "?", kinds.sumOf { it == "alphanumeric" }, kinds.sumOf { it == "shortCode" }))
        }

        val codecs = sections["media"].obj("codecs")
        fun encodes(type: String): String = yesNo((codecs.obj(type).obj("encoders") as? JsonArray)?.isNotEmpty()?.toString())
        add(text(R.string.msg_summary_encoders, encodes("video/3gpp"), encodes("video/avc"), encodes("audio/3gpp")))
        add(text(R.string.msg_summary_bubbles, yesNo(sections["notifications"].str("bubblesEnabled"))))

        sections.forEach { (name, section) -> addErrors(name, section) }
    }

    /** Every section and subsection that failed, by its path in the report (the carrier configuration's own values are skipped). */
    private fun MutableList<String>.addErrors(path: String, element: JsonElement?) {
        when (element) {
            is JsonObject -> {
                (element["error"] as? JsonPrimitive)?.let { add(text(R.string.msg_summary_error, path, it.content)) }
                element.forEach { (key, value) -> if (key != "error" && key != "all") addErrors("$path.$key", value) }
            }
            is JsonArray -> element.forEachIndexed { index, value -> addErrors("$path[$index]", value) }
            else -> Unit
        }
    }

    private suspend fun save(report: JsonObject) = withContext(Dispatchers.IO) {
        val uri = reportUri ?: resolver.insert(
            MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, reportName)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                put(MediaStore.MediaColumns.RELATIVE_PATH, REPORT_DIR)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            },
        )?.also { reportUri = it } ?: error("MediaStore refused $reportName")
        resolver.openOutputStream(uri, "wt")!!.use { it.write(json.encodeToString(JsonObject.serializer(), report).toByteArray()) }
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        _state.update { it.copy(reportName = "$REPORT_DIR/$reportName") }
    }

    companion object {
        const val REPORT_DIR = "Download/MessagesDiag"
    }
}
