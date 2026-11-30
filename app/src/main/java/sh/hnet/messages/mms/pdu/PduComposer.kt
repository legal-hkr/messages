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

import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * Reads the data of a part that is not in memory (its [PduPart.data] is null), typically from [PduPart.dataUri]; null when it can't be read. An [IOException] or [RuntimeException] it throws fails the composing as null does.
 */
fun interface PartData {
    fun read(part: PduPart): ByteArray?
}

/**
 * Encodes a PDU into its binary form (OMA-TS-MMS-ENC 1.3 over WAP-230-WSP encodings): [SendReq], [NotifyRespInd], [AcknowledgeInd] and [ReadRecInd]. AOSP's composer also wrote M-Notification.ind, which only an MMSC sends (and wrote its message size in a form the parser doesn't read); that is not ported.
 *
 * Kept from AOSP: an M-Send.req without any To, Cc or Bcc is still composed (its "at least one recipient" check never fails). Changed from AOSP: charsets (of Encoded-string-values and the part charset parameter) are written as an Integer-value, a Long-integer above 127, instead of a Short-integer cut to 7 bits; empty values no longer throw (an empty Text-string is End-of-string alone; an empty subject, message class, root type parameter or Content-Location is left out; an empty part content type is written as `*` `/` `*`; an empty name counts as missing).
 *
 * @param pdu the PDU to be composed
 * @param partData reads the parts whose data is not in memory (AOSP opened their content URIs itself)
 */
class PduComposer(private val pdu: GenericPdu, private val partData: PartData = PartData { null }) {
    /** The output message. */
    private var message = ByteArrayOutputStream()

    /** Current visiting position of the message. */
    private var position = 0

    /** Message compose buffer stack. */
    private val stack = BufferStack()

    /** Header of this pdu. */
    private val pduHeader: PduHeaders = pdu.pduHeaders

    /**
     * Makes the message. No need to check whether mandatory fields are set, because the constructors of outgoing PDUs take care of this.
     *
     * @return the encoded message, null if the PDU is invalid or of a type the composer doesn't write.
     */
    fun make(): ByteArray? {
        // Get Message-type.
        val result = when (pdu.messageType) {
            PduHeaders.MESSAGE_TYPE_SEND_REQ -> makeSendReqPdu()
            PduHeaders.MESSAGE_TYPE_NOTIFYRESP_IND -> makeNotifyResp()
            PduHeaders.MESSAGE_TYPE_ACKNOWLEDGE_IND -> makeAckInd()
            PduHeaders.MESSAGE_TYPE_READ_REC_IND -> makeReadRecInd()
            else -> return null
        }
        return if (result == PDU_COMPOSE_SUCCESS) message.toByteArray() else null
    }

    /** Copies [length] bytes of [buf] from [pos] to the message. */
    private fun arraycopy(buf: ByteArray, pos: Int, length: Int) {
        message.write(buf, pos, length)
        position += length
    }

    /** Appends a byte to the message. */
    private fun append(value: Int) {
        message.write(value)
        position++
    }

    /**
     * Appends a short integer value to the message. From WAP-230-WSP-20010705-a: Short-integer = OCTET; Integers in range 0-127 shall be encoded as a one octet value with the most significant bit set to one (1xxx xxxx) and with the value in the remaining least significant bits. In our implementation, only low 7 bits are stored and otherwise bits are ignored. This implementation doesn't check the validity of parameter, since it assumes that the values are validated in the GenericPdu setter methods.
     */
    private fun appendShortInteger(value: Int) {
        append((value or 0x80) and 0xff)
    }

    /** Appends an octet number between 128 and 255 to the message (a value between 0 and 127 should be appended by using appendShortInteger). Not validated here: the GenericPdu setters do. */
    private fun appendOctet(number: Int) {
        append(number)
    }

    /** Appends a short length to the message. From WAP-230-WSP-20010705-a: Short-length = <Any octet 0-30>. Not validated here: the GenericPdu setters do. */
    private fun appendShortLength(value: Int) {
        append(value)
    }

    /**
     * Appends a long integer to the message. From WAP-230-WSP-20010705-a: Long-integer = Short-length Multi-octet-integer; the Short-length indicates the length of the Multi-octet-integer; Multi-octet-integer = 1*30 OCTET; the content octets shall be an unsigned integer value with the most significant octet encoded first (big-endian representation); the minimum number of octets must be used to encode the value.
     */
    private fun appendLongInteger(longInt: Long) {
        var size = 0
        var temp = longInt

        // Count the length of the long integer.
        while (temp != 0L && size < LONG_INTEGER_LENGTH_MAX) {
            temp = temp ushr 8
            size++
        }

        // Set Length.
        appendShortLength(size)

        // Count and set the long integer.
        var shift = (size - 1) * 8
        repeat(size) {
            append(((longInt ushr shift) and 0xff).toInt())
            shift -= 8
        }
    }

    /**
     * Appends a text string to the message. From WAP-230-WSP-20010705-a: Text-string = [Quote] *TEXT End-of-string; if the first character in the TEXT is in the range of 128-255, a Quote character must precede it, otherwise the Quote character must be omitted; the Quote is not part of the contents. An empty [text] is written as End-of-string alone (AOSP threw [ArrayIndexOutOfBoundsException]).
     */
    private fun appendTextString(text: ByteArray) {
        if (text.isNotEmpty() && (text[0].toInt() and 0xff) > TEXT_MAX) { // No need to check for <= 255
            append(TEXT_MAX)
        }

        arraycopy(text, 0, text.size)
        append(0)
    }

    /** Appends a text string to the message, in UTF-8. */
    private fun appendTextString(str: String) {
        appendTextString(str.toByteArray(Charsets.UTF_8))
    }

    /**
     * Appends an encoded string value to the message. From OMA-TS-MMS-ENC-V1_3-20050927-C: Encoded-string-value = Text-string | Value-length Char-set Text-string. In the implementation of EncodedStringValue, the charset field will never be 0, so it is always composed as Value-length Char-set Text-string, the charset as an Integer-value (Well-known-charset), so MIBenum numbers above 127 come out right (AOSP wrote a Short-integer).
     */
    private fun appendEncodedString(enStr: EncodedStringValue) {
        val charset = enStr.characterSet
        val textString = enStr.textString

        stack.newbuf()
        val start = stack.mark()

        appendIntegerValue(charset.toLong())
        appendTextString(textString)

        val len = start.length
        stack.pop()
        appendValueLength(len.toLong())
        stack.copy()
    }

    /**
     * Appends a uintvar integer to the message. From WAP-230-WSP-20010705-a: To encode a large unsigned integer, split it into 7-bit fragments and place them in the payloads of multiple octets. The most significant bits are placed in the first octets with the least significant bits ending up in the last octet. All octets MUST set the Continue bit to 1 except the last octet, which MUST set the Continue bit to 0.
     */
    private fun appendUintvarInteger(value: Long) {
        var i = 0
        var max = SHORT_INTEGER_MAX.toLong()

        while (i < 5) {
            if (value < max) break
            max = (max shl 7) or 0x7fL
            i++
        }

        while (i > 0) {
            var temp = value ushr (i * 7)
            temp = temp and 0x7f

            append(((temp or 0x80) and 0xff).toInt())

            i--
        }

        append((value and 0x7f).toInt())
    }

    /** Appends an Integer-value to the message. From WAP-230-WSP-20010705-a: Integer-Value = Short-integer | Long-integer. */
    private fun appendIntegerValue(value: Long) {
        if (value in 0..SHORT_INTEGER_MAX.toLong()) appendShortInteger(value.toInt()) else appendLongInteger(value)
    }

    /** Appends a date value to the message. From OMA-TS-MMS-ENC-V1_3-20050927-C: Date-value = Long-integer. */
    private fun appendDateValue(date: Long) {
        appendLongInteger(date)
    }

    /**
     * Appends a value length to the message. From WAP-230-WSP-20010705-a: Value-length = Short-length | (Length-quote Length); value length is used to indicate the length of the value to follow; Short-length = <Any octet 0-30>; Length-quote = <Octet 31>; Length = Uintvar-integer.
     */
    private fun appendValueLength(value: Long) {
        if (value < LENGTH_QUOTE) {
            appendShortLength(value.toInt())
            return
        }

        append(LENGTH_QUOTE)
        appendUintvarInteger(value)
    }

    /** Appends a quoted string to the message. From WAP-230-WSP-20010705-a: Quoted-string = <Octet 34> *TEXT End-of-string; the TEXT encodes an RFC2616 Quoted-string with the enclosing quotation-marks <"> removed. */
    private fun appendQuotedString(text: ByteArray) {
        append(QUOTED_STRING_FLAG)
        arraycopy(text, 0, text.size)
        append(END_STRING_FLAG)
    }

    /** Appends a quoted string to the message, in UTF-8. */
    private fun appendQuotedString(str: String) {
        appendQuotedString(str.toByteArray(Charsets.UTF_8))
    }

    /** A copy of [address] with the "/TYPE=..." suffix its kind needs (phone numbers, IPv4 and IPv6 addresses; e-mail and unknown ones get none). */
    private fun appendAddressType(address: EncodedStringValue): EncodedStringValue {
        val addressType = checkAddressType(address.string)
        val temp = EncodedStringValue(address.characterSet, address.textString)
        when (addressType) {
            // Phone number.
            PDU_PHONE_NUMBER_ADDRESS_TYPE -> temp.appendTextString(STRING_PHONE_NUMBER_ADDRESS_TYPE.toByteArray(Charsets.UTF_8))
            // Ipv4 address.
            PDU_IPV4_ADDRESS_TYPE -> temp.appendTextString(STRING_IPV4_ADDRESS_TYPE.toByteArray(Charsets.UTF_8))
            // Ipv6 address.
            PDU_IPV6_ADDRESS_TYPE -> temp.appendTextString(STRING_IPV6_ADDRESS_TYPE.toByteArray(Charsets.UTF_8))
        }
        return temp
    }

    /** Appends header [field] with its value to the message. */
    private fun appendHeader(field: Int): Int {
        when (field) {
            PduHeaders.MMS_VERSION -> {
                appendOctet(field)

                val version = pduHeader.getOctet(field)
                appendShortInteger(if (0 == version) PduHeaders.CURRENT_MMS_VERSION else version)
            }

            PduHeaders.MESSAGE_ID, PduHeaders.TRANSACTION_ID, PduHeaders.CONTENT_LOCATION -> {
                val textString = pduHeader.getTextString(field) ?: return PDU_COMPOSE_FIELD_NOT_SET

                appendOctet(field)
                appendTextString(textString)
            }

            PduHeaders.TO, PduHeaders.BCC, PduHeaders.CC -> {
                val addr = pduHeader.getEncodedStringValues(field) ?: return PDU_COMPOSE_FIELD_NOT_SET

                for (address in addr) {
                    val temp = appendAddressType(address)
                    appendOctet(field)
                    appendEncodedString(temp)
                }
            }

            PduHeaders.FROM -> {
                // Value-length (Address-present-token Encoded-string-value | Insert-address-token)
                appendOctet(field)

                val from = pduHeader.getEncodedStringValue(field)
                if (from == null || from.string.isEmpty() || String(from.textString, Charsets.UTF_8) == PduHeaders.FROM_INSERT_ADDRESS_TOKEN_STR) {
                    // Length of from = 1
                    append(1)
                    // Insert-address-token = <Octet 129>
                    append(PduHeaders.FROM_INSERT_ADDRESS_TOKEN)
                } else {
                    stack.newbuf()
                    val fstart = stack.mark()

                    // Address-present-token = <Octet 128>
                    append(PduHeaders.FROM_ADDRESS_PRESENT_TOKEN)

                    appendEncodedString(appendAddressType(from))

                    val flen = fstart.length
                    stack.pop()
                    appendValueLength(flen.toLong())
                    stack.copy()
                }
            }

            PduHeaders.READ_STATUS, PduHeaders.STATUS, PduHeaders.REPORT_ALLOWED, PduHeaders.PRIORITY, PduHeaders.DELIVERY_REPORT, PduHeaders.READ_REPORT -> {
                val octet = pduHeader.getOctet(field)
                if (0 == octet) return PDU_COMPOSE_FIELD_NOT_SET

                appendOctet(field)
                appendOctet(octet)
            }

            PduHeaders.DATE -> {
                val date = pduHeader.getLongInteger(field)
                if (-1L == date) return PDU_COMPOSE_FIELD_NOT_SET

                appendOctet(field)
                appendDateValue(date)
            }

            PduHeaders.SUBJECT -> {
                // An empty subject is left out: the header is optional.
                val enString = pduHeader.getEncodedStringValue(field)?.takeIf { it.textString.isNotEmpty() } ?: return PDU_COMPOSE_FIELD_NOT_SET

                appendOctet(field)
                appendEncodedString(enString)
            }

            PduHeaders.MESSAGE_CLASS -> {
                // An empty class is left out: the header is optional where the composer writes it.
                val messageClass = pduHeader.getTextString(field)?.takeIf { it.isNotEmpty() } ?: return PDU_COMPOSE_FIELD_NOT_SET

                appendOctet(field)
                when {
                    messageClass.contentEquals(PduHeaders.MESSAGE_CLASS_ADVERTISEMENT_STR.toByteArray(Charsets.UTF_8)) -> appendOctet(PduHeaders.MESSAGE_CLASS_ADVERTISEMENT)
                    messageClass.contentEquals(PduHeaders.MESSAGE_CLASS_AUTO_STR.toByteArray(Charsets.UTF_8)) -> appendOctet(PduHeaders.MESSAGE_CLASS_AUTO)
                    messageClass.contentEquals(PduHeaders.MESSAGE_CLASS_PERSONAL_STR.toByteArray(Charsets.UTF_8)) -> appendOctet(PduHeaders.MESSAGE_CLASS_PERSONAL)
                    messageClass.contentEquals(PduHeaders.MESSAGE_CLASS_INFORMATIONAL_STR.toByteArray(Charsets.UTF_8)) -> appendOctet(PduHeaders.MESSAGE_CLASS_INFORMATIONAL)
                    else -> appendTextString(messageClass)
                }
            }

            // Written as Value-length Relative-token Long-integer: right for Expiry; AOSP wrote Message-Size so too, but only for M-Notification.ind, which is not ported.
            PduHeaders.EXPIRY, PduHeaders.MESSAGE_SIZE -> {
                val value = pduHeader.getLongInteger(field)
                if (-1L == value) return PDU_COMPOSE_FIELD_NOT_SET

                appendOctet(field)

                stack.newbuf()
                val valueStart = stack.mark()

                append(PduHeaders.VALUE_RELATIVE_TOKEN)
                appendLongInteger(value)

                val valueLength = valueStart.length
                stack.pop()
                appendValueLength(valueLength.toLong())
                stack.copy()
            }

            else -> return PDU_COMPOSE_FIELD_NOT_SUPPORTED
        }

        return PDU_COMPOSE_SUCCESS
    }

    /** Makes M-Read-Rec.ind. */
    private fun makeReadRecInd(): Int {
        // X-Mms-Message-Type
        appendOctet(PduHeaders.MESSAGE_TYPE)
        appendOctet(PduHeaders.MESSAGE_TYPE_READ_REC_IND)

        // X-Mms-MMS-Version
        if (appendHeader(PduHeaders.MMS_VERSION) != PDU_COMPOSE_SUCCESS) return PDU_COMPOSE_CONTENT_ERROR

        // Message-ID
        if (appendHeader(PduHeaders.MESSAGE_ID) != PDU_COMPOSE_SUCCESS) return PDU_COMPOSE_CONTENT_ERROR

        // To
        if (appendHeader(PduHeaders.TO) != PDU_COMPOSE_SUCCESS) return PDU_COMPOSE_CONTENT_ERROR

        // From
        if (appendHeader(PduHeaders.FROM) != PDU_COMPOSE_SUCCESS) return PDU_COMPOSE_CONTENT_ERROR

        // Date Optional
        appendHeader(PduHeaders.DATE)

        // X-Mms-Read-Status
        if (appendHeader(PduHeaders.READ_STATUS) != PDU_COMPOSE_SUCCESS) return PDU_COMPOSE_CONTENT_ERROR

        // X-Mms-Applic-ID, X-Mms-Reply-Applic-ID and X-Mms-Aux-Applic-Info are optional and not supported.
        return PDU_COMPOSE_SUCCESS
    }

    /** Makes M-NotifyResp.ind. */
    private fun makeNotifyResp(): Int {
        // X-Mms-Message-Type
        appendOctet(PduHeaders.MESSAGE_TYPE)
        appendOctet(PduHeaders.MESSAGE_TYPE_NOTIFYRESP_IND)

        // X-Mms-Transaction-ID
        if (appendHeader(PduHeaders.TRANSACTION_ID) != PDU_COMPOSE_SUCCESS) return PDU_COMPOSE_CONTENT_ERROR

        // X-Mms-MMS-Version
        if (appendHeader(PduHeaders.MMS_VERSION) != PDU_COMPOSE_SUCCESS) return PDU_COMPOSE_CONTENT_ERROR

        // X-Mms-Status
        if (appendHeader(PduHeaders.STATUS) != PDU_COMPOSE_SUCCESS) return PDU_COMPOSE_CONTENT_ERROR

        // X-Mms-Report-Allowed Optional (not support)
        return PDU_COMPOSE_SUCCESS
    }

    /** Makes M-Acknowledge.ind. */
    private fun makeAckInd(): Int {
        // X-Mms-Message-Type
        appendOctet(PduHeaders.MESSAGE_TYPE)
        appendOctet(PduHeaders.MESSAGE_TYPE_ACKNOWLEDGE_IND)

        // X-Mms-Transaction-ID
        if (appendHeader(PduHeaders.TRANSACTION_ID) != PDU_COMPOSE_SUCCESS) return PDU_COMPOSE_CONTENT_ERROR

        // X-Mms-MMS-Version
        if (appendHeader(PduHeaders.MMS_VERSION) != PDU_COMPOSE_SUCCESS) return PDU_COMPOSE_CONTENT_ERROR

        // X-Mms-Report-Allowed Optional
        appendHeader(PduHeaders.REPORT_ALLOWED)

        return PDU_COMPOSE_SUCCESS
    }

    /** Makes M-Send.req. */
    private fun makeSendReqPdu(): Int {
        // X-Mms-Message-Type
        appendOctet(PduHeaders.MESSAGE_TYPE)
        appendOctet(PduHeaders.MESSAGE_TYPE_SEND_REQ)

        // X-Mms-Transaction-ID
        appendOctet(PduHeaders.TRANSACTION_ID)

        // Transaction-ID should be set (by Transaction) before make().
        val trid = pduHeader.getTextString(PduHeaders.TRANSACTION_ID) ?: throw IllegalArgumentException("Transaction-ID is null.")
        appendTextString(trid)

        // X-Mms-MMS-Version
        if (appendHeader(PduHeaders.MMS_VERSION) != PDU_COMPOSE_SUCCESS) return PDU_COMPOSE_CONTENT_ERROR

        // Date Date-value Optional.
        appendHeader(PduHeaders.DATE)

        // From
        if (appendHeader(PduHeaders.FROM) != PDU_COMPOSE_SUCCESS) return PDU_COMPOSE_CONTENT_ERROR

        // To, Cc, Bcc. AOSP counts a recipient header as present unless it fails with a content error, which none of them can; so "need at least one of cc, bcc and to" never fails, and a message without recipients is composed (the MMSC refuses it).
        var recipient = false
        if (appendHeader(PduHeaders.TO) != PDU_COMPOSE_CONTENT_ERROR) recipient = true
        if (appendHeader(PduHeaders.CC) != PDU_COMPOSE_CONTENT_ERROR) recipient = true
        if (appendHeader(PduHeaders.BCC) != PDU_COMPOSE_CONTENT_ERROR) recipient = true
        if (!recipient) return PDU_COMPOSE_CONTENT_ERROR

        // Subject Optional
        appendHeader(PduHeaders.SUBJECT)

        // X-Mms-Message-Class Optional. Message-class-value = Class-identifier | Token-text
        appendHeader(PduHeaders.MESSAGE_CLASS)

        // X-Mms-Expiry Optional
        appendHeader(PduHeaders.EXPIRY)

        // X-Mms-Priority Optional
        appendHeader(PduHeaders.PRIORITY)

        // X-Mms-Delivery-Report Optional
        appendHeader(PduHeaders.DELIVERY_REPORT)

        // X-Mms-Read-Report Optional
        appendHeader(PduHeaders.READ_REPORT)

        // Content-Type
        appendOctet(PduHeaders.CONTENT_TYPE)

        // Message body
        return makeMessageBody()
    }

    /** Makes the message body: the content type with its "start" and "type" parameters, then the parts. */
    private fun makeMessageBody(): Int {
        // 1. add body informations
        stack.newbuf() // Switching buffer because we need to

        val ctStart = stack.mark()

        // This contentTypeIdentifier should be used for type of attachment...
        val contentType = String(pduHeader.getTextString(PduHeaders.CONTENT_TYPE)!!, Charsets.UTF_8)
        // content type is mandatory
        val contentTypeIdentifier = CONTENT_TYPE_MAP[contentType] ?: return PDU_COMPOSE_CONTENT_ERROR

        appendShortInteger(contentTypeIdentifier)

        val body = (pdu as SendReq).body
        if (body == null || body.partsNum == 0) {
            // empty message
            appendUintvarInteger(0)
            stack.pop()
            stack.copy()
            return PDU_COMPOSE_SUCCESS
        }

        // content-type parameters of the root (first) part: start, its Content-ID (never empty), and type, left out when its content type is missing or empty (it is optional; AOSP threw on these, and the parts below refuse a missing one)
        val root = body.getPart(0)
        val start = root.contentId
        if (start != null) {
            appendOctet(PduPart.P_DEP_START)
            if ('<'.code.toByte() == start[0] && '>'.code.toByte() == start[start.size - 1]) {
                appendTextString(start)
            } else {
                appendTextString("<" + String(start, Charsets.UTF_8) + ">")
            }
        }
        val rootType = root.contentType
        if (rootType != null && rootType.isNotEmpty()) {
            appendOctet(PduPart.P_CT_MR_TYPE)
            appendTextString(rootType)
        }

        val ctLength = ctStart.length
        stack.pop()
        appendValueLength(ctLength.toLong())
        stack.copy()

        // 3. add content
        val partNum = body.partsNum
        appendUintvarInteger(partNum.toLong())
        for (i in 0 until partNum) {
            val part = body.getPart(i)
            stack.newbuf() // Leaving space for header length and data length
            val attachment = stack.mark()

            stack.newbuf() // Leaving space for Content-Type length
            val contentTypeBegin = stack.mark()

            // content type is mandatory
            val partContentType = part.contentType ?: return PDU_COMPOSE_CONTENT_ERROR

            // content-type value; an empty one is written as "*/*", as the parser reads a missing one (AOSP threw)
            val partContentTypeIdentifier = if (partContentType.isEmpty()) 0 else CONTENT_TYPE_MAP[String(partContentType, Charsets.UTF_8)]
            if (partContentTypeIdentifier == null) {
                appendTextString(partContentType)
            } else {
                appendShortInteger(partContentTypeIdentifier)
            }

            // Content-type parameter : name. The value of name, filename, content-location is the same. Just one of them is enough for this PDU. At least one of them should be available; AOSP found that an MMS received from tmomail.net included a SMIL part that has no name, which made forwarding it fail forever, so any old name is jammed in.
            // Empty values count as missing (AOSP threw on an empty one).
            val name = part.name?.takeIf { it.isNotEmpty() } ?: part.filename?.takeIf { it.isNotEmpty() } ?: part.contentLocation?.takeIf { it.isNotEmpty() } ?: "smil.xml".toByteArray(Charsets.UTF_8)
            appendOctet(PduPart.P_DEP_NAME)
            appendTextString(name)

            // content-type parameter : charset
            val charset = part.charset
            if (charset != 0) {
                appendOctet(PduPart.P_CHARSET)
                appendIntegerValue(charset.toLong())
            }

            val contentTypeLength = contentTypeBegin.length
            stack.pop()
            appendValueLength(contentTypeLength.toLong())
            stack.copy()

            // content id
            val contentId = part.contentId
            if (contentId != null) {
                appendOctet(PduPart.P_CONTENT_ID)
                if ('<'.code.toByte() == contentId[0] && '>'.code.toByte() == contentId[contentId.size - 1]) {
                    appendQuotedString(contentId)
                } else {
                    appendQuotedString("<" + String(contentId, Charsets.UTF_8) + ">")
                }
            }

            // content-location, left out when empty
            val contentLocation = part.contentLocation
            if (contentLocation != null && contentLocation.isNotEmpty()) {
                appendOctet(PduPart.P_CONTENT_LOCATION)
                appendTextString(contentLocation)
            }

            // content
            val headerLength = attachment.length

            val data = part.data ?: readPartData(part) ?: return PDU_COMPOSE_CONTENT_ERROR
            arraycopy(data, 0, data.size)
            val dataLength = data.size

            if (dataLength != attachment.length - headerLength) throw RuntimeException("BUG: Length check failed")

            stack.pop()
            appendUintvarInteger(headerLength.toLong())
            appendUintvarInteger(dataLength.toLong())
            stack.copy()
        }

        return PDU_COMPOSE_SUCCESS
    }

    /** The data of a part that is not in memory, null when it can't be read (AOSP failed the same way when its content URI couldn't be opened or read). */
    private fun readPartData(part: PduPart): ByteArray? = try {
        partData.read(part)
    } catch (e: IOException) {
        null
    } catch (e: RuntimeException) {
        null
    }

    /** Record current message information. */
    private class LengthRecordNode(var currentMessage: ByteArrayOutputStream, var currentPosition: Int, val next: LengthRecordNode?)

    /** Mark current message position and stack size. */
    private inner class PositionMarker(
        /** Current position. */
        private val cPos: Int,
        /** Current stack size. */
        private val currentStackSize: Int,
    ) {
        val length: Int
            get() {
                // If this check fails, likely that you are finding the size of buffer that is deep in BufferStack: you can only find the length of the buffer that is on top.
                if (currentStackSize != stack.stackSize) throw RuntimeException("BUG: Invalid call to getLength()")
                return position - cPos
            }
    }

    /** This implementation can be OPTIMIZED to use only 2 buffers. This optimization involves changing BufferStack only... Its usage (interface) will not change. */
    private inner class BufferStack {
        private var stack: LengthRecordNode? = null

        private var toCopy: LengthRecordNode? = null

        var stackSize = 0

        /** Creates a new message buffer and pushes it into the stack. */
        fun newbuf() {
            // You can't create a new buff when toCopy != null, that is after calling pop() and before calling copy(). If you do, it is a bug.
            if (toCopy != null) throw RuntimeException("BUG: Invalid newbuf() before copy()")

            stack = LengthRecordNode(message, position, stack)

            stackSize++

            message = ByteArrayOutputStream()
            position = 0
        }

        /** Pops the message before and records the current message in the stack. */
        fun pop() {
            val currentMessage = message
            val currentPosition = position

            val top = stack!!
            message = top.currentMessage
            position = top.currentPosition

            // Re using the top element of the stack to avoid memory allocation
            toCopy = top

            stack = top.next
            stackSize--

            top.currentMessage = currentMessage
            top.currentPosition = currentPosition
        }

        /** Appends the current message to the message before. */
        fun copy() {
            val node = toCopy!!
            arraycopy(node.currentMessage.toByteArray(), 0, node.currentPosition)

            toCopy = null
        }

        /** Marks the current message position. */
        fun mark(): PositionMarker = PositionMarker(position, stackSize)
    }

    internal companion object {
        // Address type.
        private const val PDU_PHONE_NUMBER_ADDRESS_TYPE = 1
        private const val PDU_EMAIL_ADDRESS_TYPE = 2
        private const val PDU_IPV4_ADDRESS_TYPE = 3
        private const val PDU_IPV6_ADDRESS_TYPE = 4
        private const val PDU_UNKNOWN_ADDRESS_TYPE = 5

        // Address regular expression string.
        private val REGEXP_PHONE_NUMBER_ADDRESS_TYPE = Regex("\\+?[0-9|\\.|\\-]+")
        private val REGEXP_EMAIL_ADDRESS_TYPE = Regex("[a-zA-Z| ]*\\<{0,1}[a-zA-Z| ]+@{1}[a-zA-Z| ]+\\.{1}[a-zA-Z| ]+\\>{0,1}")
        private val REGEXP_IPV6_ADDRESS_TYPE = Regex("[a-fA-F]{4}\\:{1}[a-fA-F0-9]{4}\\:{1}[a-fA-F0-9]{4}\\:{1}[a-fA-F0-9]{4}\\:{1}[a-fA-F0-9]{4}\\:{1}[a-fA-F0-9]{4}\\:{1}[a-fA-F0-9]{4}\\:{1}[a-fA-F0-9]{4}")
        private val REGEXP_IPV4_ADDRESS_TYPE = Regex("[0-9]{1,3}\\.{1}[0-9]{1,3}\\.{1}[0-9]{1,3}\\.{1}[0-9]{1,3}")

        // The postfix strings of address.
        private const val STRING_PHONE_NUMBER_ADDRESS_TYPE = "/TYPE=PLMN"
        private const val STRING_IPV4_ADDRESS_TYPE = "/TYPE=IPV4"
        private const val STRING_IPV6_ADDRESS_TYPE = "/TYPE=IPV6"

        // Error values.
        private const val PDU_COMPOSE_SUCCESS = 0
        private const val PDU_COMPOSE_CONTENT_ERROR = 1
        private const val PDU_COMPOSE_FIELD_NOT_SET = 2
        private const val PDU_COMPOSE_FIELD_NOT_SUPPORTED = 3

        // WAP values defined in WSP spec.
        private const val QUOTED_STRING_FLAG = 34
        private const val END_STRING_FLAG = 0
        private const val LENGTH_QUOTE = 31
        private const val TEXT_MAX = 127
        private const val SHORT_INTEGER_MAX = 127
        private const val LONG_INTEGER_LENGTH_MAX = 8

        /** Map of all content types to their well-known codes. */
        private val CONTENT_TYPE_MAP: Map<String, Int> = PduContentTypes.contentTypes.withIndex().associate { (index, type) -> type to index }

        /**
         * The kind of an address (without its "/TYPE=..." suffix). From OMA-TS-MMS-ENC-V1_3-20050927-C.pdf, section 8: address = ( e-mail / device-address / alphanum-shortcode / num-shortcode); e-mail = mailbox (as section 3.4 of [RFC2822], excluding the obsolete "obs-" definitions); device-address = ( global-phone-number "/TYPE=PLMN" ) / ( ipv4 "/TYPE=IPv4" ) / ( ipv6 "/TYPE=IPv6" ) / ( escaped-value "/TYPE=" address-type ); global-phone-number = ["+"] 1*( DIGIT / written-sep ); written-sep = ("-"/"."); ipv4 = 1*3DIGIT 3( "." 1*3DIGIT ); ipv6 = 4HEXDIG 7( ":" 4HEXDIG ).
         */
        fun checkAddressType(address: String?): Int = when {
            address == null -> PDU_UNKNOWN_ADDRESS_TYPE
            // Ipv4 address.
            REGEXP_IPV4_ADDRESS_TYPE.matches(address) -> PDU_IPV4_ADDRESS_TYPE
            // Phone number.
            REGEXP_PHONE_NUMBER_ADDRESS_TYPE.matches(address) -> PDU_PHONE_NUMBER_ADDRESS_TYPE
            // Email address.
            REGEXP_EMAIL_ADDRESS_TYPE.matches(address) -> PDU_EMAIL_ADDRESS_TYPE
            // Ipv6 address.
            REGEXP_IPV6_ADDRESS_TYPE.matches(address) -> PDU_IPV6_ADDRESS_TYPE
            // Unknown address.
            else -> PDU_UNKNOWN_ADDRESS_TYPE
        }
    }
}
