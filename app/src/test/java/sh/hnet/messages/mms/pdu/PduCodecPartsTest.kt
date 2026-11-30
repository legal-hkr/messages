package sh.hnet.messages.mms.pdu

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class PduCodecPartsTest {
    @Test
    fun base64DecodesLikeTheStandardDecoder() {
        val data = ByteArray(256) { it.toByte() }
        for (size in listOf(0, 1, 2, 3, 4, 5, 100, 256)) {
            val chunk = data.copyOf(size)
            val encoded = java.util.Base64.getMimeEncoder().encode(chunk)
            assertArrayEquals("size $size", chunk, Base64.decodeBase64(encoded))
        }
    }

    @Test
    fun base64SkipsLineBreaksAndOtherCharacters() {
        // "Zażółć" in UTF-8, wrapped with CR LF and a stray space as MMSCs do.
        val encoded = "WmHF\r\nvMOz xYLE\r\nhw==".toByteArray(Charsets.US_ASCII)
        assertEquals("Zażółć", Base64.decodeBase64(encoded).utf8())
        assertEquals(0, Base64.decodeBase64("====".toByteArray(Charsets.US_ASCII)).size)
    }

    @Test
    fun base64SkipsBytesAboveAscii() {
        // AOSP threw ArrayIndexOutOfBoundsException here (its alphabet indexed by the signed byte); now they are skipped as other non-alphabet characters.
        assertEquals("ABC", Base64.decodeBase64(bytes(0xEF, 0xBB, 0xBF, "QU", 0xFF, "JD", 0xC3, 0xB3)).utf8())
    }

    @Test
    fun base64WithoutOrWithTooMuchPadding() {
        // Unpadded: 6 characters are 4 octets (AOSP made 6, the last two zero).
        assertEquals("ABCD", Base64.decodeBase64("QUJDRA".toByteArray(Charsets.US_ASCII)).utf8())
        assertEquals("ABCDE", Base64.decodeBase64("QUJDREU".toByteArray(Charsets.US_ASCII)).utf8())
        // Padding ends the data, however much of it there is and whatever follows (AOSP could throw).
        assertEquals("A", Base64.decodeBase64("QQ====".toByteArray(Charsets.US_ASCII)).utf8())
        assertEquals("A", Base64.decodeBase64("QQ==QUJD".toByteArray(Charsets.US_ASCII)).utf8())
        assertEquals("AB", Base64.decodeBase64("QUI=\r\n=".toByteArray(Charsets.US_ASCII)).utf8())
    }

    @Test
    fun quotedPrintableSoftBreakWithLineFeedOnly() {
        assertEquals("miasto", QuotedPrintable.decodeQuotedPrintable("mi=\nasto".toByteArray(Charsets.US_ASCII))!!.utf8())
    }

    @Test
    fun partCharsetByNameOrNumber() {
        val part = PduPart()
        part.charset = CharacterSets.ISO_8859_2
        assertEquals(charset("ISO-8859-2"), part.javaCharset())
        part.charsetName = "windows-1250"
        assertEquals(charset("windows-1250"), part.javaCharset())
        part.charsetName = "no-such-charset"
        assertEquals(charset("ISO-8859-2"), part.javaCharset())
        // UCS-2 is read as UTF-16BE.
        assertEquals(Charsets.UTF_16BE, CharacterSets.getCharset(CharacterSets.UCS2))
    }

    @Test
    fun quotedPrintableDecodesEscapesAndSoftBreaks() {
        val encoded = "Za=C5=BC=C3=B3=C5=82=C4=87 mi=\r\nasto=3D".toByteArray(Charsets.US_ASCII)
        assertEquals("Zażółć miasto=", QuotedPrintable.decodeQuotedPrintable(encoded)!!.utf8())
        assertEquals("abc", QuotedPrintable.decodeQuotedPrintable("abc".toByteArray(Charsets.US_ASCII))!!.utf8())
    }

    @Test
    fun quotedPrintableFailsOnBrokenEscapes() {
        assertNull(QuotedPrintable.decodeQuotedPrintable("abc=".toByteArray(Charsets.US_ASCII)))
        assertNull(QuotedPrintable.decodeQuotedPrintable("abc=4".toByteArray(Charsets.US_ASCII)))
        assertNull(QuotedPrintable.decodeQuotedPrintable("abc=XY".toByteArray(Charsets.US_ASCII)))
        assertNull(QuotedPrintable.decodeQuotedPrintable("abc=\r".toByteArray(Charsets.US_ASCII)))
        assertNull(QuotedPrintable.decodeQuotedPrintable(null))
    }

    @Test
    fun characterSetsMapBothWays() {
        assertEquals("utf-8", CharacterSets.getMimeName(CharacterSets.UTF_8))
        assertEquals(CharacterSets.ISO_8859_2, CharacterSets.getMibEnumValue("iso-8859-2"))
        // Exact names only, as in AOSP.
        assertNull(CharacterSets.getMibEnumValue("UTF-8"))
        assertNull(CharacterSets.getMimeName(9999))
        assertEquals(Charsets.UTF_8, CharacterSets.getCharset(CharacterSets.UTF_8))
        // "*" is not a charset name.
        assertNull(CharacterSets.getCharset(CharacterSets.ANY_CHARSET))
    }

    @Test
    fun encodedStringValueDecodesItsCharset() {
        val latin2 = EncodedStringValue(CharacterSets.ISO_8859_2, "Zażółć")
        assertArrayEquals(bytes("Za", 0xBF, 0xF3, 0xB3, 0xE6), latin2.textString)
        assertEquals("Zażółć", latin2.string)
        // An unknown charset reads as ISO-8859-1, the any-charset as UTF-8.
        assertEquals("Ã³", EncodedStringValue(9999, bytes(0xC3, 0xB3)).string)
        assertEquals("ó", EncodedStringValue(CharacterSets.ANY_CHARSET, bytes(0xC3, 0xB3)).string)
        // The default charset is UTF-8.
        assertEquals(CharacterSets.UTF_8, EncodedStringValue("ó").characterSet)
    }

    @Test
    fun encodedStringValueHelpers() {
        val values = EncodedStringValue.extract("+48500100200;;anna@example.com;")!!
        assertEquals(listOf("+48500100200", "anna@example.com"), values.map { it.string })
        assertEquals("+48500100200;anna@example.com", EncodedStringValue.concat(values))
        assertNull(EncodedStringValue.extract(";;"))
        assertEquals(listOf("a", "b"), EncodedStringValue("a,b,,").split(",").map { it.string })
        val copy = EncodedStringValue.copy(values[0])!!
        copy.appendTextString("/TYPE=PLMN".toByteArray(Charsets.UTF_8))
        assertEquals("+48500100200", values[0].string)
        assertEquals("+48500100200/TYPE=PLMN", copy.string)
    }

    @Test
    fun partContentIdGetsAngleBrackets() {
        val part = PduPart()
        part.contentId = "image_0".toByteArray(Charsets.UTF_8)
        assertEquals("<image_0>", part.contentId!!.utf8())
        part.contentId = "<smil>".toByteArray(Charsets.UTF_8)
        assertEquals("<smil>", part.contentId!!.utf8())
        assertThrows(IllegalArgumentException::class.java) { part.contentId = ByteArray(0) }
        assertThrows(NullPointerException::class.java) { part.contentType = null }
    }

    @Test
    fun partLocationFallsBackInOrder() {
        val part = PduPart()
        part.contentId = "a".toByteArray(Charsets.UTF_8)
        assertEquals("cid:<a>", part.generateLocation())
        part.contentLocation = "loc.jpg".toByteArray(Charsets.UTF_8)
        assertEquals("loc.jpg", part.generateLocation())
        part.filename = "file.jpg".toByteArray(Charsets.UTF_8)
        assertEquals("file.jpg", part.generateLocation())
        part.name = "name.jpg".toByteArray(Charsets.UTF_8)
        assertEquals("name.jpg", part.generateLocation())
    }

    @Test
    fun headersCheckOctetValues() {
        val headers = PduHeaders()
        assertThrows(InvalidHeaderValueException::class.java) { headers.setOctet(0x85, PduHeaders.DELIVERY_REPORT) }
        // Status values out of range become their generic failures, an unknown version the current one.
        headers.setOctet(0xC5, PduHeaders.RETRIEVE_STATUS)
        assertEquals(PduHeaders.RETRIEVE_STATUS_ERROR_TRANSIENT_FAILURE, headers.getOctet(PduHeaders.RETRIEVE_STATUS))
        headers.setOctet(0xF0, PduHeaders.RESPONSE_STATUS)
        assertEquals(PduHeaders.RESPONSE_STATUS_ERROR_PERMANENT_FAILURE, headers.getOctet(PduHeaders.RESPONSE_STATUS))
        headers.setOctet(0x20, PduHeaders.MMS_VERSION)
        assertEquals(PduHeaders.CURRENT_MMS_VERSION, headers.getOctet(PduHeaders.MMS_VERSION))
        assertThrows(RuntimeException::class.java) { headers.setOctet(0x80, PduHeaders.SUBJECT) }
        assertEquals(-1L, headers.getLongInteger(PduHeaders.DATE))
        assertEquals(0, headers.getOctet(PduHeaders.PRIORITY))
    }
}
