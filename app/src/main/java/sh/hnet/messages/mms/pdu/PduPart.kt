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

import java.nio.charset.Charset

/**
 * One part of an MMS body: its part headers (content type and its parameters, Content-ID, Content-Location, Content-Disposition, Content-Transfer-Encoding) and its data.
 *
 * The data is either in memory ([data]) or elsewhere, named by [dataUri] (AOSP's Android `Uri`, here a plain string the app resolves; the composer asks its [PartData] for such parts). Setting a header to null throws [NullPointerException], as AOSP's setters do.
 */
class PduPart {
    /** The part data, or null if it wasn't set or is stored elsewhere ([dataUri]). */
    var data: ByteArray? = null

    /** Where the part data is when it is not in memory (a content URI as a string), or null. */
    var dataUri: String? = null

    /**
     * The Content-ID, always in angle brackets: a value set without them gets them. Setting null or an empty value throws [IllegalArgumentException].
     */
    var contentId: ByteArray? = null
        set(value) {
            if (value == null || value.isEmpty()) throw IllegalArgumentException("Content-Id may not be null or empty.")
            if (value.size > 1 && value[0] == '<'.code.toByte() && value[value.size - 1] == '>'.code.toByte()) {
                field = value
                return
            }
            // Insert beginning '<' and trailing '>' for Content-Id.
            val buffer = ByteArray(value.size + 2)
            buffer[0] = '<'.code.toByte()
            buffer[buffer.size - 1] = '>'.code.toByte()
            value.copyInto(buffer, 1)
            field = buffer
        }

    /** The Char-set parameter (an IANA MIBenum number), 0 if it was not set. */
    var charset: Int = 0

    /** The Char-set parameter's name when the PDU gave one that is not a well-known name ([charset] is then 0, any charset); the runtime may still know it. Null otherwise. */
    var charsetName: String? = null

    /** The Java charset of the part's text: by [charsetName] when the runtime knows it, else by [charset]; null when neither is known. */
    fun javaCharset(): Charset? = charsetName?.let(CharacterSets::charsetForName) ?: CharacterSets.getCharset(charset)

    /** The Content-Location value. */
    var contentLocation: ByteArray? = null
        set(value) {
            field = value ?: throw NullPointerException("null content-location")
        }

    /** The Content-Disposition value: "from-data", "attachment", "inline" or the token text the PDU had. */
    var contentDisposition: ByteArray? = null
        set(value) {
            field = value ?: throw NullPointerException("null content-disposition")
        }

    /** The Content-Type value of the part. */
    var contentType: ByteArray? = null
        set(value) {
            field = value ?: throw NullPointerException("null content-type")
        }

    /** The Content-Transfer-Encoding value. */
    var contentTransferEncoding: ByteArray? = null
        set(value) {
            field = value ?: throw NullPointerException("null content-transfer-encoding")
        }

    /** The Content-Type parameter "name". */
    var name: ByteArray? = null
        set(value) {
            field = value ?: throw NullPointerException("null content-id")
        }

    /** The Content-Disposition parameter "filename". */
    var filename: ByteArray? = null
        set(value) {
            field = value ?: throw NullPointerException("null content-id")
        }

    /**
     * A location for the part: its name, else its filename, else its Content-Location, else "cid:" and its Content-ID. Assumption: at least one of them is set (the parser makes sure for incoming parts; outgoing ones must have one, else [NullPointerException]).
     */
    fun generateLocation(): String {
        val location = name ?: filename ?: contentLocation
        return if (location == null) "cid:" + String(contentId!!, Charsets.UTF_8) else String(location, Charsets.UTF_8)
    }

    companion object {
        // Well-Known Parameters.
        const val P_Q = 0x80
        const val P_CHARSET = 0x81
        const val P_LEVEL = 0x82
        const val P_TYPE = 0x83
        const val P_DEP_NAME = 0x85
        const val P_DEP_FILENAME = 0x86
        const val P_DIFFERENCES = 0x87
        const val P_PADDING = 0x88

        // This value of "TYPE" s used with Content-Type: multipart/related
        const val P_CT_MR_TYPE = 0x89
        const val P_DEP_START = 0x8A
        const val P_DEP_START_INFO = 0x8B
        const val P_DEP_COMMENT = 0x8C
        const val P_DEP_DOMAIN = 0x8D
        const val P_MAX_AGE = 0x8E
        const val P_DEP_PATH = 0x8F
        const val P_SECURE = 0x90
        const val P_SEC = 0x91
        const val P_MAC = 0x92
        const val P_CREATION_DATE = 0x93
        const val P_MODIFICATION_DATE = 0x94
        const val P_READ_DATE = 0x95
        const val P_SIZE = 0x96
        const val P_NAME = 0x97
        const val P_FILENAME = 0x98
        const val P_START = 0x99
        const val P_START_INFO = 0x9A
        const val P_COMMENT = 0x9B
        const val P_DOMAIN = 0x9C
        const val P_PATH = 0x9D

        // Header field names.
        const val P_CONTENT_TYPE = 0x91
        const val P_CONTENT_LOCATION = 0x8E
        const val P_CONTENT_ID = 0xC0
        const val P_DEP_CONTENT_DISPOSITION = 0xAE
        const val P_CONTENT_DISPOSITION = 0xC5

        // The next header is unassigned header, use reserved header(0x48) value.
        const val P_CONTENT_TRANSFER_ENCODING = 0xC8

        /** Content-Transfer-Encoding string. */
        const val CONTENT_TRANSFER_ENCODING = "Content-Transfer-Encoding"

        // Value of Content-Transfer-Encoding.
        const val P_BINARY = "binary"
        const val P_7BIT = "7bit"
        const val P_8BIT = "8bit"
        const val P_BASE64 = "base64"
        const val P_QUOTED_PRINTABLE = "quoted-printable"

        // Value of disposition can be set to PduPart when the value is octet in the PDU: "from-data" instead of Form-data<Octet 128>, "attachment" instead of Attachment<Octet 129>, "inline" instead of Inline<Octet 130>.
        internal val DISPOSITION_FROM_DATA: ByteArray get() = "from-data".toByteArray(Charsets.UTF_8)
        internal val DISPOSITION_ATTACHMENT: ByteArray get() = "attachment".toByteArray(Charsets.UTF_8)
        internal val DISPOSITION_INLINE: ByteArray get() = "inline".toByteArray(Charsets.UTF_8)

        // Content-Disposition value.
        const val P_DISPOSITION_FROM_DATA = 0x80
        const val P_DISPOSITION_ATTACHMENT = 0x81
        const val P_DISPOSITION_INLINE = 0x82
    }
}
