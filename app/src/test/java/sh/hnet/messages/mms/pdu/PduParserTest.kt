package sh.hnet.messages.mms.pdu

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Parses hand-built PDUs (and one from AOSP's tests), byte group by byte group. */
class PduParserTest {
    private val now get() = System.currentTimeMillis() / 1000

    private fun notificationInd(vararg extra: Any, expiry: ByteArray = bytes(0x88, withLength(0x81, 0x03, 0x09, 0x3A, 0x80))) = bytes(
        0x8C, 0x82, // X-Mms-Message-Type: m-notification-ind
        0x98, text("T-1234"), // X-Mms-Transaction-ID
        0x8D, 0x92, // X-Mms-MMS-Version: 1.2
        // From: Value-length, Address-present-token, then an Encoded-string-value with its own Value-length and charset utf-8 (106 | 0x80)
        0x89, withLength(0x80, withLength(0xEA, text("+48500100200/TYPE=PLMN"))),
        0x96, withLength(0xEA, text("Zdjęcie z wakacji")), // Subject: Encoded-string-value in utf-8
        *extra,
        0x8A, 0x80, // X-Mms-Message-Class: Personal
        0x8E, 0x02, 0x75, 0x30, // X-Mms-Message-Size: Long-integer of 2 octets, 30000
        expiry,
        0x83, text("http://mmsc.example/abc?id=1"), // X-Mms-Content-Location
    )

    @Test
    fun notificationIndWithRelativeExpiry() {
        val before = now
        // X-Mms-Expiry: Value-length 5, Relative-token, Long-integer of 3 octets (604800 s = 7 days)
        val ind = PduParser(notificationInd(), true).parse() as NotificationInd
        val after = now

        assertEquals(PduHeaders.MESSAGE_TYPE_NOTIFICATION_IND, ind.messageType)
        assertEquals("T-1234", ind.transactionId!!.utf8())
        assertEquals(PduHeaders.MMS_VERSION_1_2, ind.mmsVersion)
        assertEquals(CharacterSets.UTF_8, ind.from!!.characterSet)
        assertEquals("+48500100200", ind.from!!.string)
        assertEquals("Zdjęcie z wakacji", ind.subject!!.string)
        assertEquals("personal", ind.messageClass!!.utf8())
        assertEquals(30_000L, ind.messageSize)
        assertTrue(ind.expiry in before + 604_800..after + 604_800)
        assertEquals("http://mmsc.example/abc?id=1", ind.contentLocation!!.utf8())
    }

    @Test
    fun notificationIndWithAbsoluteExpiry() {
        // X-Mms-Expiry: Value-length 6, Absolute-token, Long-integer of 4 octets (1764547200 = 1 Dec 2025 00:00 UTC)
        val ind = PduParser(notificationInd(expiry = bytes(0x88, withLength(0x80, 0x04, 0x69, 0x2C, 0xDA, 0x80))), true).parse() as NotificationInd
        assertEquals(1_764_547_200L, ind.expiry)
    }

    @Test
    fun notificationIndFromAospTests() {
        // The MMS part of the WAP push in AOSP's WapPushOverSmsTest (frameworks/opt/telephony, Apache 2.0). Its From value length (8) is wrong – the parser doesn't trust it.
        val pdu = byteArrayOf(
            -116, -126, -104, 77, 109, 115, 84, 114, 97, 110, 115, 97,
            99, 116, 105, 111, 110, 73, 68, 0, -115, 18, -119, 8, -128, 49, 54, 49, 55,
            56, 50, 54, 57, 49, 54, 56, 47, 84, 89, 80, 69, 61, 80, 76, 77, 78, 0, -118,
            -128, -114, 2, 3, -24, -120, 3, -127, 3, 3, -12, -128, -106, 84, 101, 115,
            116, 32, 77, 109, 115, 32, 83, 117, 98, 106, 101, 99, 116, 0, -125, 104, 116,
            116, 112, 58, 47, 47, 119, 119, 119, 46, 103, 111, 111, 103, 108, 101, 46, 99,
            111, 109, 47, 115, 97, 100, 102, 100, 100, 0,
        )
        val before = now
        val ind = PduParser(pdu, true).parse() as NotificationInd
        val after = now
        assertEquals("MmsTransactionID", ind.transactionId!!.utf8())
        // 0x12 without the short-integer bit is read as version 1.2 all the same.
        assertEquals(PduHeaders.MMS_VERSION_1_2, ind.mmsVersion)
        assertEquals("16178269168", ind.from!!.string)
        assertEquals("personal", ind.messageClass!!.utf8())
        assertEquals(1000L, ind.messageSize)
        assertTrue(ind.expiry in before + 259_200..after + 259_200)
        assertEquals("Test Mms Subject", ind.subject!!.string)
        assertEquals("http://www.google.com/sadfdd", ind.contentLocation!!.utf8())
    }

    @Test
    fun unknownHeadersAreSkipped() {
        val ind = PduParser(
            notificationInd(
                0x58, text("X-Carrier-Info"), text("promo"), // an application header: name and value, both Text-strings
                // A header field this version doesn't know (MMS 1.4+) with a Short-integer value. Only its field octet is skipped; the value octet is then read as a header field of its own – 0x80 isn't one, so it is skipped too (a value that is a field code would be read as that header, as in AOSP).
                0xC1, 0x80,
            ),
            true,
        ).parse() as NotificationInd
        assertEquals("Zdjęcie z wakacji", ind.subject!!.string)
        assertEquals("personal", ind.messageClass!!.utf8())
        assertEquals("http://mmsc.example/abc?id=1", ind.contentLocation!!.utf8())
    }

    @Test
    fun encodedStringInAnotherCharset() {
        // Subject: Value-length, charset iso-8859-2 (5 | 0x80), "Zażółć" in ISO-8859-2
        val ind = PduParser(notificationInd(0x96, withLength(0x85, "Za", 0xBF, 0xF3, 0xB3, 0xE6, 0x00)), true).parse() as NotificationInd
        assertEquals(CharacterSets.ISO_8859_2, ind.subject!!.characterSet)
        assertEquals("Zażółć", ind.subject!!.string)
    }

    @Test
    fun encodedStringWithLongIntegerCharset() {
        // Subject: Value-length, charset Big5 (2026) as a Long-integer of 2 octets, a Quote (the text starts above 0x7F), "你好" in Big5. AOSP read the charset as a Short-integer (2) and the rest as text.
        val big5 = PduParser(notificationInd(0x96, withLength(0x02, 0x07, 0xEA, 0x7F, 0xA7, 0x41, 0xA6, 0x6E, 0x00)), true).parse() as NotificationInd
        assertEquals(CharacterSets.BIG5, big5.subject!!.characterSet)
        assertEquals("你好", big5.subject!!.string)

        // A raw MIBenum 1-8 (iso-8859-2 as 0x05, without the short-integer bit) is not a Long-integer of a known charset, so it is read as AOSP read it.
        val raw = PduParser(notificationInd(0x96, withLength(0x05, "Zalew ", 0xBF, 0x00)), true).parse() as NotificationInd
        assertEquals(CharacterSets.ISO_8859_2, raw.subject!!.characterSet)
        assertEquals("Zalew ż", raw.subject!!.string)
        assertEquals("personal", raw.messageClass!!.utf8())

        // An octet that is neither form (utf-8's 106 without the short-integer bit) is still read as AOSP read it.
        val lenient = PduParser(notificationInd(0x96, withLength(0x6A, text("abc"))), true).parse() as NotificationInd
        assertEquals(CharacterSets.UTF_8, lenient.subject!!.characterSet)
        assertEquals("abc", lenient.subject!!.string)
    }

    @Test
    fun utf16AndUcs2Subjects() {
        // UTF-16 (1015) with a byte order mark: a Quote (its first octet is above 0x7F), "Ażb" as FE FF 00 41 01 7C 00 62, End-of-string. AOSP stopped at the first 0x00 and lost it.
        val withBom = PduParser(notificationInd(0x96, withLength(0x02, 0x03, 0xF7, 0x7F, "Ażb".toByteArray(Charsets.UTF_16), 0x00)), true).parse() as NotificationInd
        assertEquals(CharacterSets.UTF_16, withBom.subject!!.characterSet)
        assertEquals("Ażb", withBom.subject!!.string)
        assertEquals("personal", withBom.messageClass!!.utf8())

        // UTF-16 without a byte order mark (big-endian), with a character whose octets include 0x98 (U+0098): AOSP read 0x98 as an X-Mms-Transaction-ID header. The real one follows.
        val noBom = PduParser(notificationInd(0x96, withLength(0x02, 0x03, 0xF7, "Ę\u0098X".toByteArray(Charsets.UTF_16BE), 0x00), 0x98, text("T-REAL")), true).parse() as NotificationInd
        assertEquals("Ę\u0098X", noBom.subject!!.string)
        assertEquals("T-REAL", noBom.transactionId!!.utf8())

        // UCS-2 (1000) "Zażółć", read as UTF-16BE.
        val ucs2 = PduParser(notificationInd(0x96, withLength(0x02, 0x03, 0xE8, "Zażółć".toByteArray(Charsets.UTF_16BE), 0x00)), true).parse() as NotificationInd
        assertEquals(CharacterSets.UCS2, ucs2.subject!!.characterSet)
        assertEquals("Zażółć", ucs2.subject!!.string)

        // UTF-16LE (1014) ended by a two-octet 0x00 0x00.
        val le = PduParser(notificationInd(0x96, withLength(0x02, 0x03, 0xF6, "Ażb".toByteArray(Charsets.UTF_16LE), 0x00, 0x00)), true).parse() as NotificationInd
        assertEquals("Ażb", le.subject!!.string)
        assertEquals("http://mmsc.example/abc?id=1", le.contentLocation!!.utf8())
    }

    @Test
    fun encodedStringTrustsItsEndOfString() {
        // Outside UTF-16 and UCS-2, the End-of-string ends the value whatever its Value-length says (as in AOSP, proven on real carriers): a Value-length one octet too long (7 for 6 octets) doesn't swallow the next header.
        val ind = PduParser(notificationInd(0x96, 0x07, 0x85, text("Zalew")), true).parse() as NotificationInd
        assertEquals("Zalew", ind.subject!!.string)
        assertEquals("personal", ind.messageClass!!.utf8())
    }

    @Test
    fun addressInItsOwnCharset() {
        // To in iso-8859-2 (5 | 0x80): "Małgosia" with ł as 0xB3. AOSP took the type off through UTF-8 and garbled the ł.
        val headersOnly = bytes(0x8C, 0x84, 0x8D, 0x92, 0x85, 0x01, 0x01, 0x97, withLength(0x85, "Ma", 0xB3, "gosia@x.pl", 0x00), 0x84, 0xA3, 0x00)
        assertEquals("Małgosia@x.pl", (PduParser(headersOnly, true).parse() as RetrieveConf).to!!.single().string)
    }

    @Test(timeout = 5_000)
    fun hugeContentTypeLengthEndsQuickly() {
        // Content-Type: Length-quote, a Uintvar-integer of 0x7FFFFFFF, multipart/mixed. AOSP looped about 2^31 times over the missing parameters.
        val ind = PduParser(bytes(notificationInd(), 0x84, 0x1F, 0x87, 0xFF, 0xFF, 0xFF, 0x7F, 0xA3), true).parseOrNull() as NotificationInd
        assertEquals("T-1234", ind.transactionId!!.utf8())
    }

    @Test
    fun insertAddressTokenAndBlankSubject() {
        val pdu = bytes(
            0x8C, 0x82, 0x98, text("T-1"), 0x8D, 0x92,
            0x89, 0x01, 0x81, // From: length 1, Insert-address-token
            0x96, 0x00, // Subject: blank
            0x8A, text("custom-class"), // X-Mms-Message-Class as Token-text
            0x8E, 0x01, 0x10, 0x88, 0x03, 0x81, 0x01, 0x3C, 0x83, text("http://m/1"),
        )
        val ind = PduParser(pdu, true).parse() as NotificationInd
        assertEquals(PduHeaders.FROM_INSERT_ADDRESS_TOKEN_STR, ind.from!!.string)
        assertNull(ind.subject)
        assertEquals("custom-class", ind.messageClass!!.utf8())
        assertEquals(16L, ind.messageSize)
    }

    @Test
    fun rejectedNotifications() {
        // No X-Mms-Content-Location: a mandatory header is missing.
        assertNull(PduParser(bytes(0x8C, 0x82, 0x98, text("T-1"), 0x8D, 0x92, 0x8A, 0x80, 0x8E, 0x01, 0x10, 0x88, 0x03, 0x81, 0x01, 0x3C), true).parse())
        // X-Mms-Delivery-Report 0x85 is not Yes or No.
        assertNull(PduParser(notificationInd(0x86, 0x85), true).parse())
        // M-Forward.req is not supported.
        assertNull(PduParser(bytes(0x8C, 0x89, 0x8D, 0x92), true).parse())
        assertNull(PduParser(ByteArray(0), true).parse())
    }

    @Test
    fun malformedInputThrowsFromParseButNotFromParseOrNull() {
        // As in AOSP, a From value length octet above 31 is not caught by parse(); parseOrNull() returns null.
        val badLength = bytes(0x8C, 0x82, 0x89, 0x40, 0x81)
        assertThrows(RuntimeException::class.java) { PduParser(badLength, true).parse() }
        assertNull(PduParser(badLength, true).parseOrNull())

        // A charset parameter given as an empty Text-string.
        val emptyCharset = bytes(retrieveConfHeaders(bytes(0xA3)), 0x01, multipartEntry(bytes(withLength(0x83, 0x81, 0x00)), "x".toByteArray(Charsets.UTF_8)))
        assertThrows(NullPointerException::class.java) { PduParser(emptyCharset, true).parse() }
        assertNull(PduParser(emptyCharset, true).parseOrNull())

        // A good PDU comes out the same.
        assertEquals("T-1234", (PduParser(notificationInd(), true).parseOrNull() as NotificationInd).transactionId!!.utf8())
    }

    @Test
    fun declaredLengthsAreCappedToTheData() {
        // A part declaring 0x7FFFFFFF bytes of data with 3 left: the data is what is there (AOSP allocated 2 GB first).
        val hugeData = bytes(retrieveConfHeaders(bytes(0xA3)), 0x01, uintvar(4), uintvar(0x7FFFFFFF), 0x83, 0x8E, text("a"), "abc")
        assertEquals("abc", (PduParser(hugeData, true).parse() as RetrieveConf).body!!.getPart(0).data!!.utf8())

        // A part declaring 0x7FFFFFFF bytes of headers, with an unsupported header (0x05) whose skipping runs out of data: the PDU is refused, without the allocation.
        val hugeHeaders = bytes(retrieveConfHeaders(bytes(0xA3)), 0x01, uintvar(0x7FFFFFFF), uintvar(1), 0x83, 0x05, "a")
        assertNull(PduParser(hugeHeaders, true).parse())
    }

    private val smil = "<smil><body><par><img src=\"image_0.jpg\"/><text src=\"text_0.txt\"/></par></body></smil>"

    // Every byte value, longer than 127 so the data length needs a two-octet uintvar.
    private val image = ByteArray(200) { (it * 13).toByte() }

    private fun retrieveConfHeaders(contentType: ByteArray) = bytes(
        0x8C, 0x84, // X-Mms-Message-Type: m-retrieve-conf
        0x98, text("T-5678"), // X-Mms-Transaction-ID
        0x8D, 0x92, // X-Mms-MMS-Version: 1.2
        0x8B, text("msg-0001@mmsc.example"), // Message-ID
        0x85, 0x04, 0x69, 0x2C, 0xDA, 0x80, // Date: Long-integer of 4 octets, 1764547200
        0x89, withLength(0x80, text("+48500100200/TYPE=PLMN")), // From: Address-present-token and a plain Text-string
        0x97, text("+48600100200/TYPE=PLMN"), // To
        0x82, withLength(0xEA, text("anna@example.com")), // Cc with charset utf-8
        0x96, withLength(0xEA, text("Wakacje ☀")), // Subject
        0x84, contentType, // Content-Type: the last header, the body follows
    )

    @Test
    fun retrieveConfMultipartRelated() {
        val pdu = bytes(
            retrieveConfHeaders(
                // Content-general-form: Value-length, multipart/related (0x33 | 0x80), type = application/smil, start = <smil>
                withLength(0xB3, 0x89, text("application/smil"), 0x8A, text("<smil>")),
            ),
            0x03, // three parts (uintvar)
            // The text first, to see the root (start) part moved to the front.
            multipartEntry(
                bytes(
                    withLength(0x83, 0x81, 0xEA), // Content-Type: Value-length, text/plain (0x03 | 0x80), charset (0x81) utf-8
                    0xC0, 0x22, text("<text_0>"), // Content-ID: Quoted-string
                    0x8E, text("text_0.txt"), // Content-Location
                ),
                "Cześć! Pozdrowienia znad morza.".toByteArray(Charsets.UTF_8),
            ),
            multipartEntry(
                bytes(
                    text("application/smil"), // Content-Type: Extension-media, no parameters
                    0xC0, 0x22, text("<smil>"),
                    0x8E, text("smil.xml"),
                ),
                smil.toByteArray(Charsets.UTF_8),
            ),
            multipartEntry(
                bytes(
                    withLength(0x9E, 0x85, text("image_0.jpg")), // Content-Type: image/jpeg (0x1E | 0x80) with the old name parameter (0x85)
                    0xC5, withLength(0x81, 0x98, text("photo.jpg")), // Content-Disposition: attachment, filename
                    0xC0, 0x22, text("<image_0>"),
                ),
                image,
            ),
        )

        val conf = PduParser(pdu, true).parse() as RetrieveConf
        assertEquals("T-5678", conf.transactionId!!.utf8())
        assertEquals("msg-0001@mmsc.example", conf.messageId!!.utf8())
        assertEquals(1_764_547_200L, conf.date)
        assertEquals("+48500100200", conf.from!!.string)
        assertEquals(listOf("+48600100200"), conf.to!!.map { it.string })
        assertEquals(listOf("anna@example.com"), conf.cc!!.map { it.string })
        assertEquals("Wakacje ☀", conf.subject!!.string)
        assertEquals(PduHeaders.RETRIEVE_STATUS_OK, conf.retrieveStatus)
        assertFalse(conf.hasHeader(PduHeaders.RETRIEVE_STATUS))
        assertEquals(ContentType.MMS_MULTIPART_RELATED, conf.contentType!!.utf8())

        val body = conf.body!!
        assertEquals(3, body.partsNum)
        val smilPart = body.getPart(0)
        assertEquals("application/smil", smilPart.contentType!!.utf8())
        assertEquals("<smil>", smilPart.contentId!!.utf8())
        assertEquals(smil, smilPart.data!!.utf8())

        val textPart = body.getPart(1)
        assertEquals("text/plain", textPart.contentType!!.utf8())
        assertEquals(CharacterSets.UTF_8, textPart.charset)
        assertEquals("text_0.txt", textPart.contentLocation!!.utf8())
        assertEquals("Cześć! Pozdrowienia znad morza.", textPart.data!!.utf8())

        val imagePart = body.getPart(2)
        assertEquals("image/jpeg", imagePart.contentType!!.utf8())
        assertEquals("image_0.jpg", imagePart.name!!.utf8())
        assertEquals("attachment", imagePart.contentDisposition!!.utf8())
        assertEquals("photo.jpg", imagePart.filename!!.utf8())
        assertEquals("<image_0>", imagePart.contentId!!.utf8())
        assertArrayEquals(image, imagePart.data)
        assertEquals("image_0.jpg", imagePart.generateLocation())
    }

    @Test
    fun contentDispositionCanBeIgnored() {
        // Without parsing Content-Disposition, its value length octet reads as an unsupported header, which skips the rest of the part's headers.
        val pdu = bytes(
            retrieveConfHeaders(bytes(0xA3)), // Content-Type: multipart/mixed (0x23 | 0x80)
            0x01,
            multipartEntry(bytes(0x9E, 0xC5, withLength(0x81), 0xC0, 0x22, text("<image_0>")), image),
        )
        val part = (PduParser(pdu, false).parse() as RetrieveConf).body!!.getPart(0)
        assertNull(part.contentDisposition)
        assertNull(part.contentId)
        // A part with no name, filename, Content-Location or Content-ID gets a Content-Location from the clock.
        assertTrue(part.contentLocation!!.isNotEmpty())
        assertArrayEquals(image, part.data)
    }

    @Test
    fun retrieveConfMultipartMixed() {
        val pdu = bytes(
            retrieveConfHeaders(bytes(0xA3)), // Content-Type: multipart/mixed (0x23 | 0x80), Constrained-media without parameters
            0x02,
            multipartEntry(
                bytes(0x83, 0x8E, text("text_0.txt")), // text/plain without a charset
                "Bez kodowania".toByteArray(Charsets.UTF_8),
            ),
            multipartEntry(
                bytes(0x9E, 0x8E, text("image_0.jpg")),
                image,
            ),
        )
        val conf = PduParser(pdu, true).parse() as RetrieveConf
        assertEquals(ContentType.MMS_MULTIPART_MIXED, conf.contentType!!.utf8())
        val body = conf.body!!
        assertEquals(2, body.partsNum)
        // No type or start parameter: the parts keep their order.
        assertEquals("text/plain", body.getPart(0).contentType!!.utf8())
        assertEquals(0, body.getPart(0).charset)
        assertEquals("Bez kodowania", body.getPart(0).data!!.utf8())
        assertEquals("image_0.jpg", body.getPart(1).contentLocation!!.utf8())
        assertArrayEquals(image, body.getPart(1).data)
    }

    @Test
    fun transferEncodingSpelledOutNormally() {
        // AOSP consumed the first octet of a part header's text name, so "Content-Transfer-Encoding" arrived as "ontent-Transfer-Encoding" and the data stayed encoded; now it is recognized and decoded.
        val pdu = bytes(
            retrieveConfHeaders(bytes(0xA3)),
            0x02,
            multipartEntry(
                bytes(0x83, 0x8E, text("text_0.txt"), text("Content-Transfer-Encoding"), text("quoted-printable")),
                "Za=C5=BC=C3=B3=C5=82=C4=87".toByteArray(Charsets.US_ASCII),
            ),
            multipartEntry(
                bytes(0x9E, 0x8E, text("image_0.jpg"), text("Content-Transfer-Encoding"), text("base64"), 0xC0, 0x22, text("<image_0>")),
                java.util.Base64.getMimeEncoder().encode(image),
            ),
        )
        val body = (PduParser(pdu, true).parse() as RetrieveConf).body!!
        assertEquals("quoted-printable", body.getPart(0).contentTransferEncoding!!.utf8())
        assertEquals("Zażółć", body.getPart(0).data!!.utf8())
        assertEquals("base64", body.getPart(1).contentTransferEncoding!!.utf8())
        // The headers after it are still read.
        assertEquals("<image_0>", body.getPart(1).contentId!!.utf8())
        assertArrayEquals(image, body.getPart(1).data)
    }

    @Test
    fun transferEncodedParts() {
        // The variant AOSP did recognize: a Quote (0x7F) before the name.
        val pdu = bytes(
            retrieveConfHeaders(bytes(0xA3)),
            0x02,
            multipartEntry(
                bytes(
                    withLength(0x83, 0x81, text("utf-8")), // text/plain; charset as a Text-string
                    0x8E, text("text_0.txt"),
                    0x7F, text("Content-Transfer-Encoding"), text("quoted-printable"), // a header without an assigned number: name and value
                ),
                "Za=C5=BC=C3=B3=C5=82=C4=87 g=C4=99=C5=9Bl=\r\n=C4=85 ja=C5=BA=C5=84".toByteArray(Charsets.US_ASCII),
            ),
            multipartEntry(
                bytes(0x9E, 0x8E, text("image_0.jpg"), 0x7F, text("content-transfer-encoding"), text("BASE64")),
                java.util.Base64.getMimeEncoder().encode(image),
            ),
        )
        val body = (PduParser(pdu, true).parse() as RetrieveConf).body!!
        assertEquals(CharacterSets.UTF_8, body.getPart(0).charset)
        assertEquals("quoted-printable", body.getPart(0).contentTransferEncoding!!.utf8())
        assertEquals("Zażółć gęślą jaźń", body.getPart(0).data!!.utf8())
        assertArrayEquals(image, body.getPart(1).data)
    }

    @Test
    fun charsetParameterAsLongInteger() {
        // Content-Type text/plain with charset Big5 (2026) as a Long-integer of 2 octets.
        val pdu = bytes(
            retrieveConfHeaders(bytes(0xA3)),
            0x01,
            multipartEntry(bytes(withLength(0x83, 0x81, 0x02, 0x07, 0xEA), 0x8E, text("a.txt")), bytes(0xA7, 0x41, 0xA6, 0x6E)),
        )
        assertEquals(CharacterSets.BIG5, (PduParser(pdu, true).parse() as RetrieveConf).body!!.getPart(0).charset)
    }

    @Test
    fun charsetParameterByAnotherName() {
        // A charset name that is not a well-known one keeps the number 0 (any charset) and its name, which the runtime knows.
        val pdu = bytes(
            retrieveConfHeaders(bytes(0xA3)),
            0x01,
            multipartEntry(bytes(withLength(0x83, 0x81, text("windows-1250")), 0x8E, text("a.txt")), "Zażółć".toByteArray(charset("windows-1250"))),
        )
        val part = (PduParser(pdu, true).parse() as RetrieveConf).body!!.getPart(0)
        assertEquals(CharacterSets.ANY_CHARSET, part.charset)
        assertEquals("windows-1250", part.charsetName)
        assertEquals("Zażółć", String(part.data!!, part.javaCharset()!!))
    }

    @Test
    fun unknownContentTypeParametersAreSkippedByTheirValue() {
        // multipart/related with start-info (a Text-string), an untyped parameter (name and value), a Q-value (0x80, one octet), then start without angle brackets. AOSP skipped everything after the first unknown parameter and lost start.
        val related = bytes(
            retrieveConfHeaders(withLength(0xB3, 0x8B, text("i"), text("x"), text("y"), 0x80, 0x64, 0x8A, text("smil"))),
            0x02,
            multipartEntry(bytes(0x83, 0xC0, 0x22, text("<text_0>")), "a".toByteArray(Charsets.UTF_8)),
            multipartEntry(bytes(text("application/smil"), 0xC0, 0x22, text("<smil>")), smil.toByteArray(Charsets.UTF_8)),
        )
        // "start" smil matches the Content-ID <smil>: the SMIL part comes first.
        assertEquals("<smil>", (PduParser(related, true).parse() as RetrieveConf).body!!.getPart(0).contentId!!.utf8())

        // Without start, the "type" parameter after an unknown Short-integer one (0x96, size) picks the root by content type.
        val typed = bytes(
            retrieveConfHeaders(withLength(0xB3, 0x96, 0x85, 0x89, 0x9E)),
            0x02,
            multipartEntry(bytes(0x83, 0x8E, text("a.txt")), "a".toByteArray(Charsets.UTF_8)),
            multipartEntry(bytes(0x9E, 0x8E, text("b.jpg")), image),
        )
        assertEquals("image/jpeg", (PduParser(typed, true).parse() as RetrieveConf).body!!.getPart(0).contentType!!.utf8())
    }

    @Test
    fun emptyTransferEncodingIsIgnored() {
        // A Content-Transfer-Encoding header without a value: AOSP threw and lost the message.
        val pdu = bytes(
            retrieveConfHeaders(bytes(0xA3)),
            0x01,
            multipartEntry(bytes(0x83, 0x8E, text("a.txt"), text("Content-Transfer-Encoding"), 0x00), "abc".toByteArray(Charsets.UTF_8)),
        )
        val part = (PduParser(pdu, true).parse() as RetrieveConf).body!!.getPart(0)
        assertNull(part.contentTransferEncoding)
        assertEquals("abc", part.data!!.utf8())
    }

    @Test
    fun alternativeTakesItsFirstPart() {
        val alternative = bytes(
            0x02,
            multipartEntry(bytes(0x83, 0x8E, text("a.txt")), "plain".toByteArray(Charsets.UTF_8)),
            multipartEntry(bytes(0x82, 0x8E, text("a.html")), "<b>html</b>".toByteArray(Charsets.UTF_8)),
        )
        val pdu = bytes(retrieveConfHeaders(bytes(0xA3)), 0x01, multipartEntry(bytes(0xA6), alternative)) // a multipart/alternative (0x26 | 0x80) part
        val part = (PduParser(pdu, true).parse() as RetrieveConf).body!!.getPart(0)
        assertEquals("text/plain", part.contentType!!.utf8())
        assertEquals("plain", part.data!!.utf8())
    }

    @Test
    fun deeplyNestedAlternativeDoesNotOverflow() {
        // 20,000 multipart/alternative parts inside each other (AOSP recursed into each and overflowed the stack): only the first level is parsed, the one inside stays an opaque part.
        var inner = bytes(0x01, multipartEntry(bytes(0x83), "x".toByteArray(Charsets.UTF_8)))
        repeat(20_000) { inner = bytes(0x01, multipartEntry(bytes(0xA6), inner)) }
        val pdu = bytes(retrieveConfHeaders(bytes(0xA3)), inner)
        val conf = PduParser(pdu, true).parse() as RetrieveConf
        val part = conf.body!!.getPart(0)
        assertEquals(ContentType.MMS_MULTIPART_ALTERNATIVE, part.contentType!!.utf8())
        assertTrue(part.data!!.isNotEmpty())
    }

    @Test
    fun charsetParameterNamesAreExact() {
        // A charset name that is not one of the well-known ones exactly ("UTF-8" in capitals) becomes the any-charset (0).
        val pdu = bytes(
            retrieveConfHeaders(bytes(0xA3)),
            0x01,
            multipartEntry(bytes(withLength(0x83, 0x81, text("UTF-8")), 0x8E, text("a.txt")), "x".toByteArray(Charsets.UTF_8)),
        )
        val part = (PduParser(pdu, true).parse() as RetrieveConf).body!!.getPart(0)
        assertEquals(CharacterSets.ANY_CHARSET, part.charset)
        assertEquals("UTF-8", part.charsetName)
    }

    @Test
    fun retrieveConfWithErrorHasNoBody() {
        val pdu = bytes(
            0x8C, 0x84, 0x8D, 0x92,
            0x85, 0x04, 0x69, 0x2C, 0xDA, 0x80,
            0x99, 0xE2, // X-Mms-Retrieve-Status: Error-permanent-message-not-found
            0x9A, text("Expired"), // X-Mms-Retrieve-Text
            0x84, 0xA3,
        )
        val conf = PduParser(pdu, true).parse() as RetrieveConf
        assertEquals(PduHeaders.RETRIEVE_STATUS_ERROR_PERMANENT_MESSAGE_NOT_FOUND, conf.retrieveStatus)
        assertEquals("Expired", conf.retrieveText!!.string)
        assertNull(conf.body)
    }

    @Test
    fun retrieveConfMustBeMultipart() {
        val pdu = bytes(0x8C, 0x84, 0x8D, 0x92, 0x85, 0x01, 0x01, 0x84, 0x83, 0x00) // Content-Type: text/plain, no parts
        assertNull(PduParser(pdu, true).parse())
    }

    @Test
    fun sendConfAndDeliveryInd() {
        val conf = PduParser(bytes(0x8C, 0x81, 0x98, text("T-1"), 0x8D, 0x92, 0x92, 0x80, 0x8B, text("msg-2")), true).parse() as SendConf
        assertEquals(PduHeaders.RESPONSE_STATUS_OK, conf.responseStatus)
        assertEquals("msg-2", conf.messageId!!.utf8())

        val ind = PduParser(bytes(0x8C, 0x86, 0x8D, 0x92, 0x8B, text("msg-2"), 0x97, text("+48600100200/TYPE=PLMN"), 0x85, 0x01, 0x05, 0x95, 0x81), true).parse() as DeliveryInd
        assertEquals("msg-2", ind.messageId!!.utf8())
        assertEquals(listOf("+48600100200"), ind.to!!.map { it.string })
        assertEquals(5L, ind.date)
        assertEquals(PduHeaders.STATUS_RETRIEVED, ind.status)
    }
}
