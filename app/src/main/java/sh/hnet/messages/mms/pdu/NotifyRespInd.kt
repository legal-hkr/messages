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
 * M-NotifyResp.ind PDU: the answer to an M-Notification.ind (retrieved, deferred, rejected...).
 */
class NotifyRespInd internal constructor(headers: PduHeaders) : GenericPdu(headers) {
    /** Used when composing an M-NotifyResp.ind PDU. */
    constructor(mmsVersion: Int, transactionId: ByteArray, status: Int) : this(PduHeaders()) {
        messageType = PduHeaders.MESSAGE_TYPE_NOTIFYRESP_IND
        this.mmsVersion = mmsVersion
        this.transactionId = transactionId
        this.status = status
    }

    /** X-Mms-Report-Allowed. */
    var reportAllowed: Int
        get() = pduHeaders.getOctet(PduHeaders.REPORT_ALLOWED)
        set(value) = pduHeaders.setOctet(value, PduHeaders.REPORT_ALLOWED)

    /** X-Mms-Status. */
    var status: Int
        get() = pduHeaders.getOctet(PduHeaders.STATUS)
        set(value) = pduHeaders.setOctet(value, PduHeaders.STATUS)

    /** X-Mms-Transaction-Id. */
    var transactionId: ByteArray?
        get() = pduHeaders.getTextString(PduHeaders.TRANSACTION_ID)
        set(value) = pduHeaders.setTextString(value, PduHeaders.TRANSACTION_ID)
}
