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
 * M-Notification.ind PDU: the MMSC's notice (by WAP push) that a message waits to be downloaded from [contentLocation]. Made by the Proxy-Relay server, so in the app only the parser makes it.
 */
class NotificationInd internal constructor(headers: PduHeaders) : GenericPdu(headers) {
    constructor() : this(PduHeaders()) {
        messageType = PduHeaders.MESSAGE_TYPE_NOTIFICATION_IND
    }

    /** X-Mms-Content-Class. */
    var contentClass: Int
        get() = pduHeaders.getOctet(PduHeaders.CONTENT_CLASS)
        set(value) = pduHeaders.setOctet(value, PduHeaders.CONTENT_CLASS)

    /** X-Mms-Content-Location (Uri-value): where to download the message. */
    var contentLocation: ByteArray?
        get() = pduHeaders.getTextString(PduHeaders.CONTENT_LOCATION)
        set(value) = pduHeaders.setTextString(value, PduHeaders.CONTENT_LOCATION)

    /** X-Mms-Expiry in seconds since the epoch (the parser turns a relative value into an absolute one), -1 when not set. */
    var expiry: Long
        get() = pduHeaders.getLongInteger(PduHeaders.EXPIRY)
        set(value) = pduHeaders.setLongInteger(value, PduHeaders.EXPIRY)

    /** X-Mms-Message-Class: "personal", "advertisement", "informational", "auto" or the token text the PDU had. */
    var messageClass: ByteArray?
        get() = pduHeaders.getTextString(PduHeaders.MESSAGE_CLASS)
        set(value) = pduHeaders.setTextString(value, PduHeaders.MESSAGE_CLASS)

    /** X-Mms-Message-Size (Long-integer), -1 when not set. */
    var messageSize: Long
        get() = pduHeaders.getLongInteger(PduHeaders.MESSAGE_SIZE)
        set(value) = pduHeaders.setLongInteger(value, PduHeaders.MESSAGE_SIZE)

    /** Subject. */
    var subject: EncodedStringValue?
        get() = pduHeaders.getEncodedStringValue(PduHeaders.SUBJECT)
        set(value) = pduHeaders.setEncodedStringValue(value, PduHeaders.SUBJECT)

    /** X-Mms-Transaction-Id. */
    var transactionId: ByteArray?
        get() = pduHeaders.getTextString(PduHeaders.TRANSACTION_ID)
        set(value) = pduHeaders.setTextString(value, PduHeaders.TRANSACTION_ID)

    /** X-Mms-Delivery-Report. */
    var deliveryReport: Int
        get() = pduHeaders.getOctet(PduHeaders.DELIVERY_REPORT)
        set(value) = pduHeaders.setOctet(value, PduHeaders.DELIVERY_REPORT)
}
