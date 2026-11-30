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
 * The header fields of an MMS PDU (OMA-TS-MMS-ENC 1.3): the field and value constants, and the typed store of one PDU's header values that [GenericPdu] and its subclasses read and write.
 */
class PduHeaders {
    // A To/Cc/Bcc value kept apart from the other values, so reading it back needs no unchecked cast.
    private class AddressList(val values: ArrayList<EncodedStringValue>)

    /** The values of all headers, keyed by header field. */
    private val headerMap = HashMap<Int, Any>()

    /** Returns the octet value of [field], or 0 when it is not set. */
    internal fun getOctet(field: Int): Int = headerMap[field] as Int? ?: 0

    /**
     * Sets the octet value of [field]. Some fields only accept certain values (else [InvalidHeaderValueException]); the status fields map unknown values to their generic failure as OMA-TS-MMS-ENC 1.3 says; a field that is not an octet field throws [RuntimeException].
     */
    internal fun setOctet(value: Int, field: Int) {
        var octet = value
        // Check whether this field can be set for specific header and check validity of the field.
        when (field) {
            REPORT_ALLOWED, ADAPTATION_ALLOWED, DELIVERY_REPORT, DRM_CONTENT, DISTRIBUTION_INDICATOR, QUOTAS, READ_REPORT, STORE, STORED, TOTALS, SENDER_VISIBILITY ->
                if (VALUE_YES != octet && VALUE_NO != octet) throw InvalidHeaderValueException("Invalid Octet value!")
            READ_STATUS ->
                if (READ_STATUS_READ != octet && READ_STATUS__DELETED_WITHOUT_BEING_READ != octet) throw InvalidHeaderValueException("Invalid Octet value!")
            CANCEL_STATUS ->
                if (CANCEL_STATUS_REQUEST_SUCCESSFULLY_RECEIVED != octet && CANCEL_STATUS_REQUEST_CORRUPTED != octet) throw InvalidHeaderValueException("Invalid Octet value!")
            PRIORITY ->
                if (octet < PRIORITY_LOW || octet > PRIORITY_HIGH) throw InvalidHeaderValueException("Invalid Octet value!")
            STATUS ->
                if (octet < STATUS_EXPIRED || octet > STATUS_UNREACHABLE) throw InvalidHeaderValueException("Invalid Octet value!")
            REPLY_CHARGING ->
                if (octet < REPLY_CHARGING_REQUESTED || octet > REPLY_CHARGING_ACCEPTED_TEXT_ONLY) throw InvalidHeaderValueException("Invalid Octet value!")
            MM_STATE ->
                if (octet < MM_STATE_DRAFT || octet > MM_STATE_FORWARDED) throw InvalidHeaderValueException("Invalid Octet value!")
            RECOMMENDED_RETRIEVAL_MODE ->
                if (RECOMMENDED_RETRIEVAL_MODE_MANUAL != octet) throw InvalidHeaderValueException("Invalid Octet value!")
            CONTENT_CLASS ->
                if (octet < CONTENT_CLASS_TEXT || octet > CONTENT_CLASS_CONTENT_RICH) throw InvalidHeaderValueException("Invalid Octet value!")
            RETRIEVE_STATUS ->
                // According to oma-ts-mms-enc-v1_3, section 7.3.50, we modify the invalid value.
                if (octet > RETRIEVE_STATUS_ERROR_TRANSIENT_NETWORK_PROBLEM && octet < RETRIEVE_STATUS_ERROR_PERMANENT_FAILURE) {
                    octet = RETRIEVE_STATUS_ERROR_TRANSIENT_FAILURE
                } else if (octet > RETRIEVE_STATUS_ERROR_PERMANENT_CONTENT_UNSUPPORTED && octet <= RETRIEVE_STATUS_ERROR_END) {
                    octet = RETRIEVE_STATUS_ERROR_PERMANENT_FAILURE
                } else if (octet < RETRIEVE_STATUS_OK || (octet > RETRIEVE_STATUS_OK && octet < RETRIEVE_STATUS_ERROR_TRANSIENT_FAILURE) || octet > RETRIEVE_STATUS_ERROR_END) {
                    octet = RETRIEVE_STATUS_ERROR_PERMANENT_FAILURE
                }
            STORE_STATUS ->
                // According to oma-ts-mms-enc-v1_3, section 7.3.58, we modify the invalid value.
                if (octet > STORE_STATUS_ERROR_TRANSIENT_NETWORK_PROBLEM && octet < STORE_STATUS_ERROR_PERMANENT_FAILURE) {
                    octet = STORE_STATUS_ERROR_TRANSIENT_FAILURE
                } else if (octet > STORE_STATUS_ERROR_PERMANENT_MMBOX_FULL && octet <= STORE_STATUS_ERROR_END) {
                    octet = STORE_STATUS_ERROR_PERMANENT_FAILURE
                } else if (octet < STORE_STATUS_SUCCESS || (octet > STORE_STATUS_SUCCESS && octet < STORE_STATUS_ERROR_TRANSIENT_FAILURE) || octet > STORE_STATUS_ERROR_END) {
                    octet = STORE_STATUS_ERROR_PERMANENT_FAILURE
                }
            RESPONSE_STATUS ->
                // According to oma-ts-mms-enc-v1_3, section 7.3.48, we modify the invalid value.
                if (octet > RESPONSE_STATUS_ERROR_TRANSIENT_PARTIAL_SUCCESS && octet < RESPONSE_STATUS_ERROR_PERMANENT_FAILURE) {
                    octet = RESPONSE_STATUS_ERROR_TRANSIENT_FAILURE
                } else if ((octet > RESPONSE_STATUS_ERROR_PERMANENT_LACK_OF_PREPAID && octet <= RESPONSE_STATUS_ERROR_PERMANENT_END) ||
                    octet < RESPONSE_STATUS_OK ||
                    (octet > RESPONSE_STATUS_ERROR_UNSUPPORTED_MESSAGE && octet < RESPONSE_STATUS_ERROR_TRANSIENT_FAILURE) ||
                    octet > RESPONSE_STATUS_ERROR_PERMANENT_END
                ) {
                    octet = RESPONSE_STATUS_ERROR_PERMANENT_FAILURE
                }
            MMS_VERSION ->
                // Current version is the default value.
                if (octet < MMS_VERSION_1_0 || octet > MMS_VERSION_1_3) octet = CURRENT_MMS_VERSION
            MESSAGE_TYPE ->
                if (octet < MESSAGE_TYPE_SEND_REQ || octet > MESSAGE_TYPE_CANCEL_CONF) throw InvalidHeaderValueException("Invalid Octet value!")
            // This header value should not be Octet.
            else -> throw RuntimeException("Invalid header field!")
        }
        headerMap[field] = octet
    }

    /** Returns the Text-string value of [field], or null when it is not set. */
    internal fun getTextString(field: Int): ByteArray? = headerMap[field] as ByteArray?

    /** Sets the Text-string value of [field]; null throws [NullPointerException], a field that is not a Text-string field throws [RuntimeException]. */
    internal fun setTextString(value: ByteArray?, field: Int) {
        if (value == null) throw NullPointerException()
        when (field) {
            TRANSACTION_ID, REPLY_CHARGING_ID, AUX_APPLIC_ID, APPLIC_ID, REPLY_APPLIC_ID, MESSAGE_ID, REPLACE_ID, CANCEL_ID, CONTENT_LOCATION, MESSAGE_CLASS, CONTENT_TYPE -> Unit
            // This header value should not be Text-String.
            else -> throw RuntimeException("Invalid header field!")
        }
        headerMap[field] = value
    }

    /** Returns the Encoded-string-value of [field], or null when it is not set. */
    internal fun getEncodedStringValue(field: Int): EncodedStringValue? = headerMap[field] as EncodedStringValue?

    /** Returns the To, Cc or Bcc values of [field], or null when none is set. */
    internal fun getEncodedStringValues(field: Int): List<EncodedStringValue>? = (headerMap[field] as AddressList?)?.values?.toList()

    /** Sets the Encoded-string-value of [field]; null throws [NullPointerException], a field that is not an Encoded-string-value field throws [RuntimeException]. */
    internal fun setEncodedStringValue(value: EncodedStringValue?, field: Int) {
        if (value == null) throw NullPointerException()
        when (field) {
            SUBJECT, RECOMMENDED_RETRIEVAL_MODE_TEXT, RETRIEVE_TEXT, STATUS_TEXT, STORE_STATUS_TEXT, RESPONSE_TEXT, FROM, PREVIOUSLY_SENT_BY, MM_FLAGS -> Unit
            // This header value should not be Encoded-String-Value.
            else -> throw RuntimeException("Invalid header field!")
        }
        headerMap[field] = value
    }

    /** Sets the To, Cc or Bcc values of [field]; null throws [NullPointerException], another field throws [RuntimeException]. */
    internal fun setEncodedStringValues(value: List<EncodedStringValue>?, field: Int) {
        if (value == null) throw NullPointerException()
        when (field) {
            BCC, CC, TO -> Unit
            // This header value should not be Encoded-String-Value.
            else -> throw RuntimeException("Invalid header field!")
        }
        headerMap[field] = AddressList(ArrayList(value))
    }

    /** Appends one value to the To, Cc or Bcc values of [field]; null throws [NullPointerException], another field throws [RuntimeException]. */
    internal fun appendEncodedStringValue(value: EncodedStringValue?, field: Int) {
        if (value == null) throw NullPointerException()
        when (field) {
            BCC, CC, TO -> Unit
            else -> throw RuntimeException("Invalid header field!")
        }
        val list = headerMap[field] as AddressList? ?: AddressList(ArrayList())
        list.values.add(value)
        headerMap[field] = list
    }

    /** Returns the Long-integer value of [field], or -1 when it is not set. */
    internal fun getLongInteger(field: Int): Long = headerMap[field] as Long? ?: -1

    /** Sets the Long-integer value of [field]; a field that is not a Long-integer field throws [RuntimeException]. */
    internal fun setLongInteger(value: Long, field: Int) {
        when (field) {
            DATE, REPLY_CHARGING_SIZE, MESSAGE_SIZE, MESSAGE_COUNT, START, LIMIT, DELIVERY_TIME, EXPIRY, REPLY_CHARGING_DEADLINE, PREVIOUSLY_SENT_DATE -> Unit
            // This header value should not be LongInteger.
            else -> throw RuntimeException("Invalid header field!")
        }
        headerMap[field] = value
    }

    /** Whether [field] has a value. */
    fun hasHeader(field: Int): Boolean = headerMap[field] != null

    companion object {
        // All pdu header fields.
        const val BCC = 0x81
        const val CC = 0x82
        const val CONTENT_LOCATION = 0x83
        const val CONTENT_TYPE = 0x84
        const val DATE = 0x85
        const val DELIVERY_REPORT = 0x86
        const val DELIVERY_TIME = 0x87
        const val EXPIRY = 0x88
        const val FROM = 0x89
        const val MESSAGE_CLASS = 0x8A
        const val MESSAGE_ID = 0x8B
        const val MESSAGE_TYPE = 0x8C
        const val MMS_VERSION = 0x8D
        const val MESSAGE_SIZE = 0x8E
        const val PRIORITY = 0x8F

        const val READ_REPLY = 0x90
        const val READ_REPORT = 0x90
        const val REPORT_ALLOWED = 0x91
        const val RESPONSE_STATUS = 0x92
        const val RESPONSE_TEXT = 0x93
        const val SENDER_VISIBILITY = 0x94
        const val STATUS = 0x95
        const val SUBJECT = 0x96
        const val TO = 0x97
        const val TRANSACTION_ID = 0x98
        const val RETRIEVE_STATUS = 0x99
        const val RETRIEVE_TEXT = 0x9A
        const val READ_STATUS = 0x9B
        const val REPLY_CHARGING = 0x9C
        const val REPLY_CHARGING_DEADLINE = 0x9D
        const val REPLY_CHARGING_ID = 0x9E
        const val REPLY_CHARGING_SIZE = 0x9F

        const val PREVIOUSLY_SENT_BY = 0xA0
        const val PREVIOUSLY_SENT_DATE = 0xA1
        const val STORE = 0xA2
        const val MM_STATE = 0xA3
        const val MM_FLAGS = 0xA4
        const val STORE_STATUS = 0xA5
        const val STORE_STATUS_TEXT = 0xA6
        const val STORED = 0xA7
        const val ATTRIBUTES = 0xA8
        const val TOTALS = 0xA9
        const val MBOX_TOTALS = 0xAA
        const val QUOTAS = 0xAB
        const val MBOX_QUOTAS = 0xAC
        const val MESSAGE_COUNT = 0xAD
        const val CONTENT = 0xAE
        const val START = 0xAF

        const val ADDITIONAL_HEADERS = 0xB0
        const val DISTRIBUTION_INDICATOR = 0xB1
        const val ELEMENT_DESCRIPTOR = 0xB2
        const val LIMIT = 0xB3
        const val RECOMMENDED_RETRIEVAL_MODE = 0xB4
        const val RECOMMENDED_RETRIEVAL_MODE_TEXT = 0xB5
        const val STATUS_TEXT = 0xB6
        const val APPLIC_ID = 0xB7
        const val REPLY_APPLIC_ID = 0xB8
        const val AUX_APPLIC_ID = 0xB9
        const val CONTENT_CLASS = 0xBA
        const val DRM_CONTENT = 0xBB
        const val ADAPTATION_ALLOWED = 0xBC
        const val REPLACE_ID = 0xBD
        const val CANCEL_ID = 0xBE
        const val CANCEL_STATUS = 0xBF

        // X-Mms-Message-Type field types.
        const val MESSAGE_TYPE_SEND_REQ = 0x80
        const val MESSAGE_TYPE_SEND_CONF = 0x81
        const val MESSAGE_TYPE_NOTIFICATION_IND = 0x82
        const val MESSAGE_TYPE_NOTIFYRESP_IND = 0x83
        const val MESSAGE_TYPE_RETRIEVE_CONF = 0x84
        const val MESSAGE_TYPE_ACKNOWLEDGE_IND = 0x85
        const val MESSAGE_TYPE_DELIVERY_IND = 0x86
        const val MESSAGE_TYPE_READ_REC_IND = 0x87
        const val MESSAGE_TYPE_READ_ORIG_IND = 0x88
        const val MESSAGE_TYPE_FORWARD_REQ = 0x89
        const val MESSAGE_TYPE_FORWARD_CONF = 0x8A
        const val MESSAGE_TYPE_MBOX_STORE_REQ = 0x8B
        const val MESSAGE_TYPE_MBOX_STORE_CONF = 0x8C
        const val MESSAGE_TYPE_MBOX_VIEW_REQ = 0x8D
        const val MESSAGE_TYPE_MBOX_VIEW_CONF = 0x8E
        const val MESSAGE_TYPE_MBOX_UPLOAD_REQ = 0x8F
        const val MESSAGE_TYPE_MBOX_UPLOAD_CONF = 0x90
        const val MESSAGE_TYPE_MBOX_DELETE_REQ = 0x91
        const val MESSAGE_TYPE_MBOX_DELETE_CONF = 0x92
        const val MESSAGE_TYPE_MBOX_DESCR = 0x93
        const val MESSAGE_TYPE_DELETE_REQ = 0x94
        const val MESSAGE_TYPE_DELETE_CONF = 0x95
        const val MESSAGE_TYPE_CANCEL_REQ = 0x96
        const val MESSAGE_TYPE_CANCEL_CONF = 0x97

        // X-Mms-Delivery-Report | X-Mms-Read-Report | X-Mms-Report-Allowed | X-Mms-Sender-Visibility | X-Mms-Store | X-Mms-Stored | X-Mms-Totals | X-Mms-Quotas | X-Mms-Distribution-Indicator | X-Mms-DRM-Content | X-Mms-Adaptation-Allowed field types.
        const val VALUE_YES = 0x80
        const val VALUE_NO = 0x81

        // Delivery-Time | Expiry and Reply-Charging-Deadline field type components.
        const val VALUE_ABSOLUTE_TOKEN = 0x80
        const val VALUE_RELATIVE_TOKEN = 0x81

        // X-Mms-MMS-Version field types.
        const val MMS_VERSION_1_3 = (1 shl 4) or 3
        const val MMS_VERSION_1_2 = (1 shl 4) or 2
        const val MMS_VERSION_1_1 = (1 shl 4) or 1
        const val MMS_VERSION_1_0 = (1 shl 4) or 0

        // Current version is 1.2.
        const val CURRENT_MMS_VERSION = MMS_VERSION_1_2

        // From field type components.
        const val FROM_ADDRESS_PRESENT_TOKEN = 0x80
        const val FROM_INSERT_ADDRESS_TOKEN = 0x81

        const val FROM_ADDRESS_PRESENT_TOKEN_STR = "address-present-token"
        const val FROM_INSERT_ADDRESS_TOKEN_STR = "insert-address-token"

        // X-Mms-Status Field.
        const val STATUS_EXPIRED = 0x80
        const val STATUS_RETRIEVED = 0x81
        const val STATUS_REJECTED = 0x82
        const val STATUS_DEFERRED = 0x83
        const val STATUS_UNRECOGNIZED = 0x84
        const val STATUS_INDETERMINATE = 0x85
        const val STATUS_FORWARDED = 0x86
        const val STATUS_UNREACHABLE = 0x87

        // MM-Flags field type components.
        const val MM_FLAGS_ADD_TOKEN = 0x80
        const val MM_FLAGS_REMOVE_TOKEN = 0x81
        const val MM_FLAGS_FILTER_TOKEN = 0x82

        // X-Mms-Message-Class field types.
        const val MESSAGE_CLASS_PERSONAL = 0x80
        const val MESSAGE_CLASS_ADVERTISEMENT = 0x81
        const val MESSAGE_CLASS_INFORMATIONAL = 0x82
        const val MESSAGE_CLASS_AUTO = 0x83

        const val MESSAGE_CLASS_PERSONAL_STR = "personal"
        const val MESSAGE_CLASS_ADVERTISEMENT_STR = "advertisement"
        const val MESSAGE_CLASS_INFORMATIONAL_STR = "informational"
        const val MESSAGE_CLASS_AUTO_STR = "auto"

        // X-Mms-Priority field types.
        const val PRIORITY_LOW = 0x80
        const val PRIORITY_NORMAL = 0x81
        const val PRIORITY_HIGH = 0x82

        // X-Mms-Response-Status field types.
        const val RESPONSE_STATUS_OK = 0x80
        const val RESPONSE_STATUS_ERROR_UNSPECIFIED = 0x81
        const val RESPONSE_STATUS_ERROR_SERVICE_DENIED = 0x82

        const val RESPONSE_STATUS_ERROR_MESSAGE_FORMAT_CORRUPT = 0x83
        const val RESPONSE_STATUS_ERROR_SENDING_ADDRESS_UNRESOLVED = 0x84

        const val RESPONSE_STATUS_ERROR_MESSAGE_NOT_FOUND = 0x85
        const val RESPONSE_STATUS_ERROR_NETWORK_PROBLEM = 0x86
        const val RESPONSE_STATUS_ERROR_CONTENT_NOT_ACCEPTED = 0x87
        const val RESPONSE_STATUS_ERROR_UNSUPPORTED_MESSAGE = 0x88
        const val RESPONSE_STATUS_ERROR_TRANSIENT_FAILURE = 0xC0

        const val RESPONSE_STATUS_ERROR_TRANSIENT_SENDNG_ADDRESS_UNRESOLVED = 0xC1
        const val RESPONSE_STATUS_ERROR_TRANSIENT_MESSAGE_NOT_FOUND = 0xC2
        const val RESPONSE_STATUS_ERROR_TRANSIENT_NETWORK_PROBLEM = 0xC3
        const val RESPONSE_STATUS_ERROR_TRANSIENT_PARTIAL_SUCCESS = 0xC4

        const val RESPONSE_STATUS_ERROR_PERMANENT_FAILURE = 0xE0
        const val RESPONSE_STATUS_ERROR_PERMANENT_SERVICE_DENIED = 0xE1
        const val RESPONSE_STATUS_ERROR_PERMANENT_MESSAGE_FORMAT_CORRUPT = 0xE2
        const val RESPONSE_STATUS_ERROR_PERMANENT_SENDING_ADDRESS_UNRESOLVED = 0xE3
        const val RESPONSE_STATUS_ERROR_PERMANENT_MESSAGE_NOT_FOUND = 0xE4
        const val RESPONSE_STATUS_ERROR_PERMANENT_CONTENT_NOT_ACCEPTED = 0xE5
        const val RESPONSE_STATUS_ERROR_PERMANENT_REPLY_CHARGING_LIMITATIONS_NOT_MET = 0xE6
        const val RESPONSE_STATUS_ERROR_PERMANENT_REPLY_CHARGING_REQUEST_NOT_ACCEPTED = 0xE7
        const val RESPONSE_STATUS_ERROR_PERMANENT_REPLY_CHARGING_FORWARDING_DENIED = 0xE8
        const val RESPONSE_STATUS_ERROR_PERMANENT_REPLY_CHARGING_NOT_SUPPORTED = 0xE9
        const val RESPONSE_STATUS_ERROR_PERMANENT_ADDRESS_HIDING_NOT_SUPPORTED = 0xEA
        const val RESPONSE_STATUS_ERROR_PERMANENT_LACK_OF_PREPAID = 0xEB
        const val RESPONSE_STATUS_ERROR_PERMANENT_END = 0xFF

        // X-Mms-Retrieve-Status field types.
        const val RETRIEVE_STATUS_OK = 0x80
        const val RETRIEVE_STATUS_ERROR_TRANSIENT_FAILURE = 0xC0
        const val RETRIEVE_STATUS_ERROR_TRANSIENT_MESSAGE_NOT_FOUND = 0xC1
        const val RETRIEVE_STATUS_ERROR_TRANSIENT_NETWORK_PROBLEM = 0xC2
        const val RETRIEVE_STATUS_ERROR_PERMANENT_FAILURE = 0xE0
        const val RETRIEVE_STATUS_ERROR_PERMANENT_SERVICE_DENIED = 0xE1
        const val RETRIEVE_STATUS_ERROR_PERMANENT_MESSAGE_NOT_FOUND = 0xE2
        const val RETRIEVE_STATUS_ERROR_PERMANENT_CONTENT_UNSUPPORTED = 0xE3
        const val RETRIEVE_STATUS_ERROR_END = 0xFF

        // X-Mms-Sender-Visibility field types.
        const val SENDER_VISIBILITY_HIDE = 0x80
        const val SENDER_VISIBILITY_SHOW = 0x81

        // X-Mms-Read-Status field types.
        const val READ_STATUS_READ = 0x80
        const val READ_STATUS__DELETED_WITHOUT_BEING_READ = 0x81

        // X-Mms-Cancel-Status field types.
        const val CANCEL_STATUS_REQUEST_SUCCESSFULLY_RECEIVED = 0x80
        const val CANCEL_STATUS_REQUEST_CORRUPTED = 0x81

        // X-Mms-Reply-Charging field types.
        const val REPLY_CHARGING_REQUESTED = 0x80
        const val REPLY_CHARGING_REQUESTED_TEXT_ONLY = 0x81
        const val REPLY_CHARGING_ACCEPTED = 0x82
        const val REPLY_CHARGING_ACCEPTED_TEXT_ONLY = 0x83

        // X-Mms-MM-State field types.
        const val MM_STATE_DRAFT = 0x80
        const val MM_STATE_SENT = 0x81
        const val MM_STATE_NEW = 0x82
        const val MM_STATE_RETRIEVED = 0x83
        const val MM_STATE_FORWARDED = 0x84

        // X-Mms-Recommended-Retrieval-Mode field types.
        const val RECOMMENDED_RETRIEVAL_MODE_MANUAL = 0x80

        // X-Mms-Content-Class field types.
        const val CONTENT_CLASS_TEXT = 0x80
        const val CONTENT_CLASS_IMAGE_BASIC = 0x81
        const val CONTENT_CLASS_IMAGE_RICH = 0x82
        const val CONTENT_CLASS_VIDEO_BASIC = 0x83
        const val CONTENT_CLASS_VIDEO_RICH = 0x84
        const val CONTENT_CLASS_MEGAPIXEL = 0x85
        const val CONTENT_CLASS_CONTENT_BASIC = 0x86
        const val CONTENT_CLASS_CONTENT_RICH = 0x87

        // X-Mms-Store-Status field types.
        const val STORE_STATUS_SUCCESS = 0x80
        const val STORE_STATUS_ERROR_TRANSIENT_FAILURE = 0xC0
        const val STORE_STATUS_ERROR_TRANSIENT_NETWORK_PROBLEM = 0xC1
        const val STORE_STATUS_ERROR_PERMANENT_FAILURE = 0xE0
        const val STORE_STATUS_ERROR_PERMANENT_SERVICE_DENIED = 0xE1
        const val STORE_STATUS_ERROR_PERMANENT_MESSAGE_FORMAT_CORRUPT = 0xE2
        const val STORE_STATUS_ERROR_PERMANENT_MESSAGE_NOT_FOUND = 0xE3
        const val STORE_STATUS_ERROR_PERMANENT_MMBOX_FULL = 0xE4
        const val STORE_STATUS_ERROR_END = 0xFF
    }
}
