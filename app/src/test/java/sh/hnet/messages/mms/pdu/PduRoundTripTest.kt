package sh.hnet.messages.mms.pdu

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Composes PDUs and parses them back. */
class PduRoundTripTest {
    private val smil = """<smil><head><layout><root-layout/><region id="Image" top="0" left="0" height="80%" width="100%"/><region id="Text" top="80%" left="0" height="20%" width="100%"/></layout></head><body><par dur="5000ms"><img src="image_0.jpg" region="Image"/><text src="text_0.txt" region="Text"/></par></body></smil>"""

    // Every byte value, longer than 127 so the data length needs a two-octet uintvar.
    private val image = ByteArray(300) { (it * 7).toByte() }

    private fun sendReq(): SendReq {
        val req = SendReq()
        req.from = EncodedStringValue("+48500100200")
        req.addTo(EncodedStringValue("+48600100200"))
        req.addTo(EncodedStringValue("+48600100201"))
        req.cc = listOf(EncodedStringValue("anna@example.com"), EncodedStringValue("+48600100202"))
        req.addBcc(EncodedStringValue("10.0.0.1"))
        req.subject = EncodedStringValue(CharacterSets.UTF_8, "Zażółć gęślą jaźń")
        req.messageClass = PduHeaders.MESSAGE_CLASS_PERSONAL_STR.toByteArray(Charsets.UTF_8)
        req.date = 1_764_547_200
        req.expiry = 604_800
        req.priority = PduHeaders.PRIORITY_HIGH
        req.deliveryReport = PduHeaders.VALUE_NO
        req.readReport = PduHeaders.VALUE_YES

        val body = PduBody()
        body.addPart(PduPart().apply {
            contentType = ContentType.APP_SMIL.toByteArray(Charsets.UTF_8)
            contentId = "<smil>".toByteArray(Charsets.UTF_8)
            contentLocation = "smil.xml".toByteArray(Charsets.UTF_8)
            data = smil.toByteArray(Charsets.UTF_8)
        })
        body.addPart(PduPart().apply {
            contentType = ContentType.TEXT_PLAIN.toByteArray(Charsets.UTF_8)
            charset = CharacterSets.UTF_8
            contentId = "text_0".toByteArray(Charsets.UTF_8)
            contentLocation = "text_0.txt".toByteArray(Charsets.UTF_8)
            data = "Cześć, zdjęcie z Łodzi 📷".toByteArray(Charsets.UTF_8)
        })
        body.addPart(PduPart().apply {
            contentType = "image/jpeg".toByteArray(Charsets.UTF_8)
            contentId = "<image_0>".toByteArray(Charsets.UTF_8)
            contentLocation = "image_0.jpg".toByteArray(Charsets.UTF_8)
            // Not in memory: the composer asks its PartData.
            dataUri = "content://test/image_0"
        })
        req.body = body
        return req
    }

    private val imageReader = PartData { part -> if (part.dataUri == "content://test/image_0") image else null }

    @Test
    fun sendReqRoundTrip() {
        val req = sendReq()
        val encoded = PduComposer(req, imageReader).make()
        assertNotNull(encoded)

        val before = System.currentTimeMillis() / 1000
        val parsed = PduParser(encoded!!, true).parse() as SendReq
        val after = System.currentTimeMillis() / 1000

        assertEquals(PduHeaders.MESSAGE_TYPE_SEND_REQ, parsed.messageType)
        assertEquals(PduHeaders.MMS_VERSION_1_2, parsed.mmsVersion)
        assertArrayEquals(req.transactionId, parsed.transactionId)
        // The composer adds "/TYPE=PLMN" (or IPV4) to addresses, the parser takes it off again.
        assertEquals("+48500100200", parsed.from!!.string)
        assertEquals(listOf("+48600100200", "+48600100201"), parsed.to!!.map { it.string })
        assertEquals(listOf("anna@example.com", "+48600100202"), parsed.cc!!.map { it.string })
        assertEquals(listOf("10.0.0.1"), parsed.bcc!!.map { it.string })
        assertEquals(CharacterSets.UTF_8, parsed.subject!!.characterSet)
        assertEquals("Zażółć gęślą jaźń", parsed.subject!!.string)
        assertEquals("personal", parsed.messageClass!!.utf8())
        assertEquals(1_764_547_200L, parsed.date)
        // The composer writes the expiry as relative seconds, the parser makes it absolute.
        assertTrue(parsed.expiry in before + 604_800..after + 604_800)
        assertEquals(PduHeaders.PRIORITY_HIGH, parsed.priority)
        assertEquals(PduHeaders.VALUE_NO, parsed.deliveryReport)
        assertEquals(PduHeaders.VALUE_YES, parsed.readReport)
        assertEquals(ContentType.MMS_MULTIPART_RELATED, parsed.contentType!!.utf8())

        val body = parsed.body!!
        assertEquals(3, body.partsNum)

        val smilPart = body.getPart(0)
        assertEquals(ContentType.APP_SMIL, smilPart.contentType!!.utf8())
        assertEquals("<smil>", smilPart.contentId!!.utf8())
        assertEquals("smil.xml", smilPart.contentLocation!!.utf8())
        // The composer names each part by its name, filename or Content-Location.
        assertEquals("smil.xml", smilPart.name!!.utf8())
        assertEquals(0, smilPart.charset)
        assertEquals(smil, smilPart.data!!.utf8())

        val textPart = body.getPart(1)
        assertEquals(ContentType.TEXT_PLAIN, textPart.contentType!!.utf8())
        assertEquals(CharacterSets.UTF_8, textPart.charset)
        assertEquals("<text_0>", textPart.contentId!!.utf8())
        assertEquals("text_0.txt", textPart.contentLocation!!.utf8())
        assertEquals("Cześć, zdjęcie z Łodzi 📷", textPart.data!!.utf8())

        val imagePart = body.getPart(2)
        assertEquals("image/jpeg", imagePart.contentType!!.utf8())
        assertEquals("<image_0>", imagePart.contentId!!.utf8())
        assertEquals("image_0.jpg", imagePart.contentLocation!!.utf8())
        assertArrayEquals(image, imagePart.data)
    }

    @Test
    fun sendReqHeaderBytes() {
        val req = SendReq(ContentType.MMS_MULTIPART_MIXED.toByteArray(Charsets.UTF_8), EncodedStringValue(PduHeaders.FROM_INSERT_ADDRESS_TOKEN_STR), PduHeaders.MMS_VERSION_1_3, "T1".toByteArray(Charsets.UTF_8))
        req.addTo(EncodedStringValue("+48600100200"))
        val expected = bytes(
            0x8C, 0x80, // X-Mms-Message-Type: m-send-req
            0x98, text("T1"), // X-Mms-Transaction-ID
            0x8D, 0x93, // X-Mms-MMS-Version: 1.3
            0x89, 0x01, 0x81, // From: length 1, Insert-address-token
            0x97, withLength(0xEA, text("+48600100200/TYPE=PLMN")), // To: Value-length, charset utf-8 (106 | 0x80), the address with its type
            0x84, 0xA3, 0x00, // Content-Type: multipart/mixed (0x23 | 0x80) without parameters, then no parts (uintvar 0)
        )
        assertArrayEquals(expected, PduComposer(req).make())
    }

    @Test
    fun charsetsAbove127RoundTrip() {
        val big5 = charset("Big5")
        val req = SendReq(ContentType.MMS_MULTIPART_MIXED.toByteArray(Charsets.UTF_8), EncodedStringValue(PduHeaders.FROM_INSERT_ADDRESS_TOKEN_STR), PduHeaders.MMS_VERSION_1_2, "T1".toByteArray(Charsets.UTF_8))
        req.addTo(EncodedStringValue("+48600100200"))
        req.subject = EncodedStringValue(CharacterSets.BIG5, "你好")
        req.body = PduBody().apply {
            addPart(PduPart().apply {
                contentType = ContentType.TEXT_PLAIN.toByteArray(Charsets.UTF_8)
                charset = CharacterSets.BIG5
                contentLocation = "a.txt".toByteArray(Charsets.UTF_8)
                data = "你好".toByteArray(big5)
            })
        }
        val encoded = PduComposer(req).make()!!
        // Subject: Value-length, Big5 (2026) as a Long-integer of 2 octets, a Quote, the Big5 bytes, End-of-string (AOSP wrote the charset as 2026 | 0x80 cut to an octet, 0xEA, which reads as utf-8).
        val subject = bytes(0x96, withLength(0x02, 0x07, 0xEA, 0x7F, 0xA7, 0x41, 0xA6, 0x6E, 0x00))
        assertTrue(encoded.toList().windowed(subject.size).any { it == subject.toList() })
        // Part charset parameter (0x81) as the same Long-integer.
        val charsetParam = bytes(0x81, 0x02, 0x07, 0xEA)
        assertTrue(encoded.toList().windowed(charsetParam.size).any { it == charsetParam.toList() })

        val parsed = PduParser(encoded, true).parse() as SendReq
        assertEquals(CharacterSets.BIG5, parsed.subject!!.characterSet)
        assertEquals("你好", parsed.subject!!.string)
        val part = parsed.body!!.getPart(0)
        assertEquals(CharacterSets.BIG5, part.charset)
        assertEquals("你好", String(part.data!!, big5))
    }

    @Test
    fun emptyValuesDoNotThrow() {
        // AOSP threw ArrayIndexOutOfBoundsException on each of these.
        val req = SendReq()
        req.addTo(EncodedStringValue("+48600100200"))
        req.subject = EncodedStringValue("")
        req.messageClass = ByteArray(0)
        req.body = PduBody().apply {
            addPart(PduPart().apply {
                contentType = ByteArray(0)
                name = ByteArray(0)
                contentLocation = ByteArray(0)
                contentId = "a".toByteArray(Charsets.UTF_8)
                data = "abc".toByteArray(Charsets.UTF_8)
            })
        }
        val parsed = PduParser(PduComposer(req).make()!!, true).parse() as SendReq
        // An empty subject and class are left out.
        assertNull(parsed.subject)
        assertNull(parsed.messageClass)
        val part = parsed.body!!.getPart(0)
        // An empty content type goes as "*/*", an empty name falls back to the default one.
        assertEquals("*/*", part.contentType!!.utf8())
        assertEquals("smil.xml", part.name!!.utf8())
        assertEquals("<a>", part.contentId!!.utf8())
        assertEquals("abc", part.data!!.utf8())
    }

    @Test
    fun sendReqFailsWithoutPartData() {
        val req = sendReq()
        // Nothing reads the image's content URI.
        assertNull(PduComposer(req).make())
        assertNull(PduComposer(req) { throw java.io.IOException("gone") }.make())
    }

    @Test
    fun sendReqWithoutRecipientsIsStillComposed() {
        // As in AOSP: "need at least one of to, cc and bcc" never triggers.
        val req = SendReq()
        assertNotNull(PduComposer(req).make())
    }

    @Test
    fun notifyRespIndRoundTrip() {
        val ind = NotifyRespInd(PduHeaders.MMS_VERSION_1_2, "T-1234".toByteArray(Charsets.UTF_8), PduHeaders.STATUS_RETRIEVED)
        val encoded = PduComposer(ind).make()!!
        val expected = bytes(
            0x8C, 0x83, // X-Mms-Message-Type: m-notifyresp-ind
            0x98, text("T-1234"), // X-Mms-Transaction-ID
            0x8D, 0x92, // X-Mms-MMS-Version: 1.2
            0x95, 0x81, // X-Mms-Status: Retrieved
        )
        assertArrayEquals(expected, encoded)

        val parsed = PduParser(encoded, true).parse() as NotifyRespInd
        assertEquals("T-1234", parsed.transactionId!!.utf8())
        assertEquals(PduHeaders.MMS_VERSION_1_2, parsed.mmsVersion)
        assertEquals(PduHeaders.STATUS_RETRIEVED, parsed.status)
    }

    @Test
    fun acknowledgeIndRoundTrip() {
        val ind = AcknowledgeInd(PduHeaders.MMS_VERSION_1_2, "T-5678".toByteArray(Charsets.UTF_8))
        ind.reportAllowed = PduHeaders.VALUE_NO
        val encoded = PduComposer(ind).make()!!
        val expected = bytes(
            0x8C, 0x85, // X-Mms-Message-Type: m-acknowledge-ind
            0x98, text("T-5678"), // X-Mms-Transaction-ID
            0x8D, 0x92, // X-Mms-MMS-Version: 1.2
            0x91, 0x81, // X-Mms-Report-Allowed: No
        )
        assertArrayEquals(expected, encoded)

        val parsed = PduParser(encoded, true).parse() as AcknowledgeInd
        assertEquals("T-5678", parsed.transactionId!!.utf8())
        assertEquals(PduHeaders.VALUE_NO, parsed.reportAllowed)
    }

    @Test
    fun readRecIndRoundTrip() {
        val ind = ReadRecInd(EncodedStringValue("+48500100200"), "msg-1@mmsc".toByteArray(Charsets.UTF_8), PduHeaders.MMS_VERSION_1_2, PduHeaders.READ_STATUS_READ, listOf(EncodedStringValue("+48600100200")))
        ind.date = 1_764_547_200
        val parsed = PduParser(PduComposer(ind).make()!!, true).parse() as ReadRecInd
        assertEquals("+48500100200", parsed.from!!.string)
        assertEquals("msg-1@mmsc", parsed.messageId!!.utf8())
        assertEquals(listOf("+48600100200"), parsed.to!!.map { it.string })
        assertEquals(PduHeaders.READ_STATUS_READ, parsed.readStatus)
        assertEquals(1_764_547_200L, parsed.date)
    }

    @Test
    fun composerSkipsTypesItDoesNotWrite() {
        assertNull(PduComposer(NotificationInd()).make())
        assertNull(PduComposer(SendConf()).make())
    }
}
