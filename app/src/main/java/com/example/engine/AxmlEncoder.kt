package com.example.engine

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Generates a valid Android Binary XML (AXML) AndroidManifest.xml and inspects
 * existing binary or text manifests to extract package metadata.
 */
object AxmlEncoder {

    private const val RES_STRING_POOL_TYPE = 0x0001
    private const val RES_XML_TYPE = 0x0003
    private const val RES_XML_FIRST_CHUNK_TYPE = 0x0100
    private const val RES_XML_END_NAMESPACE_TYPE = 0x0101
    private const val RES_XML_START_ELEMENT_TYPE = 0x0102
    private const val RES_XML_END_ELEMENT_TYPE = 0x0103
    private const val RES_XML_RESOURCE_MAP_TYPE = 0x0180

    private const val TYPE_STRING = 0x03
    private const val TYPE_INT_DEC = 0x10

    fun isBinaryAxml(bytes: ByteArray): Boolean {
        if (bytes.size < 8) return false
        val type = (bytes[0].toInt() and 0xFF) or ((bytes[1].toInt() and 0xFF) shl 8)
        return type == RES_XML_TYPE
    }

    fun extractPackageFromTextManifest(xmlText: String): Pair<String?, String?> {
        val pkgRegex = Regex("""package\s*=\s*["']([^"']+)["']""")
        val labelRegex = Regex("""android:label\s*=\s*["']([^"'@][^"']*)["']""")
        val pkg = pkgRegex.find(xmlText)?.groupValues?.getOrNull(1)
        val label = labelRegex.find(xmlText)?.groupValues?.getOrNull(1)
        return pkg to label
    }

    fun extractStringsHeuristicFromAxml(bytes: ByteArray): String? {
        // Heuristic scan of UTF-16LE / UTF-8 package-like identifier in binary AXML
        if (!isBinaryAxml(bytes) || bytes.size < 36) return null
        val textUtf16 = try {
            String(bytes, StandardCharsets.UTF_16LE)
        } catch (_: Exception) {
            ""
        }
        val pkgCandidate = Regex("""[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*){1,6}""")
            .findAll(textUtf16)
            .map { it.value }
            .firstOrNull { !it.startsWith("schemas.android") && !it.startsWith("android.intent") && !it.startsWith("android.permission") }
        if (pkgCandidate != null) return pkgCandidate

        val textUtf8 = String(bytes, StandardCharsets.UTF_8)
        return Regex("""[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*){1,6}""")
            .findAll(textUtf8)
            .map { it.value }
            .firstOrNull { !it.startsWith("schemas.android") && !it.startsWith("android.intent") && !it.startsWith("android.permission") }
    }

    fun encodeManifest(
        packageName: String,
        appLabel: String,
        versionName: String,
        versionCode: Int,
        minSdk: Int = 24,
        targetSdk: Int = 35
    ): ByteArray {
        val cleanPkg = packageName.ifBlank { "com.herabarman.zipapp" }
        val cleanLabel = appLabel.ifBlank { "ZipApp" }
        val cleanVerName = versionName.ifBlank { "1.0.0" }

        // First 5 strings map 1:1 to Android R.attr resource IDs
        val strings = mutableListOf(
            "versionCode",      // 0 -> 0x0101021b
            "versionName",      // 1 -> 0x0101021c
            "minSdkVersion",    // 2 -> 0x0101020c
            "targetSdkVersion", // 3 -> 0x01010270
            "label",            // 4 -> 0x01010001
            "android",          // 5
            "http://schemas.android.com/apk/res/android", // 6
            "manifest",         // 7
            "package",          // 8
            cleanPkg,           // 9
            cleanVerName,       // 10
            "uses-sdk",         // 11
            "application",      // 12
            cleanLabel          // 13
        )

        val resourceIds = intArrayOf(
            0x0101021b,
            0x0101021c,
            0x0101020c,
            0x01010270,
            0x01010001
        )

        val stringPoolChunk = buildStringPoolChunk(strings)
        val resourceMapChunk = buildResourceMapChunk(resourceIds)

        val body = ByteArrayOutputStream()
        body.write(stringPoolChunk)
        body.write(resourceMapChunk)

        // Start Namespace: xmlns:android="http://schemas.android.com/apk/res/android"
        body.write(buildNamespaceChunk(RES_XML_FIRST_CHUNK_TYPE, line = 2, prefixIdx = 5, uriIdx = 6))

        // <manifest package="..." android:versionCode="..." android:versionName="...">
        body.write(
            buildStartElementChunk(
                line = 2,
                nsIdx = -1,
                nameIdx = 7,
                attrs = listOf(
                    AttrSpec(nsIdx = -1, nameIdx = 8, rawValIdx = 9, valueType = TYPE_STRING, data = 9),
                    AttrSpec(nsIdx = 6, nameIdx = 0, rawValIdx = -1, valueType = TYPE_INT_DEC, data = versionCode),
                    AttrSpec(nsIdx = 6, nameIdx = 1, rawValIdx = 10, valueType = TYPE_STRING, data = 10)
                )
            )
        )

        // <uses-sdk android:minSdkVersion="24" android:targetSdkVersion="35" />
        body.write(
            buildStartElementChunk(
                line = 5,
                nsIdx = -1,
                nameIdx = 11,
                attrs = listOf(
                    AttrSpec(nsIdx = 6, nameIdx = 2, rawValIdx = -1, valueType = TYPE_INT_DEC, data = minSdk),
                    AttrSpec(nsIdx = 6, nameIdx = 3, rawValIdx = -1, valueType = TYPE_INT_DEC, data = targetSdk)
                )
            )
        )
        body.write(buildEndElementChunk(line = 5, nsIdx = -1, nameIdx = 11))

        // <application android:label="..." />
        body.write(
            buildStartElementChunk(
                line = 7,
                nsIdx = -1,
                nameIdx = 12,
                attrs = listOf(
                    AttrSpec(nsIdx = 6, nameIdx = 4, rawValIdx = 13, valueType = TYPE_STRING, data = 13)
                )
            )
        )
        body.write(buildEndElementChunk(line = 7, nsIdx = -1, nameIdx = 12))

        // </manifest>
        body.write(buildEndElementChunk(line = 9, nsIdx = -1, nameIdx = 7))

        // End Namespace
        body.write(buildNamespaceChunk(RES_XML_END_NAMESPACE_TYPE, line = 9, prefixIdx = 5, uriIdx = 6))

        val bodyBytes = body.toByteArray()
        val totalSize = 8 + bodyBytes.size
        val root = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
        root.putShort(RES_XML_TYPE.toShort())
        root.putShort(8.toShort())
        root.putInt(totalSize)
        root.put(bodyBytes)
        return root.array()
    }

    private data class AttrSpec(
        val nsIdx: Int,
        val nameIdx: Int,
        val rawValIdx: Int,
        val valueType: Int,
        val data: Int
    )

    private fun buildStringPoolChunk(strings: List<String>): ByteArray {
        val offsets = IntArray(strings.size)
        val stringsBuf = ByteArrayOutputStream()
        for (i in strings.indices) {
            offsets[i] = stringsBuf.size()
            val s = strings[i]
            val charLen = s.length
            // UTF-16LE length prefix (2 bytes) + chars + 2-byte null terminator
            stringsBuf.write(charLen and 0xFF)
            stringsBuf.write((charLen ushr 8) and 0xFF)
            stringsBuf.write(s.toByteArray(StandardCharsets.UTF_16LE))
            stringsBuf.write(0)
            stringsBuf.write(0)
        }
        while (stringsBuf.size() % 4 != 0) {
            stringsBuf.write(0)
        }
        val stringsBytes = stringsBuf.toByteArray()
        val headerSize = 28
        val stringsStart = headerSize + strings.size * 4
        val chunkSize = stringsStart + stringsBytes.size

        val buf = ByteBuffer.allocate(chunkSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(RES_STRING_POOL_TYPE.toShort())
        buf.putShort(headerSize.toShort())
        buf.putInt(chunkSize)
        buf.putInt(strings.size) // stringCount
        buf.putInt(0)            // styleCount
        buf.putInt(0)            // flags (0 = UTF-16)
        buf.putInt(stringsStart) // stringsStart
        buf.putInt(0)            // stylesStart
        for (off in offsets) {
            buf.putInt(off)
        }
        buf.put(stringsBytes)
        return buf.array()
    }

    private fun buildResourceMapChunk(ids: IntArray): ByteArray {
        val chunkSize = 8 + ids.size * 4
        val buf = ByteBuffer.allocate(chunkSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(RES_XML_RESOURCE_MAP_TYPE.toShort())
        buf.putShort(8.toShort())
        buf.putInt(chunkSize)
        for (id in ids) {
            buf.putInt(id)
        }
        return buf.array()
    }

    private fun buildNamespaceChunk(type: Int, line: Int, prefixIdx: Int, uriIdx: Int): ByteArray {
        val buf = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(type.toShort())
        buf.putShort(16.toShort())
        buf.putInt(24)
        buf.putInt(line)
        buf.putInt(-1) // comment
        buf.putInt(prefixIdx)
        buf.putInt(uriIdx)
        return buf.array()
    }

    private fun buildStartElementChunk(
        line: Int,
        nsIdx: Int,
        nameIdx: Int,
        attrs: List<AttrSpec>
    ): ByteArray {
        val chunkSize = 36 + attrs.size * 20
        val buf = ByteBuffer.allocate(chunkSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(RES_XML_START_ELEMENT_TYPE.toShort())
        buf.putShort(16.toShort())
        buf.putInt(chunkSize)
        buf.putInt(line)
        buf.putInt(-1) // comment
        buf.putInt(nsIdx)
        buf.putInt(nameIdx)
        buf.putShort(20.toShort()) // attributeStart
        buf.putShort(20.toShort()) // attributeSize
        buf.putShort(attrs.size.toShort())
        buf.putShort(0) // idIndex
        buf.putShort(0) // classIndex
        buf.putShort(0) // styleIndex
        for (attr in attrs) {
            buf.putInt(attr.nsIdx)
            buf.putInt(attr.nameIdx)
            buf.putInt(attr.rawValIdx)
            buf.putShort(8.toShort()) // Res_value size
            buf.put(0.toByte())       // res0
            buf.put(attr.valueType.toByte())
            buf.putInt(attr.data)
        }
        return buf.array()
    }

    private fun buildEndElementChunk(line: Int, nsIdx: Int, nameIdx: Int): ByteArray {
        val buf = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(RES_XML_END_ELEMENT_TYPE.toShort())
        buf.putShort(16.toShort())
        buf.putInt(24)
        buf.putInt(line)
        buf.putInt(-1)
        buf.putInt(nsIdx)
        buf.putInt(nameIdx)
        return buf.array()
    }
}
