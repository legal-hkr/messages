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
 * M-Retrieve.conf PDU: a downloaded message, with its body when the retrieval succeeded. Made by the Proxy-Relay server, so in the app only the parser makes it.
 */
class RetrieveConf : MultimediaMessagePdu {
    constructor() : super() {
        messageType = PduHeaders.MESSAGE_TYPE_RETRIEVE_CONF
    }

    /** A PDU with the given headers. */
    internal constructor(headers: PduHeaders) : super(headers)

    /** A PDU with the given headers and body. */
    internal constructor(headers: PduHeaders, body: PduBody?) : super(headers, body)

    /** Cc values. */
    val cc: List<EncodedStringValue>?
        get() = pduHeaders.getEncodedStringValues(PduHeaders.CC)

    /** Adds a "Cc" value. */
    fun addCc(value: EncodedStringValue) = pduHeaders.appendEncodedStringValue(value, PduHeaders.CC)

    /** Content-Type of the message (the multipart type). */
    var contentType: ByteArray?
        get() = pduHeaders.getTextString(PduHeaders.CONTENT_TYPE)
        set(value) = pduHeaders.setTextString(value, PduHeaders.CONTENT_TYPE)

    /** X-Mms-Delivery-Report. */
    var deliveryReport: Int
        get() = pduHeaders.getOctet(PduHeaders.DELIVERY_REPORT)
        set(value) = pduHeaders.setOctet(value, PduHeaders.DELIVERY_REPORT)

    /** X-Mms-Message-Class: "personal", "advertisement", "informational", "auto" or the token text the PDU had. */
    var messageClass: ByteArray?
        get() = pduHeaders.getTextString(PduHeaders.MESSAGE_CLASS)
        set(value) = pduHeaders.setTextString(value, PduHeaders.MESSAGE_CLASS)

    /** Message-ID. */
    var messageId: ByteArray?
        get() = pduHeaders.getTextString(PduHeaders.MESSAGE_ID)
        set(value) = pduHeaders.setTextString(value, PduHeaders.MESSAGE_ID)

    /** X-Mms-Read-Report. */
    var readReport: Int
        get() = pduHeaders.getOctet(PduHeaders.READ_REPORT)
        set(value) = pduHeaders.setOctet(value, PduHeaders.READ_REPORT)

    /** X-Mms-Retrieve-Status. If the header is not there, it is taken as OK: some carriers may choose to not send this header. */
    var retrieveStatus: Int
        get() = if (pduHeaders.hasHeader(PduHeaders.RETRIEVE_STATUS)) pduHeaders.getOctet(PduHeaders.RETRIEVE_STATUS) else PduHeaders.RETRIEVE_STATUS_OK
        set(value) = pduHeaders.setOctet(value, PduHeaders.RETRIEVE_STATUS)

    /** X-Mms-Retrieve-Text. */
    var retrieveText: EncodedStringValue?
        get() = pduHeaders.getEncodedStringValue(PduHeaders.RETRIEVE_TEXT)
        set(value) = pduHeaders.setEncodedStringValue(value, PduHeaders.RETRIEVE_TEXT)

    /** X-Mms-Transaction-Id. */
    var transactionId: ByteArray?
        get() = pduHeaders.getTextString(PduHeaders.TRANSACTION_ID)
        set(value) = pduHeaders.setTextString(value, PduHeaders.TRANSACTION_ID)
}
