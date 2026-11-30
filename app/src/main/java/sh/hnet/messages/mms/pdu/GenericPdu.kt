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
 * An MMS PDU: its headers, with the fields every message type has (message type, MMS version, From). [PduParser] returns its subclasses; [PduComposer] encodes them.
 *
 * Setters of octet fields throw [InvalidHeaderValueException] for a value the field doesn't take; setting a value to null throws [NullPointerException], as in AOSP.
 */
open class GenericPdu internal constructor(
    /** The headers of this PDU. */
    internal val pduHeaders: PduHeaders,
) {
    constructor() : this(PduHeaders())

    /** X-Mms-Message-Type. */
    var messageType: Int
        get() = pduHeaders.getOctet(PduHeaders.MESSAGE_TYPE)
        set(value) = pduHeaders.setOctet(value, PduHeaders.MESSAGE_TYPE)

    /** X-Mms-MMS-Version. */
    var mmsVersion: Int
        get() = pduHeaders.getOctet(PduHeaders.MMS_VERSION)
        set(value) = pduHeaders.setOctet(value, PduHeaders.MMS_VERSION)

    /** From-value = Value-length (Address-present-token Encoded-string-value | Insert-address-token). */
    var from: EncodedStringValue?
        get() = pduHeaders.getEncodedStringValue(PduHeaders.FROM)
        set(value) = pduHeaders.setEncodedStringValue(value, PduHeaders.FROM)

    /** Whether the PDU has a value for header [field]. */
    fun hasHeader(field: Int): Boolean = pduHeaders.hasHeader(field)
}
