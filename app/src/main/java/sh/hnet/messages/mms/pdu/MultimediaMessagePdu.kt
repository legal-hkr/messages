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
 * A multimedia message PDU (M-Send.req, M-Retrieve.conf): a [GenericPdu] with a body and the message's own headers.
 */
open class MultimediaMessagePdu : GenericPdu {
    constructor() : super()

    /** A PDU with the given headers and body. */
    constructor(header: PduHeaders, body: PduBody?) : super(header) {
        this.body = body
    }

    /** A PDU with the given headers. */
    internal constructor(headers: PduHeaders) : super(headers)

    /** The body. */
    var body: PduBody? = null

    /** Subject. */
    var subject: EncodedStringValue?
        get() = pduHeaders.getEncodedStringValue(PduHeaders.SUBJECT)
        set(value) = pduHeaders.setEncodedStringValue(value, PduHeaders.SUBJECT)

    /** To values. */
    open val to: List<EncodedStringValue>?
        get() = pduHeaders.getEncodedStringValues(PduHeaders.TO)

    /** Adds a "To" value. */
    fun addTo(value: EncodedStringValue) = pduHeaders.appendEncodedStringValue(value, PduHeaders.TO)

    /** X-Mms-Priority. */
    var priority: Int
        get() = pduHeaders.getOctet(PduHeaders.PRIORITY)
        set(value) = pduHeaders.setOctet(value, PduHeaders.PRIORITY)

    /** Date in seconds, -1 when not set. */
    var date: Long
        get() = pduHeaders.getLongInteger(PduHeaders.DATE)
        set(value) = pduHeaders.setLongInteger(value, PduHeaders.DATE)

    /** X-Mms-Message-Size, -1 when not set. */
    open val messageSize: Long
        get() = pduHeaders.getLongInteger(PduHeaders.MESSAGE_SIZE)
}
