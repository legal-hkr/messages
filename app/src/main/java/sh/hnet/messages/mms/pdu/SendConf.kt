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
 * M-Send.conf PDU: the MMSC's answer to an M-Send.req. Made by the Proxy-Relay server, so in the app only the parser makes it.
 */
class SendConf internal constructor(headers: PduHeaders) : GenericPdu(headers) {
    constructor() : this(PduHeaders()) {
        messageType = PduHeaders.MESSAGE_TYPE_SEND_CONF
    }

    /** Message-ID. */
    var messageId: ByteArray?
        get() = pduHeaders.getTextString(PduHeaders.MESSAGE_ID)
        set(value) = pduHeaders.setTextString(value, PduHeaders.MESSAGE_ID)

    /** X-Mms-Response-Status. */
    var responseStatus: Int
        get() = pduHeaders.getOctet(PduHeaders.RESPONSE_STATUS)
        set(value) = pduHeaders.setOctet(value, PduHeaders.RESPONSE_STATUS)

    /** X-Mms-Transaction-Id. */
    var transactionId: ByteArray?
        get() = pduHeaders.getTextString(PduHeaders.TRANSACTION_ID)
        set(value) = pduHeaders.setTextString(value, PduHeaders.TRANSACTION_ID)
}
