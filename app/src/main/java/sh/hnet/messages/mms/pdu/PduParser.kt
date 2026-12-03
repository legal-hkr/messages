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

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * Decodes a binary MMS PDU (OMA-TS-MMS-ENC 1.3 over WAP-230-WSP encodings) into a [GenericPdu] subclass: [SendReq], [SendConf], [NotificationInd], [NotifyRespInd], [RetrieveConf], [DeliveryInd], [AcknowledgeInd], [ReadOrigInd] or [ReadRecInd].
 *
 * A port of AOSP's parser with its leniency (value lengths of From and Expiry not trusted, corrupt content types read as `*` `/` `*`, a part's missing name filled in) and its failures: [parse] returns null for what AOSP rejects.
 *
 * Kept from AOSP: [parse] can also throw a [RuntimeException] on some malformed input (a value length above 31, a charset parameter given as an empty string, a short-integer content type outside the table, an empty Content-Disposition or filename), so the app calls [parseOrNull]; an unknown header is skipped by its field octet only, its value then read as the next headers (a value octet that is a header field code is read as that header); an M-Retrieve.conf must be multipart/mixed, related or alternative.
 *
 * Changed from AOSP, so real carriers' messages are neither lost nor garbled:
 * - the multipart "type" and "start" parameters are kept per parser instead of in static fields shared by all parsers (parsers on different threads mixed them up), and "start" matches a Content-ID with or without angle brackets on either side;
 * - a part header named in text (such as Content-Transfer-Encoding) keeps its first octet, so base64 and quoted-printable parts are decoded (AOSP consumed it and never recognized the header); one without a value is ignored instead of failing the message;
 * - the charset of an Encoded-string-value is read as an Integer-value, so MIBenum numbers above 127 come out right (AOSP read a Short-integer only); a lone octet 1-8 that names no known charset as a Long-integer is still read as AOSP read it; the text of a UCS-2 or UTF-16 value (whose characters contain 0x00 and octets above 0x7F) is read by its Value-length, unfiltered, and parsing resumes at the value's end (other charsets still trust the End-of-string, as AOSP did);
 * - a part's declared data length, lengths to skip and the Content-Type parameters' length are capped to the bytes left, so a malformed length can't make a huge allocation or a long loop; an unknown Content-Type parameter is skipped by its value and the following ones are read (AOSP dropped the rest);
 * - a multipart/alternative inside a multipart/alternative is kept as an opaque part instead of being parsed again, so nesting can't overflow the stack;
 * - a charset parameter given by a name that is not a well-known one is kept as [PduPart.charsetName], so the text can still be decoded.
 *
 * @param pduDataStream the PDU to parse
 * @param parseContentDisposition whether to read the Content-Disposition part header (some carriers' MMSCs send it wrongly; then it is skipped with the rest of the part's headers)
 */
class PduParser(pduDataStream: ByteArray, private val parseContentDisposition: Boolean) {
    /** The pdu data. */
    private val pduDataStream = ByteArrayInputStream(pduDataStream)

    /** Store the "type" parameter in "Content-Type" header field. */
    private var typeParam: ByteArray? = null

    /** Store the "start" parameter in "Content-Type" header field. */
    private var startParam: ByteArray? = null

    /**
     * Parses the PDU as [parse] does, but returns null instead of throwing on malformed input that AOSP's parser throws on (and, as a last resort, on running out of stack or memory). The app's entry point.
     */
    fun parseOrNull(): GenericPdu? = try {
        parse()
    } catch (e: RuntimeException) {
        null
    } catch (e: StackOverflowError) {
        // A last resort: the parser no longer recurses deeper than one nested multipart.
        null
    } catch (e: OutOfMemoryError) {
        // A last resort: declared lengths are capped to the PDU's size.
        null
    }

    /**
     * Parses the PDU.
     *
     * @return the PDU if parsing succeeded, null if a parsing error happened or mandatory fields are not set.
     */
    fun parse(): GenericPdu? {
        // parse headers
        val headers = parseHeaders(pduDataStream) ?: return null

        // get the message type
        val messageType = headers.getOctet(PduHeaders.MESSAGE_TYPE)

        // check mandatory header fields
        if (!checkMandatoryHeader(headers)) return null

        // Get retrieve status. If the header is not there, assuming it is OK status. Some carriers may choose to not send this header.
        val retrieveStatus = if (headers.hasHeader(PduHeaders.RETRIEVE_STATUS)) headers.getOctet(PduHeaders.RETRIEVE_STATUS) else PduHeaders.RETRIEVE_STATUS_OK

        var body: PduBody? = null
        if (PduHeaders.MESSAGE_TYPE_SEND_REQ == messageType || (PduHeaders.MESSAGE_TYPE_RETRIEVE_CONF == messageType && retrieveStatus == PduHeaders.RETRIEVE_STATUS_OK)) {
            // need to parse the parts
            body = parseParts(pduDataStream, 0) ?: return null
        }

        return when (messageType) {
            PduHeaders.MESSAGE_TYPE_SEND_REQ -> SendReq(headers, body)
            PduHeaders.MESSAGE_TYPE_SEND_CONF -> SendConf(headers)
            PduHeaders.MESSAGE_TYPE_NOTIFICATION_IND -> NotificationInd(headers)
            PduHeaders.MESSAGE_TYPE_NOTIFYRESP_IND -> NotifyRespInd(headers)
            PduHeaders.MESSAGE_TYPE_RETRIEVE_CONF -> {
                val retrieveConf = RetrieveConf(headers, body)
                // For failure only no need to check content type
                if (retrieveStatus != PduHeaders.RETRIEVE_STATUS_OK) return retrieveConf
                val contentType = retrieveConf.contentType ?: return null
                // The MMS content type must be "application/vnd.wap.multipart.mixed" or "application/vnd.wap.multipart.related" or "application/vnd.wap.multipart.alternative". AOSP then has a branch keeping only the first part of a multipart/alternative message, but its condition is already taken by this one, so it never runs and isn't ported.
                when (String(contentType, Charsets.UTF_8)) {
                    ContentType.MMS_MULTIPART_MIXED, ContentType.MMS_MULTIPART_RELATED, ContentType.MMS_MULTIPART_ALTERNATIVE -> retrieveConf
                    else -> null
                }
            }
            PduHeaders.MESSAGE_TYPE_DELIVERY_IND -> DeliveryInd(headers)
            PduHeaders.MESSAGE_TYPE_ACKNOWLEDGE_IND -> AcknowledgeInd(headers)
            PduHeaders.MESSAGE_TYPE_READ_ORIG_IND -> ReadOrigInd(headers)
            PduHeaders.MESSAGE_TYPE_READ_REC_IND -> ReadRecInd(headers)
            // Parser doesn't support this message type in this version.
            else -> null
        }
    }

    /**
     * Parses the PDU headers, up to and including Content-Type (the last header; the body follows it).
     *
     * @return the headers, null when parsing failed
     */
    internal fun parseHeaders(pduDataStream: ByteArrayInputStream): PduHeaders? {
        var keepParsing = true
        val headers = PduHeaders()

        while (keepParsing && pduDataStream.available() > 0) {
            pduDataStream.mark(1)
            val headerField = extractByteValue(pduDataStream)
            // parse custom text header
            if (headerField in TEXT_MIN..TEXT_MAX) {
                pduDataStream.reset()
                // We should ignore it at the moment: only its name is read, its value is then taken as the next header.
                parseWapString(pduDataStream, TYPE_TEXT_STRING)
                continue
            }
            when (headerField) {
                PduHeaders.MESSAGE_TYPE -> {
                    val messageType = extractByteValue(pduDataStream)
                    when (messageType) {
                        // We don't support these kind of messages now.
                        PduHeaders.MESSAGE_TYPE_FORWARD_REQ, PduHeaders.MESSAGE_TYPE_FORWARD_CONF, PduHeaders.MESSAGE_TYPE_MBOX_STORE_REQ, PduHeaders.MESSAGE_TYPE_MBOX_STORE_CONF,
                        PduHeaders.MESSAGE_TYPE_MBOX_VIEW_REQ, PduHeaders.MESSAGE_TYPE_MBOX_VIEW_CONF, PduHeaders.MESSAGE_TYPE_MBOX_UPLOAD_REQ, PduHeaders.MESSAGE_TYPE_MBOX_UPLOAD_CONF,
                        PduHeaders.MESSAGE_TYPE_MBOX_DELETE_REQ, PduHeaders.MESSAGE_TYPE_MBOX_DELETE_CONF, PduHeaders.MESSAGE_TYPE_MBOX_DESCR, PduHeaders.MESSAGE_TYPE_DELETE_REQ,
                        PduHeaders.MESSAGE_TYPE_DELETE_CONF, PduHeaders.MESSAGE_TYPE_CANCEL_REQ, PduHeaders.MESSAGE_TYPE_CANCEL_CONF -> return null
                    }
                    try {
                        headers.setOctet(messageType, headerField)
                    } catch (e: InvalidHeaderValueException) {
                        // Set invalid Octet value into the header field.
                        return null
                    }
                }

                // Octet value. RESPONSE_STATUS has a different value when used in the M-Mbox-Delete.conf and M-Delete.conf PDU; for now we ignore this fact, since we do not support these PDUs.
                PduHeaders.REPORT_ALLOWED, PduHeaders.ADAPTATION_ALLOWED, PduHeaders.DELIVERY_REPORT, PduHeaders.DRM_CONTENT, PduHeaders.DISTRIBUTION_INDICATOR, PduHeaders.QUOTAS,
                PduHeaders.READ_REPORT, PduHeaders.STORE, PduHeaders.STORED, PduHeaders.TOTALS, PduHeaders.SENDER_VISIBILITY, PduHeaders.READ_STATUS, PduHeaders.CANCEL_STATUS,
                PduHeaders.PRIORITY, PduHeaders.STATUS, PduHeaders.REPLY_CHARGING, PduHeaders.MM_STATE, PduHeaders.RECOMMENDED_RETRIEVAL_MODE, PduHeaders.CONTENT_CLASS,
                PduHeaders.RETRIEVE_STATUS, PduHeaders.STORE_STATUS, PduHeaders.RESPONSE_STATUS -> {
                    val value = extractByteValue(pduDataStream)
                    try {
                        headers.setOctet(value, headerField)
                    } catch (e: InvalidHeaderValueException) {
                        // Set invalid Octet value into the header field.
                        return null
                    }
                }

                // Long-Integer
                PduHeaders.DATE, PduHeaders.REPLY_CHARGING_SIZE, PduHeaders.MESSAGE_SIZE -> {
                    try {
                        headers.setLongInteger(parseLongInteger(pduDataStream), headerField)
                    } catch (e: RuntimeException) {
                        // Not a Long-Integer.
                        return null
                    }
                }

                // Integer-Value
                PduHeaders.MESSAGE_COUNT, PduHeaders.START, PduHeaders.LIMIT -> {
                    try {
                        headers.setLongInteger(parseIntegerValue(pduDataStream), headerField)
                    } catch (e: RuntimeException) {
                        // Not an Integer-Value.
                        return null
                    }
                }

                // Text-String. MESSAGE_ID, REPLACE_ID and CANCEL_ID are email addresses as defined in RFC2822, not including the characters "<" and ">". CONTENT_LOCATION has a different value when used in the M-Mbox-Delete.conf and M-Delete.conf PDU; for now we ignore this fact, since we do not support these PDUs.
                PduHeaders.TRANSACTION_ID, PduHeaders.REPLY_CHARGING_ID, PduHeaders.AUX_APPLIC_ID, PduHeaders.APPLIC_ID, PduHeaders.REPLY_APPLIC_ID, PduHeaders.MESSAGE_ID,
                PduHeaders.REPLACE_ID, PduHeaders.CANCEL_ID, PduHeaders.CONTENT_LOCATION -> {
                    parseWapString(pduDataStream, TYPE_TEXT_STRING)?.let { headers.setTextString(it, headerField) }
                }

                // Encoded-string-value. RESPONSE_TEXT in M-Mbox-Delete.conf and M-Delete.conf is not supported now.
                PduHeaders.SUBJECT, PduHeaders.RECOMMENDED_RETRIEVAL_MODE_TEXT, PduHeaders.RETRIEVE_TEXT, PduHeaders.STATUS_TEXT, PduHeaders.STORE_STATUS_TEXT, PduHeaders.RESPONSE_TEXT -> {
                    parseEncodedStringValue(pduDataStream)?.let { headers.setEncodedStringValue(it, headerField) }
                }

                // Addressing model
                PduHeaders.BCC, PduHeaders.CC, PduHeaders.TO -> {
                    val value = parseEncodedStringValue(pduDataStream)
                    if (value != null) {
                        stripAddressType(value)
                        headers.appendEncodedStringValue(value, headerField)
                    }
                }

                // Value-length (Absolute-token Date-value | Relative-token Delta-seconds-value)
                PduHeaders.DELIVERY_TIME, PduHeaders.EXPIRY, PduHeaders.REPLY_CHARGING_DEADLINE -> {
                    // parse Value-length (not used: the Long-integer carries its own length)
                    parseValueLength(pduDataStream)

                    // Absolute-token or Relative-token
                    val token = extractByteValue(pduDataStream)

                    // Date-value or Delta-seconds-value
                    var timeValue = try {
                        parseLongInteger(pduDataStream)
                    } catch (e: RuntimeException) {
                        // Not a Long-Integer.
                        return null
                    }
                    if (PduHeaders.VALUE_RELATIVE_TOKEN == token) {
                        // need to convert the Delta-seconds-value into Date-value
                        timeValue += System.currentTimeMillis() / 1000
                    }
                    headers.setLongInteger(timeValue, headerField)
                }

                PduHeaders.FROM -> {
                    // From-value = Value-length (Address-present-token Encoded-string-value | Insert-address-token)
                    // parse value-length (not used: carriers get it wrong, the string ends with its own End-of-string)
                    parseValueLength(pduDataStream)

                    // Address-present-token or Insert-address-token
                    val fromToken = extractByteValue(pduDataStream)

                    val from = if (PduHeaders.FROM_ADDRESS_PRESENT_TOKEN == fromToken) {
                        // Encoded-string-value
                        parseEncodedStringValue(pduDataStream)?.also { stripAddressType(it) }
                    } else {
                        EncodedStringValue(PduHeaders.FROM_INSERT_ADDRESS_TOKEN_STR.toByteArray(Charsets.UTF_8))
                    }
                    // An address-present-token with an empty address leaves From unset (AOSP catches the null pointer and goes on).
                    if (from != null) headers.setEncodedStringValue(from, PduHeaders.FROM)
                }

                PduHeaders.MESSAGE_CLASS -> {
                    // Message-class-value = Class-identifier | Token-text
                    pduDataStream.mark(1)
                    val messageClass = extractByteValue(pduDataStream)

                    if (messageClass >= PduHeaders.MESSAGE_CLASS_PERSONAL) {
                        // Class-identifier; an unknown one is skipped.
                        val name = when (messageClass) {
                            PduHeaders.MESSAGE_CLASS_PERSONAL -> PduHeaders.MESSAGE_CLASS_PERSONAL_STR
                            PduHeaders.MESSAGE_CLASS_ADVERTISEMENT -> PduHeaders.MESSAGE_CLASS_ADVERTISEMENT_STR
                            PduHeaders.MESSAGE_CLASS_INFORMATIONAL -> PduHeaders.MESSAGE_CLASS_INFORMATIONAL_STR
                            PduHeaders.MESSAGE_CLASS_AUTO -> PduHeaders.MESSAGE_CLASS_AUTO_STR
                            else -> null
                        }
                        if (name != null) headers.setTextString(name.toByteArray(Charsets.UTF_8), PduHeaders.MESSAGE_CLASS)
                    } else {
                        // Token-text
                        pduDataStream.reset()
                        parseWapString(pduDataStream, TYPE_TEXT_STRING)?.let { headers.setTextString(it, PduHeaders.MESSAGE_CLASS) }
                    }
                }

                PduHeaders.MMS_VERSION -> {
                    // An unknown version becomes the current one (PduHeaders.setOctet).
                    headers.setOctet(parseShortInteger(pduDataStream), PduHeaders.MMS_VERSION)
                }

                PduHeaders.PREVIOUSLY_SENT_BY -> {
                    // Previously-sent-by-value = Value-length Forwarded-count-value Encoded-string-value
                    // parse value-length
                    parseValueLength(pduDataStream)

                    // parse Forwarded-count-value
                    try {
                        parseIntegerValue(pduDataStream)
                    } catch (e: RuntimeException) {
                        // Not an Integer-Value.
                        return null
                    }

                    // parse Encoded-string-value
                    parseEncodedStringValue(pduDataStream)?.let { headers.setEncodedStringValue(it, PduHeaders.PREVIOUSLY_SENT_BY) }
                }

                PduHeaders.PREVIOUSLY_SENT_DATE -> {
                    // Previously-sent-date-value = Value-length Forwarded-count-value Date-value
                    // parse value-length
                    parseValueLength(pduDataStream)

                    // parse Forwarded-count-value
                    try {
                        parseIntegerValue(pduDataStream)
                    } catch (e: RuntimeException) {
                        // Not an Integer-Value.
                        return null
                    }

                    // Date-value
                    try {
                        headers.setLongInteger(parseLongInteger(pduDataStream), PduHeaders.PREVIOUSLY_SENT_DATE)
                    } catch (e: RuntimeException) {
                        // Not a Long-Integer.
                        return null
                    }
                }

                PduHeaders.MM_FLAGS -> {
                    // MM-flags-value = Value-length ( Add-token | Remove-token | Filter-token ) Encoded-string-value
                    // parse Value-length
                    parseValueLength(pduDataStream)

                    // Add-token | Remove-token | Filter-token
                    extractByteValue(pduDataStream)

                    // Encoded-string-value
                    parseEncodedStringValue(pduDataStream)

                    // not store this header field in "headers", because now PduHeaders doesn't support it
                }

                // Value-length (Message-total-token | Size-total-token) Integer-Value
                PduHeaders.MBOX_TOTALS, PduHeaders.MBOX_QUOTAS -> {
                    // Value-length
                    parseValueLength(pduDataStream)

                    // Message-total-token | Size-total-token
                    extractByteValue(pduDataStream)

                    // Integer-Value
                    try {
                        parseIntegerValue(pduDataStream)
                    } catch (e: RuntimeException) {
                        // Not an Integer-Value.
                        return null
                    }

                    // not store these headers field in "headers", because now PduHeaders doesn't support them
                }

                PduHeaders.ELEMENT_DESCRIPTOR -> {
                    parseContentType(pduDataStream, null)

                    // not store this header field in "headers", because now PduHeaders doesn't support it
                }

                PduHeaders.CONTENT_TYPE -> {
                    val params = ContentTypeParams()
                    parseContentType(pduDataStream, params)?.let { headers.setTextString(it, PduHeaders.CONTENT_TYPE) }

                    // get start parameter
                    startParam = params.start

                    // get type parameter
                    typeParam = params.type

                    keepParsing = false
                }

                // CONTENT, ADDITIONAL_HEADERS, ATTRIBUTES and the rest: unknown header. Only its field byte is skipped; its value is then read as the next headers.
                else -> Unit
            }
        }

        return headers
    }

    /**
     * Parses the PDU's parts (a WSP multipart: the number of parts, then each part's header length, data length, content type, headers and data).
     *
     * @param depth 0 for the message's body, 1 inside a multipart/alternative part
     * @return the parts, null when parsing failed
     */
    internal fun parseParts(pduDataStream: ByteArrayInputStream, depth: Int): PduBody? {
        val count = parseUnsignedInt(pduDataStream) // get the number of parts
        // Not AOSP's: a message from the network with thousands of parts would make as many provider writes under the download's lock (review); no real MMS has this many
        if (count < 0 || count > MAX_PARTS) return null
        val body = PduBody()

        repeat(count) {
            val headerLength = parseUnsignedInt(pduDataStream)
            val declaredDataLength = parseUnsignedInt(pduDataStream)
            var part = PduPart()
            val startPos = pduDataStream.available()
            if (startPos <= 0) {
                // Invalid part.
                return null
            }

            // parse part's content-type
            val params = ContentTypeParams()
            part.contentType = parseContentType(pduDataStream, params) ?: PduContentTypes.contentTypes[0].toByteArray(Charsets.UTF_8) // "*/*"

            // get name parameter
            params.name?.let { part.name = it }

            // get charset parameter
            params.charset?.let { part.charset = it }
            params.charsetName?.let { part.charsetName = it }

            // parse part's headers
            val endPos = pduDataStream.available()
            val partHeaderLen = headerLength - (startPos - endPos)
            if (partHeaderLen > 0) {
                // Parse part header failed.
                if (!parsePartHeaders(pduDataStream, part, partHeaderLen)) return null
            } else if (partHeaderLen < 0) {
                // Invalid length of content-type.
                return null
            }

            // TODO from AOSP: check content-id, name, filename and content location; if not set anyone of them, generate a default content-location
            if (part.contentLocation == null && part.name == null && part.filename == null && part.contentId == null) {
                part.contentLocation = java.lang.Long.toOctalString(System.currentTimeMillis()).toByteArray(Charsets.UTF_8)
            }

            // get part's data, no more than the bytes left (AOSP allocated the declared length, however large, and zero-padded data cut short)
            val dataLength = minOf(declaredDataLength, pduDataStream.available())
            if (dataLength > 0) {
                val rawData = ByteArray(dataLength)
                val partContentType = String(part.contentType!!, Charsets.UTF_8)
                pduDataStream.read(rawData, 0, dataLength)
                if (depth == 0 && partContentType.equals(ContentType.MMS_MULTIPART_ALTERNATIVE, ignoreCase = true)) {
                    // parse "multipart/vnd.wap.multipart.alternative", one level deep only: one inside it stays an opaque part (AOSP recursed without a limit).
                    val childBody = parseParts(ByteArrayInputStream(rawData), depth + 1)
                    // take the first part of children.
                    part = childBody!!.getPart(0)
                } else {
                    // Check Content-Transfer-Encoding; "binary" is the default encoding.
                    val encoding = part.contentTransferEncoding?.let { String(it, Charsets.UTF_8) }
                    val partData = when {
                        // Decode "base64" into "binary".
                        encoding != null && encoding.equals(PduPart.P_BASE64, ignoreCase = true) -> Base64.decodeBase64(rawData)
                        // Decode "quoted-printable" into "binary".
                        encoding != null && encoding.equals(PduPart.P_QUOTED_PRINTABLE, ignoreCase = true) -> QuotedPrintable.decodeQuotedPrintable(rawData)
                        else -> rawData
                    }
                    // Decode part data error.
                    part.data = partData ?: return null
                }
            }

            // add this part to body
            if (THE_FIRST_PART == checkPartPosition(part)) {
                // this is the first part
                body.addPart(0, part)
            } else {
                // add the part to the end
                body.addPart(part)
            }
        }

        return body
    }

    /**
     * Parses a part's headers.
     *
     * From oma-ts-mms-conf-v1_3.pdf, chapter 10.2: A name for multipart object SHALL be encoded using name-parameter for Content-Type header in WSP multipart headers. In decoding, name-parameter of Content-Type SHALL be used if available. If name-parameter of Content-Type is not available, filename parameter of Content-Disposition header SHALL be used if available. If neither name-parameter of Content-Type header nor filename parameter of Content-Disposition header is available, Content-Location header SHALL be used if available.
     *
     * Within SMIL part the reference to the media object parts SHALL use either Content-ID or Content-Location mechanism [RFC2557] and the corresponding WSP part headers in media object parts contain the corresponding definitions.
     *
     * @param part to store the header information of the part
     * @param length length of the headers
     * @return true if parsed successfully, false otherwise
     */
    internal fun parsePartHeaders(pduDataStream: ByteArrayInputStream, part: PduPart, length: Int): Boolean {
        val startPos = pduDataStream.available()
        var lastLen = length
        while (0 < lastLen) {
            pduDataStream.mark(1)
            val header = pduDataStream.read()
            lastLen--

            if (header > TEXT_MAX) {
                // Number assigned headers.
                when (header) {
                    PduPart.P_CONTENT_LOCATION -> {
                        // From wap-230-wsp-20010705-a.pdf, chapter 8.4.2.21: Content-location-value = Uri-value
                        parseWapString(pduDataStream, TYPE_TEXT_STRING)?.let { part.contentLocation = it }

                        lastLen = length - (startPos - pduDataStream.available())
                    }
                    PduPart.P_CONTENT_ID -> {
                        // From wap-230-wsp-20010705-a.pdf, chapter 8.4.2.21: Content-ID-value = Quoted-string
                        parseWapString(pduDataStream, TYPE_QUOTED_STRING)?.let { part.contentId = it }

                        lastLen = length - (startPos - pduDataStream.available())
                    }
                    PduPart.P_DEP_CONTENT_DISPOSITION, PduPart.P_CONTENT_DISPOSITION -> {
                        // From wap-230-wsp-20010705-a.pdf, chapter 8.4.2.21: Content-disposition-value = Value-length Disposition *(Parameter); Disposition = Form-data | Attachment | Inline | Token-text; Form-data = <Octet 128>; Attachment = <Octet 129>; Inline = <Octet 130>. Some carrier mmsc servers do not support content_disposition field correctly; without parseContentDisposition its value is left to be read as the next header (which then skips the rest).
                        if (parseContentDisposition) {
                            val len = parseValueLength(pduDataStream)
                            pduDataStream.mark(1)
                            val thisStartPos = pduDataStream.available()
                            var value = pduDataStream.read()

                            when (value) {
                                PduPart.P_DISPOSITION_FROM_DATA -> part.contentDisposition = PduPart.DISPOSITION_FROM_DATA
                                PduPart.P_DISPOSITION_ATTACHMENT -> part.contentDisposition = PduPart.DISPOSITION_ATTACHMENT
                                PduPart.P_DISPOSITION_INLINE -> part.contentDisposition = PduPart.DISPOSITION_INLINE
                                else -> {
                                    pduDataStream.reset()
                                    // Token-text (an empty one throws, as in AOSP)
                                    part.contentDisposition = parseWapString(pduDataStream, TYPE_TEXT_STRING)
                                }
                            }

                            // get filename parameter and skip other parameters
                            var thisEndPos = pduDataStream.available()
                            if (thisStartPos - thisEndPos < len) {
                                value = pduDataStream.read()
                                if (value == PduPart.P_FILENAME) {
                                    // filename is text-string (an empty one throws, as in AOSP)
                                    part.filename = parseWapString(pduDataStream, TYPE_TEXT_STRING)
                                }

                                // skip other parameters
                                thisEndPos = pduDataStream.available()
                                if (thisStartPos - thisEndPos < len) {
                                    val last = minOf(len - (thisStartPos - thisEndPos), pduDataStream.available())
                                    pduDataStream.read(ByteArray(last), 0, last)
                                }
                            }

                            lastLen = length - (startPos - pduDataStream.available())
                        }
                    }
                    else -> {
                        // Not supported part headers: skip the rest of them.
                        if (-1 == skipWapValue(pduDataStream, lastLen)) {
                            // Corrupt part headers.
                            return false
                        }
                        lastLen = 0
                    }
                }
            } else if (header in TEXT_MIN..TEXT_MAX) {
                // Not assigned header: its first octet starts its name (or is a Quote before it), so it is read again with the name (AOSP consumed it here and never recognized "Content-Transfer-Encoding").
                pduDataStream.reset()
                val tempHeader = parseWapString(pduDataStream, TYPE_TEXT_STRING)
                val tempValue = parseWapString(pduDataStream, TYPE_TEXT_STRING)

                // Check the header whether it is "Content-Transfer-Encoding". An empty name or value is ignored (AOSP threw, losing the message).
                if (tempHeader != null && tempValue != null && PduPart.CONTENT_TRANSFER_ENCODING.equals(String(tempHeader, Charsets.UTF_8), ignoreCase = true)) {
                    part.contentTransferEncoding = tempValue
                }

                lastLen = length - (startPos - pduDataStream.available())
            } else {
                // Not supported part headers: skip all headers of this part.
                if (-1 == skipWapValue(pduDataStream, lastLen)) {
                    // Corrupt part headers.
                    return false
                }
                lastLen = 0
            }
        }

        // Corrupt part headers when not 0.
        return 0 == lastLen
    }

    /**
     * The position of a part: THE_FIRST_PART when it is the multipart's root (its Content-ID is the "start" parameter, or with no "start" its content type is the "type" parameter), else THE_LAST_PART.
     */
    private fun checkPartPosition(part: PduPart): Int {
        // check part's content-id
        val start = startParam
        if (start != null) {
            val contentId = part.contentId
            if (contentId != null && withoutAngleBrackets(start).contentEquals(withoutAngleBrackets(contentId))) return THE_FIRST_PART
            // This is not the first part, so append to end (keeping the original order). Check b/19607294 for details of this change.
            return THE_LAST_PART
        }

        // check part's content-type
        val type = typeParam
        val contentType = part.contentType
        return if (type != null && contentType != null && type.contentEquals(contentType)) THE_FIRST_PART else THE_LAST_PART
    }

    /** A Content-ID or "start" value without its enclosing angle brackets, so "smil" matches "<smil>" (AOSP compared them as they were). */
    private fun withoutAngleBrackets(value: ByteArray): ByteArray = if (value.size >= 2 && value[0] == '<'.code.toByte() && value[value.size - 1] == '>'.code.toByte()) value.copyOfRange(1, value.size - 1) else value

    /** The Content-Type parameters the codec uses; null fields were not in the PDU. */
    internal class ContentTypeParams {
        var type: ByteArray? = null
        var start: ByteArray? = null
        var charset: Int? = null
        var charsetName: String? = null
        var name: ByteArray? = null
    }

    companion object {
        /** The most parts a message may have here. */
        const val MAX_PARTS = 200

        // The next are WAP values defined in WSP specification.
        private const val QUOTE = 127
        private const val LENGTH_QUOTE = 31
        private const val TEXT_MIN = 32
        private const val TEXT_MAX = 127
        private const val SHORT_INTEGER_MAX = 127
        private const val SHORT_LENGTH_MAX = 30
        private const val LONG_INTEGER_LENGTH_MAX = 8
        private const val QUOTED_STRING_FLAG = 34
        private const val END_STRING_FLAG = 0x00

        // The next two are used by the interface "parseWapString" to distinguish Text-String and Quoted-String.
        internal const val TYPE_TEXT_STRING = 0
        internal const val TYPE_QUOTED_STRING = 1
        internal const val TYPE_TOKEN_STRING = 2

        // Specify the part position.
        private const val THE_FIRST_PART = 0
        private const val THE_LAST_PART = 1

        /** Takes the "/TYPE=..." suffix off an address (anything from the first "/" on, unless the address starts with it). The text is decoded and encoded again in the value's charset; AOSP used UTF-8 whatever the charset, which garbled others (still the fallback for a charset the runtime doesn't know). */
        private fun stripAddressType(value: EncodedStringValue) {
            val charset = CharacterSets.getCharset(value.characterSet) ?: Charsets.UTF_8
            var str = String(value.textString, charset)
            val endIndex = str.indexOf('/')
            if (endIndex > 0) str = str.substring(0, endIndex)
            value.textString = str.toByteArray(charset)
        }

        /**
         * Parses an unsigned integer (Uintvar-integer). From wap-230-wsp-20010705-a.pdf: the maximum size of a uintvar is 32 bits, so it will be encoded in no more than 5 octets (not checked here).
         *
         * @return the integer, -1 when the data ended
         */
        internal fun parseUnsignedInt(pduDataStream: ByteArrayInputStream): Int {
            var result = 0
            var temp = pduDataStream.read()
            if (temp == -1) return temp

            while ((temp and 0x80) != 0) {
                result = result shl 7
                result = result or (temp and 0x7F)
                temp = pduDataStream.read()
                if (temp == -1) return temp
            }

            result = result shl 7
            result = result or (temp and 0x7F)

            return result
        }

        /**
         * Parses a value length. From wap-230-wsp-20010705-a.pdf: Value-length = Short-length | (Length-quote Length); Short-length = <Any octet 0-30>; Length-quote = <Octet 31>; Length = Uintvar-integer; Uintvar-integer = 1*5 OCTET.
         *
         * @throws RuntimeException when the first octet is above 31 (also at the end of the data)
         */
        internal fun parseValueLength(pduDataStream: ByteArrayInputStream): Int {
            val first = pduDataStream.read() and 0xFF

            if (first <= SHORT_LENGTH_MAX) {
                return first
            } else if (first == LENGTH_QUOTE) {
                return parseUnsignedInt(pduDataStream)
            }

            throw RuntimeException("Value length > LENGTH_QUOTE!")
        }

        /**
         * Parses an encoded string value. From OMA-TS-MMS-ENC-V1_3-20050927-C.pdf: Encoded-string-value = Text-string | Value-length Char-set Text-string.
         *
         * As in AOSP, the text of most charsets is read as a Text-string up to its End-of-string, keeping only TEXT octets. A UCS-2 or UTF-16 text can't be read that way (its characters contain 0x00 and octets above 0x7F), so it is read as the Value-length says, unfiltered, without a leading Quote and the End-of-string, and parsing resumes at the value's end. For every other charset the Value-length is ignored and the End-of-string trusted, as in AOSP.
         *
         * @return the value, null for a blank or empty one
         */
        internal fun parseEncodedStringValue(pduDataStream: ByteArrayInputStream): EncodedStringValue? {
            pduDataStream.mark(1)
            var charset = 0
            val first = pduDataStream.read() and 0xFF
            if (first == 0) return null // Blank subject, bail.

            pduDataStream.reset()
            if (first < TEXT_MIN) {
                val valueLength = parseValueLength(pduDataStream)
                // Bytes left in the data at the value's end.
                val valueEnd = maxOf(pduDataStream.available() - valueLength, 0)

                charset = parseCharset(pduDataStream) // get the "Charset"

                if (charset in UTF_16_CHARSETS) {
                    val textLength = maxOf(pduDataStream.available() - valueEnd, 0)
                    val raw = ByteArray(textLength)
                    pduDataStream.read(raw, 0, textLength)
                    val text = utf16Text(raw)
                    return if (text.isEmpty()) null else EncodedStringValue(charset, text)
                }
            }

            val textString = parseWapString(pduDataStream, TYPE_TEXT_STRING) ?: return null
            return if (0 != charset) EncodedStringValue(charset, textString) else EncodedStringValue(textString)
        }

        /** The MIBenum numbers of UCS-2 and the UTF-16 charsets (UTF-16BE 1013, UTF-16LE 1014, UTF-16 1015). */
        private val UTF_16_CHARSETS = setOf(CharacterSets.UCS2, CharacterSets.UTF_16BE, CharacterSets.UTF_16LE, CharacterSets.UTF_16)

        /**
         * The text of a UCS-2 or UTF-16 value without a leading Quote and its End-of-string: its characters take two octets each, so with an odd count a single 0x00 at the end is the End-of-string (else a 0x7F at the start is the Quote), and with an even count a Quote and an End-of-string come as a pair, or the text ends with a two-octet 0x00 0x00.
         */
        private fun utf16Text(raw: ByteArray): ByteArray {
            var from = 0
            var to = raw.size
            val quote = QUOTE.toByte()
            if (raw.size % 2 == 1) {
                if (raw[to - 1].toInt() == 0) to-- else if (raw[0] == quote) from++
            } else if (raw.size >= 2) {
                if (raw[0] == quote && raw[to - 1].toInt() == 0) {
                    from++
                    to--
                } else if (raw[to - 1].toInt() == 0 && raw[to - 2].toInt() == 0) {
                    to -= 2
                }
            }
            return raw.copyOfRange(from, to)
        }

        /**
         * Reads the Char-set of an Encoded-string-value: Well-known-charset = Any-charset | Integer-value, so a Short-integer, or a Long-integer for MIBenum numbers above 127 (UCS-2 1000, UTF-16 1015, Big5 2026). AOSP read a Short-integer only. An octet that is neither form (9-127), or an octet 1-8 whose Long-integer names no charset [CharacterSets] knows (a raw MIBenum such as 0x05 for iso-8859-2), is read as AOSP read it: its low 7 bits.
         */
        internal fun parseCharset(pduDataStream: ByteArrayInputStream): Int {
            pduDataStream.mark(1)
            val first = pduDataStream.read()
            pduDataStream.reset()
            if (first in 0..LONG_INTEGER_LENGTH_MAX) {
                val value = parseLongInteger(pduDataStream)
                if (value <= Int.MAX_VALUE && CharacterSets.getMimeName(value.toInt()) != null) return value.toInt()
                pduDataStream.reset()
            }
            return parseShortInteger(pduDataStream)
        }

        /**
         * Parses a Text-String or Quoted-String. From wap-230-wsp-20010705-a.pdf: Text-string = [Quote] *TEXT End-of-string. If the first character in the TEXT is in the range of 128-255, a Quote character must precede it. Otherwise the Quote character must be omitted. The Quote is not part of the contents. Quote = <Octet 127>; End-of-string = <Octet 0>; Quoted-string = <Octet 34> *TEXT End-of-string; Token-text = Token End-of-string.
         *
         * @param stringType TYPE_TEXT_STRING or TYPE_QUOTED_STRING
         * @return the string without End-of-string, null when empty
         */
        internal fun parseWapString(pduDataStream: ByteArrayInputStream, stringType: Int): ByteArray? {
            // Mark supposed beginning of Text-string. We will have to mark again if first char is QUOTE or QUOTED_STRING_FLAG.
            pduDataStream.mark(1)

            // Check first char
            val temp = pduDataStream.read()
            if (TYPE_QUOTED_STRING == stringType && QUOTED_STRING_FLAG == temp) {
                // Mark again if QUOTED_STRING_FLAG and ignore it
                pduDataStream.mark(1)
            } else if (TYPE_TEXT_STRING == stringType && QUOTE == temp) {
                // Mark again if QUOTE and ignore it
                pduDataStream.mark(1)
            } else {
                // Otherwise go back to origin
                pduDataStream.reset()
            }

            // We are now definitely at the beginning of string. Return *TOKEN or *TEXT (Text-String without QUOTE, Quoted-String without QUOTED_STRING_FLAG and without End-of-string).
            return getWapString(pduDataStream, stringType)
        }

        /**
         * Whether [ch] is a TOKEN character defined in RFC2616. Token = 1*<any CHAR except CTLs or separators>; separators = "(" | ")" | "<" | ">" | "@" | "," | ";" | ":" | "\" | <"> | "/" | "[" | "]" | "?" | "=" | "{" | "}" | SP | HT; CHAR = <any US-ASCII character (octets 0 - 127)>; CTL = <any US-ASCII control character (octets 0 - 31) and DEL (127)>.
         */
        internal fun isTokenCharacter(ch: Int): Boolean {
            if (ch < 33 || ch > 126) return false
            return when (ch.toChar()) {
                '"', '(', ')', ',', '/', ':', ';', '<', '=', '>', '?', '@', '[', '\\', ']', '{', '}' -> false
                else -> true
            }
        }

        /**
         * Whether [ch] is TEXT defined in RFC2616. TEXT = <any OCTET except CTLs, but including LWS>; CTL = <any US-ASCII control character (octets 0 - 31) and DEL (127)>; LWS = [CRLF] 1*( SP | HT ).
         */
        internal fun isText(ch: Int): Boolean {
            if (ch in 32..126 || ch in 128..255) return true
            return when (ch) {
                '\t'.code, '\n'.code, '\r'.code -> true
                else -> false
            }
        }

        /** Reads up to End-of-string (or the end of the data), keeping only the TEXT (or TOKEN) characters; null when none. */
        internal fun getWapString(pduDataStream: ByteArrayInputStream, stringType: Int): ByteArray? {
            val out = ByteArrayOutputStream()
            var temp = pduDataStream.read()
            while (-1 != temp && 0 != temp) {
                // check each of the character
                if (stringType == TYPE_TOKEN_STRING) {
                    if (isTokenCharacter(temp)) out.write(temp)
                } else {
                    if (isText(temp)) out.write(temp)
                }

                temp = pduDataStream.read()
            }

            return if (out.size() > 0) out.toByteArray() else null
        }

        /** Extracts a byte value from the input stream (255 at the end of the data). */
        internal fun extractByteValue(pduDataStream: ByteArrayInputStream): Int = pduDataStream.read() and 0xFF

        /**
         * Parses a Short-integer. From wap-230-wsp-20010705-a.pdf: Short-integer = OCTET. Integers in range 0-127 shall be encoded as a one octet value with the most significant bit set to one (1xxx xxxx) and with the value in the remaining least significant bits.
         */
        internal fun parseShortInteger(pduDataStream: ByteArrayInputStream): Int = pduDataStream.read() and 0x7F

        /**
         * Parses a Long-integer. From wap-230-wsp-20010705-a.pdf: Long-integer = Short-length Multi-octet-integer. The Short-length indicates the length of the Multi-octet-integer. Multi-octet-integer = 1*30 OCTET. The content octets shall be an unsigned integer value with the most significant octet encoded first (big-endian representation). The minimum number of octets must be used to encode the value. Short-length = <Any octet 0-30>.
         *
         * @throws RuntimeException when the length is above 8 octets
         */
        internal fun parseLongInteger(pduDataStream: ByteArrayInputStream): Long {
            val count = pduDataStream.read() and 0xFF

            if (count > LONG_INTEGER_LENGTH_MAX) throw RuntimeException("Octet count greater than 8 and I can't represent that!")

            var result = 0L

            repeat(count) {
                val temp = pduDataStream.read()
                result = result shl 8
                result += (temp and 0xFF).toLong()
            }

            return result
        }

        /**
         * Parses an Integer-Value. From wap-230-wsp-20010705-a.pdf: Integer-Value = Short-integer | Long-integer.
         *
         * @throws RuntimeException when it is a Long-integer longer than 8 octets
         */
        internal fun parseIntegerValue(pduDataStream: ByteArrayInputStream): Long {
            pduDataStream.mark(1)
            val temp = pduDataStream.read()
            pduDataStream.reset()
            return if (temp > SHORT_INTEGER_MAX) parseShortInteger(pduDataStream).toLong() else parseLongInteger(pduDataStream)
        }

        /**
         * Skips [length] bytes of a wap value.
         *
         * @return the number of bytes skipped, -1 when fewer were left
         */
        internal fun skipWapValue(pduDataStream: ByteArrayInputStream, length: Int): Int {
            // Only the bytes left are read (AOSP allocated the whole length first); the result is the same.
            val toRead = minOf(length, pduDataStream.available())
            val readLen = pduDataStream.read(ByteArray(toRead), 0, toRead)
            return if (readLen < length) -1 else readLen
        }

        /**
         * Skips one parameter value by the form its first octet shows: Value-length and that many octets (Short-length, or Length-quote and a Uintvar-integer), a Text-string to its End-of-string, or a Short-integer.
         */
        private fun skipParameterValue(pduDataStream: ByteArrayInputStream) {
            pduDataStream.mark(1)
            val first = pduDataStream.read()
            pduDataStream.reset()
            when {
                first == -1 -> Unit
                first <= SHORT_LENGTH_MAX || first == LENGTH_QUOTE -> skipWapValue(pduDataStream, maxOf(parseValueLength(pduDataStream), 0))
                first <= TEXT_MAX -> parseWapString(pduDataStream, TYPE_TEXT_STRING)
                else -> pduDataStream.read()
            }
        }

        /**
         * Parses content type parameters. For now we just support four parameters used in mms: "type", "start", "name", "charset". From wap-230-wsp-20010705-a.pdf: Parameter = Typed-parameter | Untyped-parameter; Typed-parameter = Well-known-parameter-token Typed-value (the actual expected type of the value is implied by the well-known parameter); Well-known-parameter-token = Integer-value (the code values used for parameters are specified in the Assigned Numbers appendix); Typed-value = Compact-value | Text-value (in addition to the expected type, there may be no value; if the value cannot be encoded using the expected type, it shall be encoded as text); Compact-value = Integer-value | Date-value | Delta-seconds-value | Q-value | Version-value | Uri-value; Untyped-parameter = Token-text Untyped-value (the type of the value is unknown, but it shall be encoded as an integer, if that is possible); Untyped-value = Integer-value | Text-value.
         *
         * Without [params] (the Element-Descriptor header), a well-known "type" or a text "charset" throws [NullPointerException], as in AOSP.
         *
         * @param params to store parameters of Content-Type field
         * @param declaredLength length of all the parameters, as the PDU says
         */
        internal fun parseContentTypeParams(pduDataStream: ByteArrayInputStream, params: ContentTypeParams?, declaredLength: Int) {
            val startPos = pduDataStream.available()
            // No longer than the data left (AOSP looped as long as a malformed length said).
            val length = minOf(declaredLength, startPos)
            var lastLen = length
            while (0 < lastLen) {
                val param = pduDataStream.read()
                lastLen--

                when (param) {
                    // From rfc2387, chapter 3.1: The type parameter must be specified and its value is the MIME media type of the "root" body part. It permits a MIME user agent to determine the content-type without reference to the enclosed body part. If the value of the type parameter and the root body part's content-type differ then the User Agent's behavior is undefined. From wap-230-wsp-20010705-a.pdf: type = Constrained-encoding; Constrained-encoding = Extension-Media | Short-integer; Extension-media = *TEXT End-of-string.
                    PduPart.P_TYPE, PduPart.P_CT_MR_TYPE -> {
                        pduDataStream.mark(1)
                        val first = extractByteValue(pduDataStream)
                        pduDataStream.reset()
                        if (first > TEXT_MAX) {
                            // Short-integer (well-known type); not supported types are ignored.
                            val index = parseShortInteger(pduDataStream)
                            if (index < PduContentTypes.contentTypes.size) {
                                params!!.type = PduContentTypes.contentTypes[index].toByteArray(Charsets.UTF_8)
                            }
                        } else {
                            // Text-String (extension-media)
                            val type = parseWapString(pduDataStream, TYPE_TEXT_STRING)
                            if (type != null && params != null) params.type = type
                        }

                        lastLen = length - (startPos - pduDataStream.available())
                    }

                    // From oma-ts-mms-conf-v1_3.pdf, chapter 10.2.3: Start Parameter Referring to Presentation. From rfc2387, chapter 3.2: The start parameter, if given, is the content-ID of the compound object's "root". If not present the "root" is the first body part in the Multipart/Related entity. The "root" is the element the applications processes first. From wap-230-wsp-20010705-a.pdf: start = Text-String.
                    PduPart.P_START, PduPart.P_DEP_START -> {
                        val start = parseWapString(pduDataStream, TYPE_TEXT_STRING)
                        if (start != null && params != null) params.start = start

                        lastLen = length - (startPos - pduDataStream.available())
                    }

                    // From oma-ts-mms-conf-v1_3.pdf: In creation, the character set SHALL be either us-ascii (IANA MIBenum 3) or utf-8 (IANA MIBenum 106)[Unicode]. In retrieval, both us-ascii and utf-8 SHALL be supported. From wap-230-wsp-20010705-a.pdf: charset = Well-known-charset|Text-String; Well-known-charset = Any-charset | Integer-value (both are encoded using values from Character Set Assignments table in Assigned Numbers); Any-charset = <Octet 128> (equivalent to the special RFC2616 charset value "*").
                    PduPart.P_CHARSET -> {
                        pduDataStream.mark(1)
                        val firstValue = extractByteValue(pduDataStream)
                        pduDataStream.reset()
                        // Check first char
                        if ((firstValue > TEXT_MIN && firstValue < TEXT_MAX) || END_STRING_FLAG == firstValue) {
                            // Text-String (extension-charset); not a well-known charset (the names are matched exactly), use "*" and keep the name, which the runtime may still know. An empty one throws, as in AOSP.
                            val charsetStr = String(parseWapString(pduDataStream, TYPE_TEXT_STRING)!!, Charsets.UTF_8)
                            val mibEnum = CharacterSets.getMibEnumValue(charsetStr)
                            params!!.charset = mibEnum ?: CharacterSets.ANY_CHARSET
                            if (mibEnum == null) params.charsetName = charsetStr
                        } else {
                            // Well-known-charset
                            val charset = parseIntegerValue(pduDataStream).toInt()
                            if (params != null) params.charset = charset
                        }

                        lastLen = length - (startPos - pduDataStream.available())
                    }

                    // From oma-ts-mms-conf-v1_3.pdf: A name for multipart object SHALL be encoded using name-parameter for Content-Type header in WSP multipart headers. From wap-230-wsp-20010705-a.pdf: name = Text-String.
                    PduPart.P_DEP_NAME, PduPart.P_NAME -> {
                        val name = parseWapString(pduDataStream, TYPE_TEXT_STRING)
                        if (name != null && params != null) params.name = name

                        lastLen = length - (startPos - pduDataStream.available())
                    }

                    // The data ended.
                    -1 -> lastLen = 0

                    else -> {
                        // Not supported Content-Type parameter: skip it by its value and go on with the next ones (AOSP skipped all the rest, losing a "type" or "start" after it).
                        when {
                            // Untyped-parameter: the rest of its Token-text name.
                            param in TEXT_MIN..TEXT_MAX -> getWapString(pduDataStream, TYPE_TEXT_STRING)
                            // A Well-known-parameter-token given as a Long-integer: its octets.
                            param <= SHORT_LENGTH_MAX -> skipWapValue(pduDataStream, param)
                        }
                        if (param == PduPart.P_Q) {
                            // Q-value: a Uintvar-integer of one or two octets.
                            parseUnsignedInt(pduDataStream)
                        } else {
                            skipParameterValue(pduDataStream)
                        }
                        lastLen = length - (startPos - pduDataStream.available())
                    }
                }
            }
            // A lastLen other than 0 here means a corrupt Content-Type; AOSP only logs it.
        }

        /**
         * Parses a content type. From wap-230-wsp-20010705-a.pdf: Content-type-value = Constrained-media | Content-general-form; Content-general-form = Value-length Media-type; Media-type = (Well-known-media | Extension-Media) *(Parameter).
         *
         * @param params to store parameters in Content-Type header field
         * @return the Content-Type value; "*" "/" "*" for a corrupt one
         */
        internal fun parseContentType(pduDataStream: ByteArrayInputStream, params: ContentTypeParams?): ByteArray? {
            val contentType: ByteArray?
            pduDataStream.mark(1)
            val cur = pduDataStream.read() and 0xFF
            pduDataStream.reset()

            if (cur < TEXT_MIN) {
                val length = parseValueLength(pduDataStream)
                val startPos = pduDataStream.available()
                pduDataStream.mark(1)
                val first = pduDataStream.read() and 0xFF
                pduDataStream.reset()

                if (first in TEXT_MIN..TEXT_MAX) {
                    contentType = parseWapString(pduDataStream, TYPE_TEXT_STRING)
                } else if (first > TEXT_MAX) {
                    val index = parseShortInteger(pduDataStream)

                    if (index < PduContentTypes.contentTypes.size) {
                        // well-known type
                        contentType = PduContentTypes.contentTypes[index].toByteArray(Charsets.UTF_8)
                    } else {
                        pduDataStream.reset()
                        contentType = parseWapString(pduDataStream, TYPE_TEXT_STRING)
                    }
                } else {
                    // Corrupt content-type
                    return PduContentTypes.contentTypes[0].toByteArray(Charsets.UTF_8) // "*/*"
                }

                val parameterLen = length - (startPos - pduDataStream.available())
                if (parameterLen > 0) {
                    // have parameters
                    parseContentTypeParams(pduDataStream, params, parameterLen)
                }

                if (parameterLen < 0) {
                    // Corrupt MMS message
                    return PduContentTypes.contentTypes[0].toByteArray(Charsets.UTF_8) // "*/*"
                }
            } else if (cur <= TEXT_MAX) {
                contentType = parseWapString(pduDataStream, TYPE_TEXT_STRING)
            } else {
                contentType = PduContentTypes.contentTypes[parseShortInteger(pduDataStream)].toByteArray(Charsets.UTF_8)
            }

            return contentType
        }

        /**
         * Checks the mandatory headers of a PDU.
         *
         * @return true if the PDU has all of the mandatory headers of its type (and its type is one the parser supports), false otherwise.
         */
        internal fun checkMandatoryHeader(headers: PduHeaders): Boolean {
            // get message type
            val messageType = headers.getOctet(PduHeaders.MESSAGE_TYPE)

            // check Mms-Version field: every message should have Mms-Version field.
            if (0 == headers.getOctet(PduHeaders.MMS_VERSION)) return false

            // check mandatory header fields
            return when (messageType) {
                // Content-Type, From and Transaction-Id fields.
                PduHeaders.MESSAGE_TYPE_SEND_REQ ->
                    headers.getTextString(PduHeaders.CONTENT_TYPE) != null &&
                        headers.getEncodedStringValue(PduHeaders.FROM) != null &&
                        headers.getTextString(PduHeaders.TRANSACTION_ID) != null
                // Response-Status and Transaction-Id fields.
                PduHeaders.MESSAGE_TYPE_SEND_CONF ->
                    headers.getOctet(PduHeaders.RESPONSE_STATUS) != 0 &&
                        headers.getTextString(PduHeaders.TRANSACTION_ID) != null
                // Content-Location, Expiry, Message-Class, Message-Size and Transaction-Id fields.
                PduHeaders.MESSAGE_TYPE_NOTIFICATION_IND ->
                    headers.getTextString(PduHeaders.CONTENT_LOCATION) != null &&
                        headers.getLongInteger(PduHeaders.EXPIRY) != -1L &&
                        headers.getTextString(PduHeaders.MESSAGE_CLASS) != null &&
                        headers.getLongInteger(PduHeaders.MESSAGE_SIZE) != -1L &&
                        headers.getTextString(PduHeaders.TRANSACTION_ID) != null
                // Status and Transaction-Id fields.
                PduHeaders.MESSAGE_TYPE_NOTIFYRESP_IND ->
                    headers.getOctet(PduHeaders.STATUS) != 0 &&
                        headers.getTextString(PduHeaders.TRANSACTION_ID) != null
                // Content-Type and Date fields.
                PduHeaders.MESSAGE_TYPE_RETRIEVE_CONF ->
                    headers.getTextString(PduHeaders.CONTENT_TYPE) != null &&
                        headers.getLongInteger(PduHeaders.DATE) != -1L
                // Date, Message-Id, Status and To fields.
                PduHeaders.MESSAGE_TYPE_DELIVERY_IND ->
                    headers.getLongInteger(PduHeaders.DATE) != -1L &&
                        headers.getTextString(PduHeaders.MESSAGE_ID) != null &&
                        headers.getOctet(PduHeaders.STATUS) != 0 &&
                        headers.getEncodedStringValues(PduHeaders.TO) != null
                // Transaction-Id field.
                PduHeaders.MESSAGE_TYPE_ACKNOWLEDGE_IND ->
                    headers.getTextString(PduHeaders.TRANSACTION_ID) != null
                // Date, From, Message-Id, Read-Status and To fields.
                PduHeaders.MESSAGE_TYPE_READ_ORIG_IND ->
                    headers.getLongInteger(PduHeaders.DATE) != -1L &&
                        headers.getEncodedStringValue(PduHeaders.FROM) != null &&
                        headers.getTextString(PduHeaders.MESSAGE_ID) != null &&
                        headers.getOctet(PduHeaders.READ_STATUS) != 0 &&
                        headers.getEncodedStringValues(PduHeaders.TO) != null
                // From, Message-Id, Read-Status and To fields.
                PduHeaders.MESSAGE_TYPE_READ_REC_IND ->
                    headers.getEncodedStringValue(PduHeaders.FROM) != null &&
                        headers.getTextString(PduHeaders.MESSAGE_ID) != null &&
                        headers.getOctet(PduHeaders.READ_STATUS) != 0 &&
                        headers.getEncodedStringValues(PduHeaders.TO) != null
                // Parser doesn't support this message type in this version.
                else -> false
            }
        }
    }
}
