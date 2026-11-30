/*
 * Copyright (C) 2007-2008 Esmertec AG.
 * Copyright (C) 2007-2008 The Android Open Source Project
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
 * M-Send.req PDU: a message to send. The no-argument constructor fills the mandatory headers (MMS 1.2, multipart/related, From as insert-address-token, a transaction id from the clock).
 */
class SendReq : MultimediaMessagePdu {
    constructor() : super() {
        messageType = PduHeaders.MESSAGE_TYPE_SEND_REQ
        mmsVersion = PduHeaders.CURRENT_MMS_VERSION
        // TODO from AOSP: Content-type must be decided according to whether SMIL part present.
        contentType = ContentType.MMS_MULTIPART_RELATED.toByteArray(Charsets.UTF_8)
        from = EncodedStringValue(PduHeaders.FROM_INSERT_ADDRESS_TOKEN_STR.toByteArray(Charsets.UTF_8))
        transactionId = generateTransactionId()
    }

    /** Used when composing an M-Send.req PDU. */
    constructor(contentType: ByteArray, from: EncodedStringValue, mmsVersion: Int, transactionId: ByteArray) : super() {
        messageType = PduHeaders.MESSAGE_TYPE_SEND_REQ
        this.contentType = contentType
        this.from = from
        this.mmsVersion = mmsVersion
        this.transactionId = transactionId
    }

    /** A PDU with the given headers. */
    internal constructor(headers: PduHeaders) : super(headers)

    /** A PDU with the given headers and body. */
    internal constructor(headers: PduHeaders, body: PduBody?) : super(headers, body)

    private fun generateTransactionId(): ByteArray = ("T" + java.lang.Long.toHexString(System.currentTimeMillis())).toByteArray(Charsets.UTF_8)

    /** Bcc values. */
    var bcc: List<EncodedStringValue>?
        get() = pduHeaders.getEncodedStringValues(PduHeaders.BCC)
        set(value) = pduHeaders.setEncodedStringValues(value, PduHeaders.BCC)

    /** Adds a "Bcc" value. */
    fun addBcc(value: EncodedStringValue) = pduHeaders.appendEncodedStringValue(value, PduHeaders.BCC)

    /** Cc values. */
    var cc: List<EncodedStringValue>?
        get() = pduHeaders.getEncodedStringValues(PduHeaders.CC)
        set(value) = pduHeaders.setEncodedStringValues(value, PduHeaders.CC)

    /** Adds a "Cc" value. */
    fun addCc(value: EncodedStringValue) = pduHeaders.appendEncodedStringValue(value, PduHeaders.CC)

    /** Content-Type of the message (the multipart type; the composer needs a well-known one). */
    var contentType: ByteArray?
        get() = pduHeaders.getTextString(PduHeaders.CONTENT_TYPE)
        set(value) = pduHeaders.setTextString(value, PduHeaders.CONTENT_TYPE)

    /** X-Mms-Delivery-Report. */
    var deliveryReport: Int
        get() = pduHeaders.getOctet(PduHeaders.DELIVERY_REPORT)
        set(value) = pduHeaders.setOctet(value, PduHeaders.DELIVERY_REPORT)

    /** X-Mms-Expiry: Value-length (Absolute-token Date-value | Relative-token Delta-seconds-value); the composer writes it as relative seconds. -1 when not set. */
    var expiry: Long
        get() = pduHeaders.getLongInteger(PduHeaders.EXPIRY)
        set(value) = pduHeaders.setLongInteger(value, PduHeaders.EXPIRY)

    /** X-Mms-Message-Size, -1 when not set. */
    override var messageSize: Long
        get() = pduHeaders.getLongInteger(PduHeaders.MESSAGE_SIZE)
        set(value) = pduHeaders.setLongInteger(value, PduHeaders.MESSAGE_SIZE)

    /** X-Mms-Message-Class: Class-identifier ("personal", "advertisement", "informational", "auto") | Token-text. */
    var messageClass: ByteArray?
        get() = pduHeaders.getTextString(PduHeaders.MESSAGE_CLASS)
        set(value) = pduHeaders.setTextString(value, PduHeaders.MESSAGE_CLASS)

    /** X-Mms-Read-Report. */
    var readReport: Int
        get() = pduHeaders.getOctet(PduHeaders.READ_REPORT)
        set(value) = pduHeaders.setOctet(value, PduHeaders.READ_REPORT)

    /** To values. */
    override var to: List<EncodedStringValue>?
        get() = pduHeaders.getEncodedStringValues(PduHeaders.TO)
        set(value) = pduHeaders.setEncodedStringValues(value, PduHeaders.TO)

    /** X-Mms-Transaction-Id. */
    var transactionId: ByteArray?
        get() = pduHeaders.getTextString(PduHeaders.TRANSACTION_ID)
        set(value) = pduHeaders.setTextString(value, PduHeaders.TRANSACTION_ID)
}
