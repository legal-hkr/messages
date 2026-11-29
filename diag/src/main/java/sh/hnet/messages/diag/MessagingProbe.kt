package sh.hnet.messages.diag

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.PackageManager.PackageInfoFlags
import android.content.pm.PackageManager.ResolveInfoFlags
import android.content.pm.ShortcutManager
import android.database.Cursor
import android.media.MediaCodecList
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.provider.BlockedNumberContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.PhoneLookup
import android.provider.MediaStore
import android.provider.Settings
import android.provider.Telephony
import android.service.carrier.CarrierMessagingService
import android.telecom.TelecomManager
import android.telephony.CarrierConfigManager
import android.telephony.SmsManager
import android.telephony.SmsMessage
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.net.toUri
import java.lang.reflect.Modifier
import java.time.Instant
import java.time.ZoneId
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Reads what the phone and its carriers offer a messaging app, without the SMS role: SIM cards with the carrier's SMS and MMS configuration, how the
 * platform splits text into parts, the network, media encoders, notification features, the apps behind messaging, and counts from the messages and
 * contacts. Only counts, kinds and capabilities go into the report: no numbers, names, texts or dates of messages (the oldest year only).
 */
// MissingPermission: every call that needs a permission sits behind a granted() check of that permission, or in attempt() where the platform may refuse it.
// InlinedApi: constants newer than minSdk only name values in the report; an older phone simply never uses them
@SuppressLint("MissingPermission", "InlinedApi")
class MessagingProbe(private val context: Context) {

    private val pm = context.packageManager
    private val resolver = context.contentResolver
    private val telephony = context.getSystemService(TelephonyManager::class.java)
    private val subscriptionManager = context.getSystemService(SubscriptionManager::class.java)
    private val carrierConfigs = context.getSystemService(CarrierConfigManager::class.java)
    private val smsManager = context.getSystemService(SmsManager::class.java)
    private val roles = context.getSystemService(RoleManager::class.java)

    fun granted(permission: String): Boolean = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** Every section; a section that fails carries its error instead of stopping the others. */
    fun run(): Map<String, JsonElement> = linkedMapOf(
        "permissions" to section { permissions() },
        "device" to section { device() },
        "apps" to section { apps() },
        "subscriptions" to section { subscriptions() },
        "encoding" to section { encoding() },
        "network" to section { network() },
        "notifications" to section { notifications() },
        "media" to section { media() },
        "handlers" to section { handlers() },
        "packages" to section { packages() },
        "messages" to section { messages() },
        "addresses" to section { addresses() },
    )

    private fun section(block: () -> JsonElement): JsonElement = runCatching(block).getOrElse { e -> buildJsonObject { put("error", "${e.javaClass.simpleName}: ${e.message}") } }

    /** One value the platform may refuse (a system-only API, a missing permission): the value, or the refusal as text. */
    private fun attempt(block: () -> Any?): JsonElement = runCatching {
        when (val value = block()) {
            null -> JsonNull
            is Boolean -> JsonPrimitive(value)
            is Number -> JsonPrimitive(value)
            else -> JsonPrimitive(value.toString())
        }
    }.getOrElse { JsonPrimitive("error: ${it.javaClass.simpleName}: ${it.message}") }

    private fun skipped(permission: String) = buildJsonObject { put("skipped", "$permission not granted") }

    private fun permissions() = buildJsonObject { (PERMISSIONS + Manifest.permission.ACCESS_NETWORK_STATE).forEach { put(it, granted(it)) } }

    private fun device() = buildJsonObject {
        put("manufacturer", Build.MANUFACTURER)
        put("model", Build.MODEL)
        put("device", Build.DEVICE)
        put("release", Build.VERSION.RELEASE)
        put("sdk", Build.VERSION.SDK_INT)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) put("sdkMinor", Build.getMinorSdkVersion(Build.VERSION.SDK_INT_FULL))
        put("securityPatch", Build.VERSION.SECURITY_PATCH)
        put("display", Build.DISPLAY)
        putJsonObject("features") { FEATURES.forEach { put(it, pm.hasSystemFeature(it)) } }
        put("activeModems", telephony.activeModemCount)
        put("supportedModems", telephony.supportedModemCount)
        put("smsCapable", if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) telephony.isDeviceSmsCapable else @Suppress("DEPRECATION") telephony.isSmsCapable)
    }

    private fun apps() = buildJsonObject {
        put("defaultSms", Telephony.Sms.getDefaultSmsPackage(context))
        put("defaultDialer", context.getSystemService(TelecomManager::class.java).defaultDialerPackage)
        put("smsRoleAvailable", roles.isRoleAvailable(RoleManager.ROLE_SMS))
        put("canBlockNumbers", BlockedNumberContract.canCurrentUserBlockNumbers(context))
    }

    private fun subscriptions(): JsonElement {
        if (!granted(Manifest.permission.READ_PHONE_STATE)) return skipped(Manifest.permission.READ_PHONE_STATE)
        return buildJsonObject {
            put("activeCountMax", subscriptionManager.activeSubscriptionInfoCountMax)
            put("defaultSmsSubId", SubscriptionManager.getDefaultSmsSubscriptionId())
            put("defaultDataSubId", SubscriptionManager.getDefaultDataSubscriptionId())
            putJsonArray("subscriptions") { subscriptionManager.activeSubscriptionInfoList.orEmpty().forEach { add(section { subscription(it) }) } }
        }
    }

    private fun subscription(info: SubscriptionInfo): JsonObject {
        val id = info.subscriptionId
        val tm = telephony.createForSubscriptionId(id)
        val sms = smsManager.createForSubscriptionId(id)
        return buildJsonObject {
            put("id", id)
            put("slot", info.simSlotIndex)
            put("embedded", info.isEmbedded)
            put("opportunistic", info.isOpportunistic)
            put("carrierName", info.carrierName?.toString())
            put("mcc", info.mccString)
            put("mnc", info.mncString)
            put("countryIso", info.countryIso)
            put("carrierId", info.carrierId)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                putJsonArray("serviceCapabilities") { info.serviceCapabilities.sorted().forEach { add(Names.value(it, SERVICE_CAPABILITIES)) } }
            }
            put("simOperator", tm.simOperatorName)
            put("networkOperator", tm.networkOperatorName)
            put("networkCountryIso", tm.networkCountryIso)
            put("roaming", tm.isNetworkRoaming)
            put("dataNetwork", attempt { Names.value(tm.dataNetworkType, NETWORK_TYPES) })
            put("dataEnabled", attempt { tm.isDataEnabled })
            put("dataRoamingEnabled", attempt { tm.isDataRoamingEnabled })
            // The user agent and its profile go into every MMS request the system's MmsService makes
            put("mmsUserAgent", tm.mmsUserAgent)
            put("mmsUaProfUrl", tm.mmsUAProfUrl)
            put("ownNumber", section { ownNumber(id) })
            // System-only for apps that aren't the carrier's: kept to see what the platform answers
            put("hasSmsc", attempt { !sms.smscAddress.isNullOrEmpty() })
            put("smsCapacityOnIcc", attempt { sms.smsCapacityOnIcc })
            put("carrierConfig", section { carrierConfig(id) })
        }
    }

    /** Whether each source knows the SIM's own number (group MMS leaves it out of the recipients), and only its kind, never the number. */
    private fun ownNumber(subId: Int): JsonElement {
        if (!granted(Manifest.permission.READ_PHONE_NUMBERS)) return skipped(Manifest.permission.READ_PHONE_NUMBERS)
        return buildJsonObject { NUMBER_SOURCES.forEach { (source, name) -> put(name, attempt { Names.addressKind(subscriptionManager.getPhoneNumber(subId, source)) }) } }
    }

    private fun carrierConfig(subId: Int): JsonElement {
        // Every key the platform publishes, read for this subscription: the one-argument getConfigForSubId is deprecated and getDefaultConfig is a system API, so the keys come from the public KEY_ constants of CarrierConfigManager and its nested classes
        // Each key's value with its constant's name: the MMS keys keep MmsConfig's old values ("maxMessageSize", "enableGroupMms"), so the type and the topic come from the name
        val fields = (listOf(CarrierConfigManager::class.java) + CarrierConfigManager::class.java.classes).flatMap { type ->
            type.fields.filter { it.name.startsWith("KEY_") && !it.name.endsWith("_PREFIX") && it.type == String::class.java && Modifier.isStatic(it.modifiers) }.mapNotNull { f -> (f.get(null) as? String)?.let { it to f.name } }
        }.toMap()
        val all = dump(carrierConfigs.getConfigForSubId(subId, *fields.keys.toTypedArray()), fields)
        return buildJsonObject {
            // The system's MmsService reads its settings from the KEY_MMS_ keys; the SMS keys and ImsSms's say how SMS go out
            put("messaging", JsonObject(all.filterKeys { key -> Names.isMessagingKey(fields[key] ?: key) }))
            put("all", all)
        }
    }

    /**
     * The whole configuration, each value read with the getter its constant's name names, else its key's suffix, else the getter that answers for it;
     * a value no getter reads (a null) is listed as "?".
     */
    private fun dump(bundle: PersistableBundle, fields: Map<String, String>): JsonObject = buildJsonObject {
        bundle.keySet().sorted().forEach { key ->
            val kind = listOfNotNull(fields[key]?.lowercase(), key).map(Names::configKind).firstOrNull { it != Names.ConfigKind.UNKNOWN } ?: probeKind(bundle, key)
            when (kind) {
                Names.ConfigKind.BOOL -> put(key, bundle.getBoolean(key))
                Names.ConfigKind.INT -> put(key, bundle.getInt(key))
                Names.ConfigKind.LONG -> put(key, bundle.getLong(key))
                Names.ConfigKind.DOUBLE -> put(key, bundle.getDouble(key))
                Names.ConfigKind.STRING -> put(key, bundle.getString(key))
                Names.ConfigKind.STRING_ARRAY -> put(key, bundle.getStringArray(key)?.let { a -> JsonArray(a.map { JsonPrimitive(it) }) } ?: JsonNull)
                Names.ConfigKind.INT_ARRAY -> put(key, bundle.getIntArray(key)?.let { a -> JsonArray(a.map { JsonPrimitive(it) }) } ?: JsonNull)
                Names.ConfigKind.LONG_ARRAY -> put(key, bundle.getLongArray(key)?.let { a -> JsonArray(a.map { JsonPrimitive(it) }) } ?: JsonNull)
                Names.ConfigKind.BOOL_ARRAY -> put(key, bundle.getBooleanArray(key)?.let { a -> JsonArray(a.map { JsonPrimitive(it) }) } ?: JsonNull)
                Names.ConfigKind.BUNDLE -> put(key, bundle.getPersistableBundle(key)?.let { dump(it, emptyMap()) } ?: JsonNull)
                Names.ConfigKind.UNKNOWN -> put(key, "?")
            }
        }
    }

    /** A value's type found by its getters: a typed getter answers with its default for another type, so two different defaults that both come back mean "not this type". */
    private fun probeKind(bundle: PersistableBundle, key: String): Names.ConfigKind = when {
        bundle.getBoolean(key, false) == bundle.getBoolean(key, true) -> Names.ConfigKind.BOOL
        bundle.getInt(key, 0) == bundle.getInt(key, 1) -> Names.ConfigKind.INT
        bundle.getLong(key, 0L) == bundle.getLong(key, 1L) -> Names.ConfigKind.LONG
        bundle.getDouble(key, 0.0) == bundle.getDouble(key, 1.0) -> Names.ConfigKind.DOUBLE
        bundle.getString(key) != null -> Names.ConfigKind.STRING
        bundle.getStringArray(key) != null -> Names.ConfigKind.STRING_ARRAY
        bundle.getIntArray(key) != null -> Names.ConfigKind.INT_ARRAY
        bundle.getLongArray(key) != null -> Names.ConfigKind.LONG_ARRAY
        bundle.getBooleanArray(key) != null -> Names.ConfigKind.BOOL_ARRAY
        bundle.getPersistableBundle(key) != null -> Names.ConfigKind.BUNDLE
        else -> Names.ConfigKind.UNKNOWN
    }

    /**
     * How the platform counts and splits sample texts: the parts, code units and the encoding. A Polish letter outside the GSM alphabet turns the whole
     * message into UCS-2; "withoutPolish" is the count with only the Polish letters replaced, as an option to drop them would send it, and "7bitOnly" the
     * platform's count with every character outside GSM replaced. A phone configured to force 7-bit translates the letters itself, which the counts show.
     */
    private fun encoding() = buildJsonObject {
        SAMPLES.forEach { (name, text) ->
            putJsonObject(name) {
                val counted = SmsMessage.calculateLength(text, false)
                val sevenBit = SmsMessage.calculateLength(text, true)
                put("chars", text.length)
                put("parts", counted[0])
                put("codeUnits", counted[1])
                put("remaining", counted[2])
                put("encoding", Names.value(counted[3], ENCODINGS))
                put("partsWithoutPolish", SmsMessage.calculateLength(Names.withoutPolishLetters(text), false)[0])
                put("parts7bitOnly", sevenBit[0])
                put("remaining7bitOnly", sevenBit[2])
                put("divided", smsManager.divideMessage(text).size)
            }
        }
    }

    private fun network() = buildJsonObject {
        put("airplaneMode", Settings.Global.getInt(resolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1)
        if (!granted(Manifest.permission.ACCESS_NETWORK_STATE)) {
            put("skipped", "${Manifest.permission.ACCESS_NETWORK_STATE} not granted")
            return@buildJsonObject
        }
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val caps = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
        put("active", caps?.let { c ->
            buildJsonObject {
                putJsonArray("transports") { TRANSPORTS.filter { c.hasTransport(it.first) }.forEach { add(it.second) } }
                putJsonArray("capabilities") { c.capabilities.sorted().forEach { add(Names.value(it, NET_CAPABILITIES)) } }
            }
        } ?: JsonNull)
    }

    private fun notifications() = buildJsonObject {
        put("bubblesEnabled", context.getSystemService(NotificationManager::class.java).areBubblesEnabled())
        val shortcuts = context.getSystemService(ShortcutManager::class.java)
        put("maxShortcutsPerActivity", shortcuts.maxShortcutCountPerActivity)
        put("shortcutRateLimiting", shortcuts.isRateLimitingActive)
    }

    /** Encoders and decoders for the formats an MMS carries (H.263 and AMR are MMS's own), and the photo picker's limit. */
    private fun media() = buildJsonObject {
        val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filterNot { it.isAlias }
        putJsonObject("codecs") {
            MEDIA_TYPES.forEach { type ->
                val supporting = codecs.filter { info -> info.supportedTypes.any { it.equals(type, ignoreCase = true) } }
                putJsonObject(type) {
                    putJsonArray("encoders") { supporting.filter { it.isEncoder }.forEach { add(if (it.isHardwareAccelerated) "${it.name} (hw)" else it.name) } }
                    put("decoders", supporting.count { !it.isEncoder })
                }
            }
        }
        put("pickImagesMaxLimit", MediaStore.getPickImagesMaxLimit())
    }

    private fun handlers() = buildJsonObject {
        val intents = linkedMapOf(
            "sendToSmsto" to Intent(Intent.ACTION_SENDTO, "smsto:123".toUri()),
            "sendToSms" to Intent(Intent.ACTION_SENDTO, "sms:123".toUri()),
            "sendToMmsto" to Intent(Intent.ACTION_SENDTO, "mmsto:123".toUri()),
            "sendToMms" to Intent(Intent.ACTION_SENDTO, "mms:123".toUri()),
            "viewSms" to Intent(Intent.ACTION_VIEW, "sms:123".toUri()),
            "viewConversations" to Intent(Intent.ACTION_VIEW).setType(MMS_SMS_DIR_TYPE),
            "sendText" to Intent(Intent.ACTION_SEND).setType("text/plain"),
            "sendImage" to Intent(Intent.ACTION_SEND).setType("image/jpeg"),
            "sendMultipleImages" to Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/*"),
            "imageCapture" to Intent(MediaStore.ACTION_IMAGE_CAPTURE),
            "videoCapture" to Intent(MediaStore.ACTION_VIDEO_CAPTURE),
            "recordSound" to Intent(MediaStore.Audio.Media.RECORD_SOUND_ACTION),
            "pickImages" to Intent(MediaStore.ACTION_PICK_IMAGES),
            "getContent" to Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),
            "pickContact" to Intent(Intent.ACTION_PICK).setType(Contacts.CONTENT_TYPE),
            "pickPhone" to Intent(Intent.ACTION_PICK).setType(Phone.CONTENT_TYPE),
            "insertContact" to Intent(Intent.ACTION_INSERT).setType(Contacts.CONTENT_TYPE),
            "dial" to Intent(Intent.ACTION_DIAL, "tel:123".toUri()),
            "respondViaSmsSettings" to Intent(TelecomManager.ACTION_SHOW_RESPOND_VIA_SMS_SETTINGS),
            "blockedNumbers" to context.getSystemService(TelecomManager::class.java).createManageBlockedNumbersIntent(),
            "defaultApps" to Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
            "wirelessSettings" to Intent(Settings.ACTION_WIRELESS_SETTINGS),
        )
        putJsonObject("activities") {
            intents.forEach { (name, intent) ->
                putJsonObject(name) {
                    put("action", intent.action)
                    put("default", pm.resolveActivity(intent, ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))?.activityInfo?.let { "${it.packageName}/${it.name}" })
                    putJsonArray("all") { pm.queryIntentActivities(intent, ResolveInfoFlags.of(0)).forEach { add("${it.activityInfo.packageName}/${it.activityInfo.name}") } }
                }
            }
        }
        putJsonObject("services") {
            // Messaging apps declare RESPOND_VIA_MESSAGE with the sms/smsto/mms/mmsto schemes, and an intent without data matches none of them
            val services = linkedMapOf(TelephonyManager.ACTION_RESPOND_VIA_MESSAGE to Intent(TelephonyManager.ACTION_RESPOND_VIA_MESSAGE, "smsto:123".toUri()), CarrierMessagingService.SERVICE_INTERFACE to Intent(CarrierMessagingService.SERVICE_INTERFACE))
            services.forEach { (action, intent) ->
                putJsonArray(action) {
                    pm.queryIntentServices(intent, ResolveInfoFlags.of(PackageManager.GET_META_DATA.toLong())).forEach { r ->
                        addJsonObject {
                            put("service", "${r.serviceInfo.packageName}/${r.serviceInfo.name}")
                            put("permission", r.serviceInfo.permission)
                            putJsonArray("metaData") { r.serviceInfo.metaData?.keySet()?.sorted()?.forEach { add(it) } }
                        }
                    }
                }
            }
        }
        putJsonObject("receivers") {
            receiverIntents().forEach { (name, intent) ->
                putJsonArray(name) {
                    pm.queryBroadcastReceivers(intent, ResolveInfoFlags.of(0)).forEach { r -> add("${r.activityInfo.packageName}/${r.activityInfo.name}" + (r.activityInfo.permission?.let { " [$it]" } ?: "")) }
                }
            }
        }
    }

    /** The broadcasts a default SMS app takes (the *_DELIVER ones), the ones every app may hear, and the system's around them. */
    private fun receiverIntents(): Map<String, Intent> = linkedMapOf(
        "smsDeliver" to Intent(Telephony.Sms.Intents.SMS_DELIVER_ACTION),
        "smsReceived" to Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION),
        "wapPushDeliverMms" to Intent(Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION).setType(MMS_MIME_TYPE),
        "wapPushReceivedMms" to Intent(Telephony.Sms.Intents.WAP_PUSH_RECEIVED_ACTION).setType(MMS_MIME_TYPE),
        "cellBroadcast" to Intent(SMS_CB_RECEIVED_ACTION),
        "simFull" to Intent(Telephony.Sms.Intents.SIM_FULL_ACTION),
        "smsRejected" to Intent(Telephony.Sms.Intents.SMS_REJECTED_ACTION),
        "defaultSmsChanged" to Intent(Telephony.Sms.Intents.ACTION_DEFAULT_SMS_PACKAGE_CHANGED),
        "externalProviderChange" to Intent(Telephony.Sms.Intents.ACTION_EXTERNAL_PROVIDER_CHANGE),
    )

    /** The system's messaging parts and the usual messaging apps: installed for this user, enabled, version. */
    private fun packages() = buildJsonObject {
        val flags = PackageInfoFlags.of((PackageManager.MATCH_DISABLED_COMPONENTS or PackageManager.MATCH_UNINSTALLED_PACKAGES).toLong())
        PACKAGES.forEach { name ->
            val info = runCatching { pm.getPackageInfo(name, flags) }.getOrNull()
            put(name, info?.let {
                buildJsonObject {
                    put("versionName", it.versionName)
                    put("versionCode", it.longVersionCode)
                    val app = it.applicationInfo
                    put("installedForUser", app?.let { a -> a.flags and ApplicationInfo.FLAG_INSTALLED != 0 })
                    put("system", app?.let { a -> a.flags and ApplicationInfo.FLAG_SYSTEM != 0 })
                    put("enabled", app?.enabled)
                    put("enabledSetting", attempt { Names.value(pm.getApplicationEnabledSetting(name), ENABLED_SETTINGS) })
                }
            } ?: JsonNull)
        }
    }

    // --- Messages: counts only ---

    /** A cursor row read by column name; a column the provider lacks reads as null. */
    private class Row(private val cursor: Cursor) {
        private val index = cursor.columnNames.withIndex().associate { it.value to it.index }
        fun long(column: String): Long? = index[column]?.takeUnless { cursor.isNull(it) }?.let { cursor.getLong(it) }
        fun int(column: String): Int? = long(column)?.toInt()
        fun string(column: String): String? = index[column]?.takeUnless { cursor.isNull(it) }?.let { cursor.getString(it) }
    }

    private class Counts {
        private val map = mutableMapOf<String, Int>()
        fun add(key: String) = map.merge(key, 1, Int::plus)
        fun json() = buildJsonObject { Names.histogram(map).forEach { (k, v) -> put(k, v) } }
    }

    /** The provider's columns, from a query that matches nothing. */
    private fun columns(uri: Uri): List<String> = resolver.query(uri, null, "0", null, null)?.use { it.columnNames.sorted() }.orEmpty()

    /** Reads [wanted] columns that exist, row by row; returns all the provider's columns for the report. */
    private fun scan(uri: Uri, wanted: List<String>, sort: String? = null, limit: Int = Int.MAX_VALUE, row: (Row) -> Unit): List<String> {
        val columns = columns(uri)
        val projection = wanted.filter { it in columns }.toTypedArray()
        if (projection.isEmpty()) return columns
        resolver.query(uri, projection, null, null, sort)?.use { c ->
            val r = Row(c)
            var read = 0
            while (read < limit && c.moveToNext()) {
                row(r)
                read++
            }
        }
        return columns
    }

    private fun stats(values: List<Long>): JsonElement = Names.stats(values)?.let {
        buildJsonObject {
            put("count", it.count)
            put("median", it.median)
            put("p90", it.p90)
            put("max", it.max)
        }
    } ?: JsonNull

    private fun year(millis: Long): Int? = if (millis == Long.MAX_VALUE) null else Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).year

    private fun messages(): JsonElement {
        if (!granted(Manifest.permission.READ_SMS)) return skipped(Manifest.permission.READ_SMS)
        return buildJsonObject {
            put("threads", section { threads() })
            put("sms", section { sms() })
            put("mms", section { mms() })
            put("parts", section { parts() })
            put("mmsAddresses", section { mmsAddresses() })
        }
    }

    private fun threads(): JsonElement {
        var total = 0
        var archived = 0
        var unread = 0
        var withError = 0
        var withAttachment = 0
        val recipients = Counts()
        val types = Counts()
        val sizes = mutableListOf<Long>()
        val uri = Telephony.Threads.CONTENT_URI.buildUpon().appendQueryParameter("simple", "true").build()
        val columns = scan(uri, listOf("recipient_ids", "message_count", "read", "archived", "error", "has_attachment", "type")) { r ->
            total++
            recipients.add(Names.bucket(r.string("recipient_ids").orEmpty().split(' ').count { it.isNotBlank() }))
            types.add(r.int("type")?.toString() ?: "none")
            r.long("message_count")?.let(sizes::add)
            if (r.int("archived") == 1) archived++
            if (r.int("read") == 0) unread++
            if ((r.int("error") ?: 0) != 0) withError++
            if (r.int("has_attachment") == 1) withAttachment++
        }
        return buildJsonObject {
            put("total", total)
            put("archived", archived)
            put("unread", unread)
            put("withError", withError)
            put("withAttachment", withAttachment)
            put("recipients", recipients.json())
            put("types", types.json())
            put("messagesPerThread", stats(sizes))
            putJsonArray("columns") { columns.forEach { add(it) } }
        }
    }

    private fun sms(): JsonElement {
        var total = 0
        var unread = 0
        var unseen = 0
        var locked = 0
        var withServiceCenter = 0
        var withSubject = 0
        var withDateSent = 0
        var replyPath = 0
        var sent = 0
        var sentUnicode = 0
        var sentPolish = 0
        var sentMultipart = 0
        var sentFewerPartsWithoutPolish = 0
        var oldest = Long.MAX_VALUE
        val types = Counts()
        val statuses = Counts()
        val errors = Counts()
        val subs = Counts()
        val creators = Counts()
        val receivedEncodings = Counts()
        val lengths = mutableListOf<Long>()
        val wanted = listOf("type", "status", "read", "seen", "locked", "error_code", "sub_id", "creator", "service_center", "subject", "body", "date", "date_sent", "reply_path_present")
        val columns = scan(Telephony.Sms.CONTENT_URI, wanted) { r ->
            total++
            val type = r.int("type")
            types.add(type?.let { Names.value(it, SMS_TYPES) } ?: "none")
            statuses.add(r.int("status")?.let { Names.value(it, SMS_STATUSES) } ?: "none")
            if (r.int("read") == 0) unread++
            if (r.int("seen") == 0) unseen++
            if (r.int("locked") == 1) locked++
            r.int("error_code")?.takeIf { it != 0 && it != -1 }?.let { errors.add(it.toString()) }
            subs.add(r.int("sub_id")?.toString() ?: "none")
            creators.add(r.string("creator") ?: "none")
            if (!r.string("service_center").isNullOrEmpty()) withServiceCenter++
            if (!r.string("subject").isNullOrEmpty()) withSubject++
            if ((r.long("date_sent") ?: 0L) > 0L) withDateSent++
            if (r.int("reply_path_present") == 1) replyPath++
            r.long("date")?.takeIf { it > 0 }?.let { oldest = minOf(oldest, it) }
            // The text itself is only measured here and never kept
            val body = r.string("body").orEmpty()
            lengths += body.length.toLong()
            val counted = SmsMessage.calculateLength(body, false)
            when (type) {
                Telephony.TextBasedSmsColumns.MESSAGE_TYPE_SENT -> {
                    sent++
                    if (counted[3] == SmsMessage.ENCODING_16BIT) sentUnicode++
                    if (Names.hasPolishLetters(body)) {
                        sentPolish++
                        if (SmsMessage.calculateLength(Names.withoutPolishLetters(body), false)[0] < counted[0]) sentFewerPartsWithoutPolish++
                    }
                    if (counted[0] > 1) sentMultipart++
                }
                // The provider keeps the decoded text, not the sender's encoding: this is how the text would go out if sent from here
                Telephony.TextBasedSmsColumns.MESSAGE_TYPE_INBOX -> receivedEncodings.add(Names.value(counted[3], ENCODINGS))
            }
        }
        return buildJsonObject {
            put("total", total)
            put("oldestYear", year(oldest))
            put("types", types.json())
            put("statuses", statuses.json())
            put("unread", unread)
            put("unseen", unseen)
            put("locked", locked)
            put("errorCodes", errors.json())
            put("subIds", subs.json())
            put("creators", creators.json())
            put("withServiceCenter", withServiceCenter)
            put("withSubject", withSubject)
            put("withDateSent", withDateSent)
            put("withReplyPath", replyPath)
            put("lengths", stats(lengths))
            putJsonObject("sent") {
                put("total", sent)
                put("unicode", sentUnicode)
                put("withPolishLetters", sentPolish)
                put("multipart", sentMultipart)
                put("fewerPartsWithoutPolish", sentFewerPartsWithoutPolish)
            }
            put("receivedEncodingsIfResent", receivedEncodings.json())
            putJsonArray("columns") { columns.forEach { add(it) } }
        }
    }

    private fun mms(): JsonElement {
        var total = 0
        var unread = 0
        var unseen = 0
        var locked = 0
        var textOnly = 0
        var withSubject = 0
        var oldest = Long.MAX_VALUE
        val boxes = Counts()
        val types = Counts()
        val statuses = Counts()
        val responses = Counts()
        val retrieves = Counts()
        val deliveryReports = Counts()
        val readReports = Counts()
        val subs = Counts()
        val creators = Counts()
        val sizes = mutableListOf<Long>()
        val wanted = listOf("msg_box", "m_type", "st", "resp_st", "retr_st", "d_rpt", "rr", "m_size", "sub_id", "creator", "text_only", "sub", "read", "seen", "locked", "date")
        val columns = scan(Telephony.Mms.CONTENT_URI, wanted) { r ->
            total++
            boxes.add(r.int("msg_box")?.let { Names.value(it, MMS_BOXES) } ?: "none")
            types.add(r.int("m_type")?.let { Names.value(it, MMS_TYPES) } ?: "none")
            statuses.add(r.int("st")?.toString() ?: "none")
            responses.add(r.int("resp_st")?.toString() ?: "none")
            retrieves.add(r.int("retr_st")?.toString() ?: "none")
            deliveryReports.add(r.int("d_rpt")?.toString() ?: "none")
            readReports.add(r.int("rr")?.toString() ?: "none")
            subs.add(r.int("sub_id")?.toString() ?: "none")
            creators.add(r.string("creator") ?: "none")
            r.long("m_size")?.takeIf { it > 0 }?.let(sizes::add)
            if (r.int("text_only") == 1) textOnly++
            if (!r.string("sub").isNullOrEmpty()) withSubject++
            if (r.int("read") == 0) unread++
            if (r.int("seen") == 0) unseen++
            if (r.int("locked") == 1) locked++
            // MMS keeps its date in seconds
            r.long("date")?.takeIf { it > 0 }?.let { oldest = minOf(oldest, it * 1000) }
        }
        return buildJsonObject {
            put("total", total)
            put("oldestYear", year(oldest))
            put("boxes", boxes.json())
            put("types", types.json())
            put("statuses", statuses.json())
            put("responseStatuses", responses.json())
            put("retrieveStatuses", retrieves.json())
            put("deliveryReports", deliveryReports.json())
            put("readReports", readReports.json())
            put("subIds", subs.json())
            put("creators", creators.json())
            put("sizes", stats(sizes))
            put("textOnly", textOnly)
            put("withSubject", withSubject)
            put("unread", unread)
            put("unseen", unseen)
            put("locked", locked)
            putJsonArray("columns") { columns.forEach { add(it) } }
        }
    }

    /** MMS parts: content types, charsets, and the file sizes of media (a few hundred measured). */
    private fun parts(): JsonElement {
        var total = 0
        var withFile = 0
        val types = Counts()
        val charsets = Counts()
        val mediaSizes = mutableMapOf<String, MutableList<Long>>()
        var measured = 0
        val columns = scan(MMS_PART_URI, listOf("_id", "ct", "chset", "_data")) { r ->
            total++
            val type = r.string("ct")?.lowercase() ?: "none"
            types.add(type)
            charsets.add(r.int("chset")?.toString() ?: "none")
            if (!r.string("_data").isNullOrEmpty()) withFile++
            val kind = type.substringBefore('/')
            val id = r.long("_id")
            if (id != null && kind in MEDIA_KINDS && measured < MAX_MEASURED) {
                measured++
                runCatching { resolver.openFileDescriptor(Uri.withAppendedPath(MMS_PART_URI, id.toString()), "r")?.use { it.statSize } }.getOrNull()
                    ?.takeIf { it >= 0 }?.let { mediaSizes.getOrPut(kind) { mutableListOf() } += it }
            }
        }
        return buildJsonObject {
            put("total", total)
            put("withFile", withFile)
            put("types", types.json())
            put("charsets", charsets.json())
            putJsonObject("mediaSizes") { mediaSizes.toSortedMap().forEach { (kind, sizes) -> put(kind, stats(sizes)) } }
            putJsonArray("columns") { columns.forEach { add(it) } }
        }
    }

    /** Recipients of the newest MMS: how many per message (group MMS), the address types and kinds, never the addresses. */
    private fun mmsAddresses(): JsonElement {
        val ids = mutableListOf<Long>()
        scan(Telephony.Mms.CONTENT_URI, listOf("_id"), sort = "date DESC", limit = MAX_MMS_ADDRESSED) { r -> r.long("_id")?.let(ids::add) }
        val perMessage = Counts()
        val types = Counts()
        val kinds = Counts()
        val charsets = Counts()
        var columns = emptyList<String>()
        ids.forEach { id ->
            var others = 0
            columns = scan("content://mms/$id/addr".toUri(), listOf("type", "address", "charset")) { r ->
                val type = r.int("type")
                types.add(type?.let { Names.value(it, MMS_ADDRESS_TYPES) } ?: "none")
                kinds.add(Names.addressKind(r.string("address")))
                charsets.add(r.int("charset")?.toString() ?: "none")
                if (type == PDU_TO || type == PDU_CC || type == PDU_BCC) others++
            }
            perMessage.add(Names.bucket(others))
        }
        return buildJsonObject {
            put("messages", ids.size)
            put("recipientsPerMessage", perMessage.json())
            put("types", types.json())
            put("kinds", kinds.json())
            put("charsets", charsets.json())
            putJsonArray("columns") { columns.forEach { add(it) } }
        }
    }

    /** Every address in the conversations (the provider's canonical addresses): kinds, and how many numbers are in the contacts. */
    private fun addresses(): JsonElement {
        if (!granted(Manifest.permission.READ_SMS)) return skipped(Manifest.permission.READ_SMS)
        val contacts = granted(Manifest.permission.READ_CONTACTS)
        var total = 0
        var looked = 0
        var inContacts = 0
        val kinds = Counts()
        scan(CANONICAL_ADDRESSES_URI, listOf("address")) { r ->
            total++
            val address = r.string("address")
            val kind = Names.addressKind(address)
            kinds.add(kind)
            if (contacts && address != null && (kind == "international" || kind == "national" || kind == "shortCode") && looked < MAX_LOOKUPS) {
                looked++
                // Caught here: an error's message could carry the lookup's URI, and so the number, into the report
                val found = runCatching { resolver.query(Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(address)), arrayOf(PhoneLookup._ID), null, null, null)?.use { it.count > 0 } == true }.getOrDefault(false)
                if (found) inContacts++
            }
        }
        return buildJsonObject {
            put("total", total)
            put("kinds", kinds.json())
            if (contacts) {
                put("numbersLookedUp", looked)
                put("inContacts", inContacts)
                put("contactsWithNumber", resolver.query(Contacts.CONTENT_URI, arrayOf(Contacts._ID), "${Contacts.HAS_PHONE_NUMBER} = 1", null, null)?.use { it.count })
            } else {
                put("contacts", skipped(Manifest.permission.READ_CONTACTS))
            }
        }
    }

    companion object {
        /** Asked for at run time; ACCESS_NETWORK_STATE is granted at install. */
        val PERMISSIONS = listOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_PHONE_NUMBERS, Manifest.permission.READ_SMS, Manifest.permission.READ_CONTACTS)

        private const val MMS_MIME_TYPE = "application/vnd.wap.mms-message"
        private const val MMS_SMS_DIR_TYPE = "vnd.android-dir/mms-sms"

        /** Cell broadcasts' action (emergency alerts); its constant isn't public. */
        private const val SMS_CB_RECEIVED_ACTION = "android.provider.Telephony.SMS_CB_RECEIVED"

        private val MMS_PART_URI = "content://mms/part".toUri()
        private val CANONICAL_ADDRESSES_URI = "content://mms-sms/canonical-addresses".toUri()

        private const val MAX_MEASURED = 300
        private const val MAX_MMS_ADDRESSED = 300
        private const val MAX_LOOKUPS = 2000
        private val MEDIA_KINDS = setOf("image", "video", "audio")

        /** MMS address types from the PDU headers (OMA MMS encapsulation). */
        private const val PDU_FROM = 0x89
        private const val PDU_TO = 0x97
        private const val PDU_CC = 0x82
        private const val PDU_BCC = 0x81
        private val MMS_ADDRESS_TYPES = listOf(PDU_FROM to "from", PDU_TO to "to", PDU_CC to "cc", PDU_BCC to "bcc")

        /** MMS message types from the PDU headers (X-Mms-Message-Type). */
        private val MMS_TYPES = listOf(
            0x80 to "sendReq",
            0x81 to "sendConf",
            0x82 to "notificationInd",
            0x83 to "notifyRespInd",
            0x84 to "retrieveConf",
            0x85 to "acknowledgeInd",
            0x86 to "deliveryInd",
            0x87 to "readRecInd",
            0x88 to "readOrigInd",
        )

        private val MMS_BOXES = listOf(
            Telephony.BaseMmsColumns.MESSAGE_BOX_ALL to "all",
            Telephony.BaseMmsColumns.MESSAGE_BOX_INBOX to "inbox",
            Telephony.BaseMmsColumns.MESSAGE_BOX_SENT to "sent",
            Telephony.BaseMmsColumns.MESSAGE_BOX_DRAFTS to "drafts",
            Telephony.BaseMmsColumns.MESSAGE_BOX_OUTBOX to "outbox",
            Telephony.BaseMmsColumns.MESSAGE_BOX_FAILED to "failed",
        )

        private val SMS_TYPES = listOf(
            Telephony.TextBasedSmsColumns.MESSAGE_TYPE_ALL to "all",
            Telephony.TextBasedSmsColumns.MESSAGE_TYPE_INBOX to "inbox",
            Telephony.TextBasedSmsColumns.MESSAGE_TYPE_SENT to "sent",
            Telephony.TextBasedSmsColumns.MESSAGE_TYPE_DRAFT to "draft",
            Telephony.TextBasedSmsColumns.MESSAGE_TYPE_OUTBOX to "outbox",
            Telephony.TextBasedSmsColumns.MESSAGE_TYPE_FAILED to "failed",
            Telephony.TextBasedSmsColumns.MESSAGE_TYPE_QUEUED to "queued",
        )

        private val SMS_STATUSES = listOf(
            Telephony.TextBasedSmsColumns.STATUS_NONE to "none",
            Telephony.TextBasedSmsColumns.STATUS_COMPLETE to "complete",
            Telephony.TextBasedSmsColumns.STATUS_PENDING to "pending",
            Telephony.TextBasedSmsColumns.STATUS_FAILED to "failed",
        )

        private val ENCODINGS = listOf(
            SmsMessage.ENCODING_UNKNOWN to "unknown",
            SmsMessage.ENCODING_7BIT to "gsm7",
            SmsMessage.ENCODING_8BIT to "8bit",
            SmsMessage.ENCODING_16BIT to "ucs2",
        )

        /** Sample texts for the part counts: the GSM alphabet's limits, Polish letters (outside it), an extension character and an emoji. */
        private val SAMPLES = linkedMapOf(
            "ascii160" to "a".repeat(160),
            "ascii161" to "a".repeat(161),
            "euro80" to "€".repeat(80),
            "polishPangram" to "Zażółć gęślą jaźń",
            "polish70" to "ą".repeat(70),
            "polish71" to "ą".repeat(71),
            "asciiAndOnePolish" to "a".repeat(100) + "ą",
            "asciiAndOneEmoji" to "a".repeat(60) + "😀",
        )

        private val NUMBER_SOURCES = listOf(
            SubscriptionManager.PHONE_NUMBER_SOURCE_UICC to "uicc",
            SubscriptionManager.PHONE_NUMBER_SOURCE_CARRIER to "carrier",
            SubscriptionManager.PHONE_NUMBER_SOURCE_IMS to "ims",
        )

        private val FEATURES = listOf(
            PackageManager.FEATURE_TELEPHONY,
            PackageManager.FEATURE_TELEPHONY_MESSAGING,
            PackageManager.FEATURE_TELEPHONY_SUBSCRIPTION,
            PackageManager.FEATURE_TELEPHONY_DATA,
            PackageManager.FEATURE_TELEPHONY_RADIO_ACCESS,
            PackageManager.FEATURE_TELEPHONY_IMS,
            PackageManager.FEATURE_TELEPHONY_GSM,
            PackageManager.FEATURE_TELEPHONY_EUICC,
            PackageManager.FEATURE_CAMERA_ANY,
            PackageManager.FEATURE_MICROPHONE,
        )

        private val PACKAGES = listOf(
            "com.android.messaging",
            "com.android.mms.service",
            "com.android.providers.telephony",
            "com.android.phone",
            "com.android.cellbroadcastreceiver",
            "com.android.cellbroadcastreceiver.module",
            "com.google.android.cellbroadcastreceiver",
            "com.google.android.apps.messaging",
        )

        private val ENABLED_SETTINGS = listOf(
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT to "default",
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED to "enabled",
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED to "disabled",
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER to "disabledUser",
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED to "disabledUntilUsed",
        )

        /** Formats an MMS carries (H.263, AMR) and the ones a phone records in (H.264, HEVC, AAC, HEIC). */
        private val MEDIA_TYPES = listOf(
            "video/3gpp",
            "video/avc",
            "video/hevc",
            "video/mp4v-es",
            "video/av01",
            "audio/3gpp",
            "audio/amr-wb",
            "audio/mp4a-latm",
            "audio/opus",
            "image/vnd.android.heic",
        )

        private val SERVICE_CAPABILITIES = listOf(SubscriptionManager.SERVICE_CAPABILITY_VOICE to "voice", SubscriptionManager.SERVICE_CAPABILITY_SMS to "sms", SubscriptionManager.SERVICE_CAPABILITY_DATA to "data")

        private val NETWORK_TYPES = listOf(
            TelephonyManager.NETWORK_TYPE_UNKNOWN to "unknown",
            TelephonyManager.NETWORK_TYPE_GSM to "gsm",
            TelephonyManager.NETWORK_TYPE_UMTS to "umts",
            TelephonyManager.NETWORK_TYPE_HSPA to "hspa",
            TelephonyManager.NETWORK_TYPE_HSPAP to "hspa+",
            TelephonyManager.NETWORK_TYPE_LTE to "lte",
            TelephonyManager.NETWORK_TYPE_IWLAN to "iwlan",
            TelephonyManager.NETWORK_TYPE_NR to "nr",
        )

        private val TRANSPORTS = listOf(
            NetworkCapabilities.TRANSPORT_CELLULAR to "cellular",
            NetworkCapabilities.TRANSPORT_WIFI to "wifi",
            NetworkCapabilities.TRANSPORT_ETHERNET to "ethernet",
            NetworkCapabilities.TRANSPORT_VPN to "vpn",
            NetworkCapabilities.TRANSPORT_BLUETOOTH to "bluetooth",
        )

        private val NET_CAPABILITIES = listOf(
            NetworkCapabilities.NET_CAPABILITY_MMS to "mms",
            NetworkCapabilities.NET_CAPABILITY_IMS to "ims",
            NetworkCapabilities.NET_CAPABILITY_INTERNET to "internet",
            NetworkCapabilities.NET_CAPABILITY_NOT_METERED to "notMetered",
            NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING to "notRoaming",
            NetworkCapabilities.NET_CAPABILITY_VALIDATED to "validated",
            NetworkCapabilities.NET_CAPABILITY_NOT_VPN to "notVpn",
            NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED to "notRestricted",
            NetworkCapabilities.NET_CAPABILITY_TRUSTED to "trusted",
            NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED to "notSuspended",
            NetworkCapabilities.NET_CAPABILITY_FOREGROUND to "foreground",
            NetworkCapabilities.NET_CAPABILITY_NOT_CONGESTED to "notCongested",
            NetworkCapabilities.NET_CAPABILITY_TEMPORARILY_NOT_METERED to "temporarilyNotMetered",
        )
    }
}
