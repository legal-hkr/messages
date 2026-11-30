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
 * M-Read-Rec.ind PDU: the read report the recipient's phone sends for a message it read.
 */
class ReadRecInd internal constructor(headers: PduHeaders) : GenericPdu(headers) {
    /** Used when composing an M-Read-Rec.ind PDU. */
    constructor(from: EncodedStringValue, messageId: ByteArray, mmsVersion: Int, readStatus: Int, to: List<EncodedStringValue>) : this(PduHeaders()) {
        messageType = PduHeaders.MESSAGE_TYPE_READ_REC_IND
        this.from = from
        this.messageId = messageId
        this.mmsVersion = mmsVersion
        this.to = to
        this.readStatus = readStatus
    }

    /** Date in seconds, -1 when not set. */
    var date: Long
        get() = pduHeaders.getLongInteger(PduHeaders.DATE)
        set(value) = pduHeaders.setLongInteger(value, PduHeaders.DATE)

    /** Message-ID. */
    var messageId: ByteArray?
        get() = pduHeaders.getTextString(PduHeaders.MESSAGE_ID)
        set(value) = pduHeaders.setTextString(value, PduHeaders.MESSAGE_ID)

    /** To values. */
    var to: List<EncodedStringValue>?
        get() = pduHeaders.getEncodedStringValues(PduHeaders.TO)
        set(value) = pduHeaders.setEncodedStringValues(value, PduHeaders.TO)

    /** X-Mms-Read-Status. */
    var readStatus: Int
        get() = pduHeaders.getOctet(PduHeaders.READ_STATUS)
        set(value) = pduHeaders.setOctet(value, PduHeaders.READ_STATUS)
}
