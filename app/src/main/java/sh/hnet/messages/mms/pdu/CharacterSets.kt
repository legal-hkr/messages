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

import java.nio.charset.Charset
import java.nio.charset.IllegalCharsetNameException
import java.nio.charset.UnsupportedCharsetException

/**
 * The character sets an MMS names by IANA MIBenum number (WAP-230-WSP, Character Set Assignments), with their MIME names and the Java charsets behind them.
 */
object CharacterSets {
    // IANA assigned MIB enum numbers. From wap-230-wsp-20010705-a.pdf: Any-charset = <Octet 128>, equivalent to the special RFC2616 charset value "*". Link to all the charsets: http://www.iana.org/assignments/character-sets/character-sets.xhtml
    const val ANY_CHARSET = 0x00
    const val US_ASCII = 0x03
    const val ISO_8859_1 = 0x04
    const val ISO_8859_2 = 0x05
    const val ISO_8859_3 = 0x06
    const val ISO_8859_4 = 0x07
    const val ISO_8859_5 = 0x08
    const val ISO_8859_6 = 0x09
    const val ISO_8859_7 = 0x0A
    const val ISO_8859_8 = 0x0B
    const val ISO_8859_9 = 0x0C
    const val SHIFT_JIS = 0x11
    const val EUC_JP = 0x12
    const val EUC_KR = 0x26
    const val ISO_2022_JP = 0x27
    const val ISO_2022_JP_2 = 0x28
    const val UTF_8 = 0x6A
    const val GBK = 0x71
    const val GB18030 = 0x72
    const val GB2312 = 0x07E9
    const val BIG5 = 0x07EA
    const val UCS2 = 0x03E8
    const val UTF_16 = 0x03F7
    // Not in AOSP's table: the UTF-16 variants a UCS-2/UTF-16 text may be named by.
    const val UTF_16BE = 0x03F5
    const val UTF_16LE = 0x03F6
    const val HZ_GB_2312 = 0x0825

    /** If the encoding of given data is unsupported, use UTF_8 to decode it. */
    const val DEFAULT_CHARSET = UTF_8

    // The Well-known-charset Mime name.
    const val MIMENAME_ANY_CHARSET = "*"
    const val MIMENAME_US_ASCII = "us-ascii"
    const val MIMENAME_ISO_8859_1 = "iso-8859-1"
    const val MIMENAME_ISO_8859_2 = "iso-8859-2"
    const val MIMENAME_ISO_8859_3 = "iso-8859-3"
    const val MIMENAME_ISO_8859_4 = "iso-8859-4"
    const val MIMENAME_ISO_8859_5 = "iso-8859-5"
    const val MIMENAME_ISO_8859_6 = "iso-8859-6"
    const val MIMENAME_ISO_8859_7 = "iso-8859-7"
    const val MIMENAME_ISO_8859_8 = "iso-8859-8"
    const val MIMENAME_ISO_8859_9 = "iso-8859-9"
    const val MIMENAME_SHIFT_JIS = "shift_JIS"
    const val MIMENAME_EUC_JP = "euc-jp"
    const val MIMENAME_EUC_KR = "euc-kr"
    const val MIMENAME_ISO_2022_JP = "iso-2022-jp"
    const val MIMENAME_ISO_2022_JP_2 = "iso-2022-jp-2"
    const val MIMENAME_UTF_8 = "utf-8"
    const val MIMENAME_GBK = "gbk"
    const val MIMENAME_GB18030 = "gb18030"
    const val MIMENAME_GB2312 = "gb2312"
    const val MIMENAME_BIG5 = "big5"
    const val MIMENAME_UCS2 = "iso-10646-ucs-2"
    const val MIMENAME_UTF_16 = "utf-16"
    const val MIMENAME_UTF_16BE = "utf-16be"
    const val MIMENAME_UTF_16LE = "utf-16le"
    const val MIMENAME_HZ_GB_2312 = "hz-gb-2312"

    const val DEFAULT_CHARSET_NAME = MIMENAME_UTF_8

    // MIB enum numbers and the names of their character sets, in pairs.
    private val MIBENUM_TO_NAME_MAP: Map<Int, String> = linkedMapOf(
        ANY_CHARSET to MIMENAME_ANY_CHARSET,
        US_ASCII to MIMENAME_US_ASCII,
        ISO_8859_1 to MIMENAME_ISO_8859_1,
        ISO_8859_2 to MIMENAME_ISO_8859_2,
        ISO_8859_3 to MIMENAME_ISO_8859_3,
        ISO_8859_4 to MIMENAME_ISO_8859_4,
        ISO_8859_5 to MIMENAME_ISO_8859_5,
        ISO_8859_6 to MIMENAME_ISO_8859_6,
        ISO_8859_7 to MIMENAME_ISO_8859_7,
        ISO_8859_8 to MIMENAME_ISO_8859_8,
        ISO_8859_9 to MIMENAME_ISO_8859_9,
        SHIFT_JIS to MIMENAME_SHIFT_JIS,
        EUC_JP to MIMENAME_EUC_JP,
        EUC_KR to MIMENAME_EUC_KR,
        ISO_2022_JP to MIMENAME_ISO_2022_JP,
        ISO_2022_JP_2 to MIMENAME_ISO_2022_JP_2,
        UTF_8 to MIMENAME_UTF_8,
        GBK to MIMENAME_GBK,
        GB18030 to MIMENAME_GB18030,
        GB2312 to MIMENAME_GB2312,
        BIG5 to MIMENAME_BIG5,
        UCS2 to MIMENAME_UCS2,
        UTF_16 to MIMENAME_UTF_16,
        UTF_16BE to MIMENAME_UTF_16BE,
        UTF_16LE to MIMENAME_UTF_16LE,
        HZ_GB_2312 to MIMENAME_HZ_GB_2312,
    )

    // The same pairs the other way round; the lookup is case-sensitive, as in AOSP.
    private val NAME_TO_MIBENUM_MAP: Map<String, Int> = MIBENUM_TO_NAME_MAP.entries.associate { (mib, name) -> name to mib }

    /** Maps an MIBEnum number to the name of the charset which this number is assigned to by IANA; null when the number is not one of the well-known ones (AOSP throws `UnsupportedEncodingException` there). */
    fun getMimeName(mibEnumValue: Int): String? = MIBENUM_TO_NAME_MAP[mibEnumValue]

    /** Maps a well-known charset name (exactly as listed, lower case) to its assigned MIBEnum number; null when unknown (AOSP throws `UnsupportedEncodingException` there). */
    fun getMibEnumValue(mimeName: String): Int? = NAME_TO_MIBENUM_MAP[mimeName]

    /** The Java charset of an MIBEnum number, or null when the number is not well known or the runtime doesn't support its charset (as `new String(bytes, name)` failing with `UnsupportedEncodingException`). UCS-2 falls back to UTF-16BE, which it is a subset of. */
    fun getCharset(mibEnumValue: Int): Charset? = getMimeName(mibEnumValue)?.let(::charsetForName) ?: if (mibEnumValue == UCS2) Charsets.UTF_16BE else null

    /** The Java charset of a name, or null when the name is illegal ("*") or the runtime doesn't support it. */
    internal fun charsetForName(name: String): Charset? = try {
        Charset.forName(name)
    } catch (e: IllegalCharsetNameException) {
        null
    } catch (e: UnsupportedCharsetException) {
        null
    }
}
