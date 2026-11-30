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

import java.io.ByteArrayOutputStream

/**
 * The quoted-printable decoder of MMS parts sent with `Content-Transfer-Encoding: quoted-printable`.
 */
object QuotedPrintable {
    private const val ESCAPE_CHAR = '='.code

    /**
     * Decodes an array of quoted-printable characters into an array of original bytes. Escaped characters are converted back to their original representation. This function implements a subset of quoted-printable encoding specification (rule #1 and rule #2) as defined in RFC 1521.
     *
     * @return the original bytes, null if quoted-printable decoding is unsuccessful.
     */
    fun decodeQuotedPrintable(bytes: ByteArray?): ByteArray? {
        if (bytes == null) return null
        val buffer = ByteArrayOutputStream()
        var i = 0
        while (i < bytes.size) {
            val b = bytes[i].toInt()
            if (b == ESCAPE_CHAR) {
                // A soft line break ("=" CR LF, or "=" LF as some senders write it; AOSP knew CR LF only) is dropped; an escape cut off by the end of the data fails the whole decoding.
                if (i + 1 >= bytes.size) return null
                if (bytes[i + 1].toInt() == '\n'.code) {
                    i += 2
                    continue
                }
                if (bytes[i + 1].toInt() == '\r'.code) {
                    if (i + 2 >= bytes.size) return null
                    if (bytes[i + 2].toInt() == '\n'.code) {
                        i += 3
                        continue
                    }
                }
                if (i + 2 >= bytes.size) return null
                val u = Character.digit(bytes[++i].toInt().toChar(), 16)
                val l = Character.digit(bytes[++i].toInt().toChar(), 16)
                if (u == -1 || l == -1) return null
                buffer.write((u shl 4) + l)
            } else {
                buffer.write(b)
            }
            i++
        }
        return buffer.toByteArray()
    }
}
