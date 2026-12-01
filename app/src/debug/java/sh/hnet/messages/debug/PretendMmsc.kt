package sh.hnet.messages.debug

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.telephony.SmsManager
import androidx.core.content.edit
import androidx.core.graphics.createBitmap
import java.io.ByteArrayOutputStream
import java.io.File
import sh.hnet.messages.mms.MmsDownloads
import sh.hnet.messages.mms.MmsSender
import sh.hnet.messages.mms.pdu.CharacterSets
import sh.hnet.messages.mms.pdu.EncodedStringValue
import sh.hnet.messages.mms.pdu.PduBody
import sh.hnet.messages.mms.pdu.PduComposer
import sh.hnet.messages.mms.pdu.PduHeaders
import sh.hnet.messages.mms.pdu.PduPart
import sh.hnet.messages.mms.pdu.SendReq
import sh.hnet.messages.phone.MobileData

/**
 * The debug build's pretend MMSC (`tools/sms-test.sh mms …`): the emulator has no carrier's MMS server, so an MMS notification is made here and handed to the app's receiving as the WAP push would, and its download answered as [MmsDownloads.pretendServer] – a picture with a big code and a text, or no data, or "no longer there". Once used it stays on, with its messages and answer kept in the app's files, so a try again in a new process (the job) still gets it ([PretendMmscStart]). The real path from the system's MmsService on is the phone's.
 */
object PretendMmsc {
    /** How the next downloads are answered. */
    enum class Answer { MESSAGE, NO_DATA, GONE }

    private fun dir(context: Context) = File(context.filesDir, "pretend-mmsc").apply { mkdirs() }

    private fun prefs(context: Context) = context.getSharedPreferences("pretend_mmsc", Context.MODE_PRIVATE)

    fun answer(context: Context): Answer = prefs(context).getString(ANSWER, null)?.let { name -> Answer.entries.firstOrNull { it.name == name } } ?: Answer.MESSAGE

    fun setAnswer(context: Context, answer: Answer) = prefs(context).edit { putString(ANSWER, answer.name) }

    /**
     * How it answers now: as set, but "no data" whenever the emulator's mobile data is off (`adb shell svc data disable`) or it has no service (airplane mode), as the system's MmsService answers on a phone without the SIM's "MMS without mobile data" setting.
     */
    private fun answerNow(context: Context): Answer = if (!MobileData.readyNow(context, null)) Answer.NO_DATA else answer(context)

    /** Installs the pretend MMSC, and keeps it on for the next processes: it answers downloads and, as the same answer says, sends (the message → sent, no data → waiting, gone → failed). */
    fun install(context: Context, downloads: MmsDownloads, sender: MmsSender) {
        prefs(context).edit { putBoolean(ON, true) }
        sender.pretendServer = {
            when (answerNow(context)) {
                Answer.MESSAGE -> MmsDownloads.PretendAnswer(Activity.RESULT_OK, sendConf())
                Answer.NO_DATA -> MmsDownloads.PretendAnswer(SmsManager.MMS_ERROR_DATA_DISABLED)
                Answer.GONE -> MmsDownloads.PretendAnswer(SmsManager.MMS_ERROR_UNSPECIFIED)
            }
        }
        downloads.pretendServer = { location ->
            when (answerNow(context)) {
                Answer.MESSAGE -> held(context, location)?.let { MmsDownloads.PretendAnswer(Activity.RESULT_OK, it) }
                Answer.NO_DATA -> MmsDownloads.PretendAnswer(SmsManager.MMS_ERROR_DATA_DISABLED)
                Answer.GONE -> MmsDownloads.PretendAnswer(SmsManager.MMS_ERROR_HTTP_FAILURE, httpStatus = 404)
            }
        }
    }

    /** At a process's start: on again when it was used before. */
    fun restore(context: Context, downloads: MmsDownloads, sender: MmsSender) {
        if (prefs(context).getBoolean(ON, false)) install(context, downloads, sender)
    }

    /** An M-Send.conf as a carrier answers a sent MMS: OK, with a Message-ID. */
    private fun sendConf(): ByteArray {
        val out = ByteArrayOutputStream()
        fun text(value: String) {
            out.write(value.toByteArray(Charsets.ISO_8859_1))
            out.write(0)
        }
        out.write(0x8C); out.write(PduHeaders.MESSAGE_TYPE_SEND_CONF)
        out.write(0x98); text("T" + System.currentTimeMillis().toString(16))
        out.write(0x8D); out.write(0x80 or PduHeaders.MMS_VERSION_1_2)
        out.write(0x92); out.write(PduHeaders.RESPONSE_STATUS_OK)
        out.write(0x8B); text("pretend-" + System.nanoTime().toString(16))
        return out.toByteArray()
    }

    private fun held(context: Context, location: String): ByteArray? = File(dir(context), location.substringAfterLast('/') + ".pdu").takeIf { it.exists() }?.readBytes()

    private const val ON = "on"
    private const val ANSWER = "answer"

    /**
     * A new MMS from [from] to [to] (the phone, and for a group the others in Cc): its m-retrieve-conf held for the download, its m-notification-ind returned for the WAP push. [code] is drawn big on the picture, so the test can tell which one it is.
     */
    fun newMessage(context: Context, from: String, to: List<String>, text: String, code: String, extras: Set<String> = emptySet()): ByteArray {
        val transaction = "T" + System.currentTimeMillis().toString(16)
        val location = "http://pretend.mmsc/$transaction"
        // A video only when asked: read from the debug build's assets (12 s, "WIDEO" and the seconds counting)
        val video = if ("video" in extras) context.assets.open("test-video.mp4").use { it.readBytes() } else null
        // A voice note likewise (12 s, a beep each second, a semitone higher each time)
        val voice = if ("voice" in extras) context.assets.open("test-voice.wav").use { it.readBytes() } else null
        val conf = retrieveConf(transaction, from, to, text, code, extras, video, voice)
        File(dir(context), "$transaction.pdu").writeBytes(conf)
        return notificationInd(transaction, location, from, conf.size.toLong(), "Test MMS $code")
    }

    /**
     * An m-retrieve-conf, made as a Send.req by the app's own composer with its type turned to 0x84 (the two share their layout here). [extras]: "card" adds a contact card (vCard 2.1 as Android exports it, a Polish name in quoted-printable), "file" a small PDF, "pics=N" makes it N pictures (codes "<code>-1" …) for the grid, "video" adds [video] (H.264 and AAC in MP4), "voice" adds [voice] (a WAV).
     */
    private fun retrieveConf(transaction: String, from: String, to: List<String>, text: String, code: String, extras: Set<String>, video: ByteArray?, voice: ByteArray?): ByteArray {
        val req = SendReq()
        req.transactionId = transaction.toByteArray()
        // Plain numbers: the composer adds "/TYPE=PLMN" itself
        req.from = EncodedStringValue(from)
        to.forEachIndexed { index, address ->
            val value = EncodedStringValue(address)
            if (index == 0) req.addTo(value) else req.addCc(value)
        }
        req.subject = EncodedStringValue(CharacterSets.UTF_8, "Test MMS $code")
        req.date = System.currentTimeMillis() / 1000
        val body = PduBody()
        val smil = "<smil><head><layout><root-layout/><region id=\"Image\" top=\"0\" left=\"0\" height=\"80%\" width=\"100%\"/><region id=\"Text\" top=\"80%\" left=\"0\" height=\"20%\" width=\"100%\"/></layout></head><body><par dur=\"5000ms\"><img src=\"image.jpg\" region=\"Image\"/><text src=\"text.txt\" region=\"Text\"/></par></body></smil>"
        body.addPart(part("application/smil", "smil", "smil.xml", smil.toByteArray()))
        val pictures = extras.firstOrNull { it.startsWith("pics=") }?.substringAfter('=')?.toIntOrNull()?.coerceIn(1, 9)
        if (pictures == null) {
            body.addPart(part("image/jpeg", "image", "image.jpg", picture(code)))
        } else {
            for (n in 1..pictures) body.addPart(part("image/jpeg", "image$n", "image$n.jpg", picture("$code-$n")))
        }
        if (video != null) body.addPart(part("video/mp4", "video", "video.mp4", video))
        if (voice != null) body.addPart(part("audio/wav", "voice", "nagranie.wav", voice))
        if ("card" in extras) {
            val vcard = "BEGIN:VCARD\r\nVERSION:2.1\r\nN;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:Wi=C5=9Bniewski;=C5=81ukasz;;;\r\nFN;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:=C5=81ukasz Wi=C5=9Bniewski\r\nTEL;CELL:+48602114870\r\nEND:VCARD\r\n"
            body.addPart(part("text/x-vCard", "card", "lukasz.vcf", vcard.toByteArray()))
        }
        if ("file" in extras) body.addPart(part("application/pdf", "file", "umowa_najmu_2026.pdf", PDF.toByteArray()).apply { name = "umowa_najmu_2026.pdf".toByteArray() })
        body.addPart(part("text/plain", "text", "text.txt", text.toByteArray()).apply { charset = CharacterSets.UTF_8 })
        req.body = body
        val pdu = PduComposer(req).make() ?: error("the composer refused the test MMS")
        // X-Mms-Message-Type: m-send-req (0x80) → m-retrieve-conf (0x84)
        pdu[1] = PduHeaders.MESSAGE_TYPE_RETRIEVE_CONF.toByte()
        return pdu
    }

    /** The smallest PDF a viewer opens: one empty A4 page. */
    private const val PDF = "%PDF-1.4\n1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj 2 0 obj<</Type/Pages/Kids[3 0 R]/Count 1>>endobj 3 0 obj<</Type/Page/Parent 2 0 R/MediaBox[0 0 595 842]>>endobj\ntrailer<</Root 1 0 R>>\n%%EOF\n"

    private fun part(type: String, id: String, location: String, data: ByteArray) = PduPart().apply {
        contentType = type.toByteArray()
        contentId = id.toByteArray()
        contentLocation = location.toByteArray()
        this.data = data
    }

    /** A picture with [code] large in its middle, on a colour from the code: easy to tell apart by eye. */
    private fun picture(code: String): ByteArray {
        val bitmap = createBitmap(640, 480)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.HSVToColor(floatArrayOf((code.hashCode() and 0xFF) * 360f / 256f, 0.5f, 0.85f)))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 200f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        canvas.drawText(code, 320f, 240f - (paint.descent() + paint.ascent()) / 2, paint)
        return ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
            out.toByteArray()
        }
    }

    /** An m-notification-ind as a carrier sends it (OMA MMS encapsulation): personal, a day to expire, the sender's number, a UTF-8 subject. */
    private fun notificationInd(transaction: String, location: String, from: String, size: Long, subject: String): ByteArray {
        val out = ByteArrayOutputStream()
        fun octets(vararg values: Int) = values.forEach { out.write(it) }
        fun text(value: String) {
            out.write(value.toByteArray(Charsets.ISO_8859_1))
            out.write(0)
        }
        fun valueLength(length: Int) {
            if (length <= 30) out.write(length) else {
                out.write(0x1F)
                uintvar(out, length)
            }
        }
        octets(0x8C, PduHeaders.MESSAGE_TYPE_NOTIFICATION_IND)
        octets(0x98); text(transaction)
        // Short-integer: the value with its high bit
        octets(0x8D, 0x80 or PduHeaders.MMS_VERSION_1_2)
        val address = "$from/TYPE=PLMN".toByteArray(Charsets.ISO_8859_1)
        octets(0x89); valueLength(1 + address.size + 1); octets(0x80); out.write(address); out.write(0)
        val subjectBytes = subject.toByteArray(Charsets.UTF_8)
        octets(0x96); valueLength(1 + subjectBytes.size + 1); octets(0x80 or CharacterSets.UTF_8); out.write(subjectBytes); out.write(0)
        octets(0x8A, 0x80)
        octets(0x8E, 0x03, (size shr 16).toInt() and 0xFF, (size shr 8).toInt() and 0xFF, size.toInt() and 0xFF)
        // Expiry: Value-length 5, relative token, Long-integer 86,400 s
        octets(0x88, 0x05, 0x81, 0x03, 0x01, 0x51, 0x80)
        octets(0x83); text(location)
        return out.toByteArray()
    }

    private fun uintvar(out: ByteArrayOutputStream, value: Int) {
        val groups = ArrayList<Int>()
        var v = value
        do {
            groups += v and 0x7F
            v = v shr 7
        } while (v != 0)
        for (i in groups.indices.reversed()) out.write(groups[i] or if (i > 0) 0x80 else 0)
    }
}
