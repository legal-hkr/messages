package sh.hnet.messages.mms.pdu

import java.io.ByteArrayOutputStream

/** Builds a byte array from octets (Int), UTF-8 strings (String, without End-of-string) and byte arrays, so test PDUs read as their byte groups. */
internal fun bytes(vararg parts: Any): ByteArray {
    val out = ByteArrayOutputStream()
    for (part in parts) {
        when (part) {
            is Int -> {
                require(part in 0..255) { "not an octet: $part" }
                out.write(part)
            }
            is String -> out.write(part.toByteArray(Charsets.UTF_8))
            is ByteArray -> out.write(part)
            else -> throw IllegalArgumentException("unsupported part: $part")
        }
    }
    return out.toByteArray()
}

/** A Text-string: the UTF-8 text and End-of-string (0x00). */
internal fun text(value: String): ByteArray = bytes(value, 0)

/** A Short-length Value-length (0-30) followed by its value. */
internal fun withLength(vararg parts: Any): ByteArray {
    val value = bytes(*parts)
    require(value.size <= 30) { "needs Length-quote: ${value.size}" }
    return bytes(value.size, value)
}

/** A Uintvar-integer: 7 bits per octet, most significant first, the continue bit on all but the last. */
internal fun uintvar(value: Int): ByteArray {
    val groups = ArrayList<Int>()
    var rest = value
    do {
        groups.add(0, rest and 0x7F)
        rest = rest ushr 7
    } while (rest != 0)
    return ByteArray(groups.size) { i -> (if (i < groups.size - 1) groups[i] or 0x80 else groups[i]).toByte() }
}

/** One WSP multipart entry: header length, data length, then the content type with the part headers, then the data. */
internal fun multipartEntry(contentTypeAndHeaders: ByteArray, data: ByteArray): ByteArray = bytes(uintvar(contentTypeAndHeaders.size), uintvar(data.size), contentTypeAndHeaders, data)

internal fun ByteArray.utf8(): String = String(this, Charsets.UTF_8)
