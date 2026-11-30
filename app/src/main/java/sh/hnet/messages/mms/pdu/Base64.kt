/*
 * Copyright (C) 2007 Esmertec AG.
 * Copyright (C) 2007 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Ported to Kotlin for Wiadomości (sh.hnet.messages) from AOSP Messaging's mmslib.
 */

package sh.hnet.messages.mms.pdu

/**
 * The Base64 decoder of MMS parts sent with `Content-Transfer-Encoding: base64` (RFC 2045). Lenient as MIME decoders are, rather than `java.util.Base64`'s basic decoder: characters outside the alphabet (line breaks, octets above 0x7F) are skipped, padding is optional and ends the data.
 */
object Base64 {
    /** Byte used to pad output. */
    private const val PAD: Byte = 61 // '='

    /** The base length. */
    private const val BASELENGTH = 255

    // The value of each base64 character, -1 for the others.
    private val base64Alphabet = ByteArray(BASELENGTH) { -1 }.also { alphabet ->
        for (i in 'Z'.code downTo 'A'.code) alphabet[i] = (i - 'A'.code).toByte()
        for (i in 'z'.code downTo 'a'.code) alphabet[i] = (i - 'a'.code + 26).toByte()
        for (i in '9'.code downTo '0'.code) alphabet[i] = (i - '0'.code + 52).toByte()
        alphabet['+'.code] = 62
        alphabet['/'.code] = 63
    }

    /**
     * Decodes Base64 data into octets. Characters outside the alphabet are skipped (RFC 2045); the first padding character ends the data, and unpadded data decodes as far as its last full octet (a lone sixth of an octet at the end is dropped). AOSP's decoder threw on octets above 0x7F and on padding inside the data, and filled unpadded data with zero octets.
     */
    fun decodeBase64(data: ByteArray): ByteArray {
        // RFC 2045 requires that we discard ALL non-Base64 characters
        val base64Data = discardNonBase64(data)
        // The data ends at the first padding.
        val end = base64Data.indexOf(PAD).let { if (it == -1) base64Data.size else it }

        val decodedData = ByteArray(end * 6 / 8)
        var buffer = 0
        var bits = 0
        var out = 0
        for (i in 0 until end) {
            buffer = (buffer shl 6) or base64Alphabet[base64Data[i].toInt()].toInt()
            bits += 6
            if (bits >= 8) {
                bits -= 8
                decodedData[out++] = (buffer shr bits).toByte()
                buffer = buffer and ((1 shl bits) - 1)
            }
        }
        return decodedData
    }

    /** Whether [octet] is a base64 character or the padding. */
    private fun isBase64(octet: Byte): Boolean = octet == PAD || (octet >= 0 && base64Alphabet[octet.toInt()].toInt() != -1)

    /**
     * Discards any characters outside of the base64 alphabet, per the requirements on page 25 of RFC 2045 - "Any characters outside of the base64 alphabet are to be ignored in base64 encoded data."
     */
    internal fun discardNonBase64(data: ByteArray): ByteArray {
        val groomedData = ByteArray(data.size)
        var bytesCopied = 0
        for (b in data) {
            if (isBase64(b)) groomedData[bytesCopied++] = b
        }
        return groomedData.copyOf(bytesCopied)
    }
}
