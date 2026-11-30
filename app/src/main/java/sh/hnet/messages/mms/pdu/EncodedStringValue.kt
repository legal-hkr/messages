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

import java.util.regex.Pattern

/**
 * An MMS Encoded-string-value: Text-string | Value-length Char-set Text-string. Holds the raw bytes and the MIBenum charset they are in; [string] decodes them.
 *
 * Where AOSP called `new String(bytes)` or `getBytes()` with the platform default, this port names UTF-8, which is Android's default.
 */
class EncodedStringValue(characterSet: Int, data: ByteArray) {
    /** The Char-set value (an IANA MIBenum number). */
    var characterSet: Int = characterSet

    /** The Text-string value. */
    private var data: ByteArray = data.copyOf()

    /** A value in the default charset (UTF-8). */
    constructor(data: ByteArray) : this(CharacterSets.DEFAULT_CHARSET, data)

    /** A value in the default charset (UTF-8), encoded from [data]. */
    constructor(data: String) : this(CharacterSets.DEFAULT_CHARSET, data)

    /** A value in [charset], encoded from [data]; when the runtime can't encode in that charset, the bytes are UTF-8 (the charset number stays). */
    constructor(charset: Int, data: String) : this(charset, data.toByteArray(CharacterSets.getCharset(charset) ?: Charsets.UTF_8))

    /** The Text-string value: a copy on reading, copied on setting. */
    var textString: ByteArray
        get() = data.copyOf()
        set(value) {
            data = value.copyOf()
        }

    /**
     * The value as a string. If the encoding of the EncodedStringValue is unsupported, it is treated as iso-8859-1; the any-charset value as UTF-8 (Android's default).
     */
    val string: String
        get() = if (characterSet == CharacterSets.ANY_CHARSET) {
            String(data, Charsets.UTF_8)
        } else {
            String(data, CharacterSets.getCharset(characterSet) ?: Charsets.ISO_8859_1)
        }

    /** Appends [textString] to the Text-string. */
    fun appendTextString(textString: ByteArray) {
        data += textString
    }

    /**
     * Splits this encoded string around matches of the given regular expression (Java's `String.split` rules: trailing empty strings dropped). As in AOSP, each piece is encoded in UTF-8 whatever the charset, and keeps this value's charset number.
     */
    fun split(pattern: String): List<EncodedStringValue> = Pattern.compile(pattern).split(string).map { EncodedStringValue(characterSet, it.toByteArray(Charsets.UTF_8)) }

    companion object {
        /** Extracts the values of a ";"-separated string, skipping empty ones; null when there are none. */
        fun extract(src: String): List<EncodedStringValue>? = src.split(";").filter { it.isNotEmpty() }.map { EncodedStringValue(it) }.ifEmpty { null }

        /** Concatenates values into a single ";"-separated string. */
        fun concat(addr: List<EncodedStringValue>): String = addr.joinToString(";") { it.string }

        /** A copy of [value], or null for null. */
        fun copy(value: EncodedStringValue?): EncodedStringValue? = value?.let { EncodedStringValue(it.characterSet, it.data) }

        /** The strings as values in the default charset; null when there are none. */
        fun encodeStrings(array: List<String>): List<EncodedStringValue>? = array.map { EncodedStringValue(it) }.ifEmpty { null }
    }
}
