package com.example.crypto

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Lightweight ASN.1 DER encoder used to construct standards-compliant X.509 v3
 * certificates and PKCS#7 / CMS SignedData blocks for APK v1 (JAR) signing.
 */
object DerEncoder {

    fun sequence(vararg items: ByteArray): ByteArray = wrap(0x30, concat(*items))

    fun set(vararg items: ByteArray): ByteArray = wrap(0x31, concat(*items))

    fun explicitTag(tagNumber: Int, content: ByteArray): ByteArray =
        wrap(0xA0 or (tagNumber and 0x1F), content)

    fun implicitTag(tagNumber: Int, constructed: Boolean, content: ByteArray): ByteArray {
        val tag = (0x80 or (if (constructed) 0x20 else 0x00) or (tagNumber and 0x1F))
        return wrap(tag, content)
    }

    fun integer(value: Int): ByteArray = integer(BigInteger.valueOf(value.toLong()))

    fun integer(value: BigInteger): ByteArray = wrap(0x02, value.toByteArray())

    fun bitString(bytes: ByteArray): ByteArray {
        val payload = ByteArray(bytes.size + 1)
        payload[0] = 0x00 // 0 unused bits
        System.arraycopy(bytes, 0, payload, 1, bytes.size)
        return wrap(0x03, payload)
    }

    fun octetString(bytes: ByteArray): ByteArray = wrap(0x04, bytes)

    fun nullValue(): ByteArray = byteArrayOf(0x05, 0x00)

    fun oid(oidString: String): ByteArray {
        val parts = oidString.split(".").map { it.toInt() }
        require(parts.size >= 2) { "Invalid OID: $oidString" }
        val out = ByteArrayOutputStream()
        out.write(parts[0] * 40 + parts[1])
        for (i in 2 until parts.size) {
            encodeBase128(parts[i], out)
        }
        return wrap(0x06, out.toByteArray())
    }

    fun utf8String(text: String): ByteArray =
        wrap(0x0C, text.toByteArray(StandardCharsets.UTF_8))

    fun printableString(text: String): ByteArray =
        wrap(0x13, text.toByteArray(StandardCharsets.US_ASCII))

    fun utcTime(date: Date): ByteArray {
        val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return wrap(0x17, fmt.format(date).toByteArray(StandardCharsets.US_ASCII))
    }

    fun generalizedTime(date: Date): ByteArray {
        val fmt = SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return wrap(0x18, fmt.format(date).toByteArray(StandardCharsets.US_ASCII))
    }

    fun x509Time(date: Date): ByteArray {
        val yearFmt = SimpleDateFormat("yyyy", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val year = yearFmt.format(date).toInt()
        return if (year in 1950..2049) utcTime(date) else generalizedTime(date)
    }

    fun algorithmIdentifier(oidString: String, includeNullParam: Boolean = true): ByteArray {
        return if (includeNullParam) {
            sequence(oid(oidString), nullValue())
        } else {
            sequence(oid(oidString))
        }
    }

    fun rdnSequence(attributes: List<Pair<String, String>>): ByteArray {
        val rdns = attributes.map { (oidStr, value) ->
            set(sequence(oid(oidStr), utf8String(value)))
        }.toTypedArray()
        return sequence(*rdns)
    }

    fun concat(vararg arrays: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        for (arr in arrays) {
            out.write(arr)
        }
        return out.toByteArray()
    }

    private fun wrap(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        writeLength(content.size, out)
        out.write(content)
        return out.toByteArray()
    }

    private fun writeLength(length: Int, out: ByteArrayOutputStream) {
        if (length < 128) {
            out.write(length)
        } else {
            val bytes = mutableListOf<Byte>()
            var temp = length
            while (temp > 0) {
                bytes.add(0, (temp and 0xFF).toByte())
                temp = temp ushr 8
            }
            out.write(0x80 or bytes.size)
            for (b in bytes) {
                out.write(b.toInt() and 0xFF)
            }
        }
    }

    private fun encodeBase128(value: Int, out: ByteArrayOutputStream) {
        if (value == 0) {
            out.write(0)
            return
        }
        val stack = mutableListOf<Int>()
        var v = value
        while (v > 0) {
            stack.add(0, v and 0x7F)
            v = v ushr 7
        }
        for (i in stack.indices) {
            val b = if (i < stack.lastIndex) stack[i] or 0x80 else stack[i]
            out.write(b)
        }
    }
}
