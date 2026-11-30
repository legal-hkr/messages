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
 * M-Read-Orig.ind PDU: a recipient's read report for a sent message, forwarded by the MMSC. Made by the Proxy-Relay server, so in the app only the parser makes it.
 */
class ReadOrigInd internal constructor(headers: PduHeaders) : GenericPdu(headers) {
    constructor() : this(PduHeaders()) {
        messageType = PduHeaders.MESSAGE_TYPE_READ_ORIG_IND
    }

    /** Date in seconds, -1 when not set. */
    var date: Long
        get() = pduHeaders.getLongInteger(PduHeaders.DATE)
        set(value) = pduHeaders.setLongInteger(value, PduHeaders.DATE)

    /** Message-ID. */
    var messageId: ByteArray?
        get() = pduHeaders.getTextString(PduHeaders.MESSAGE_ID)
        set(value) = pduHeaders.setTextString(value, PduHeaders.MESSAGE_ID)

    /** X-Mms-Read-Status. */
    var readStatus: Int
        get() = pduHeaders.getOctet(PduHeaders.READ_STATUS)
        set(value) = pduHeaders.setOctet(value, PduHeaders.READ_STATUS)

    /** To values. */
    var to: List<EncodedStringValue>?
        get() = pduHeaders.getEncodedStringValues(PduHeaders.TO)
        set(value) = pduHeaders.setEncodedStringValues(value, PduHeaders.TO)
}
