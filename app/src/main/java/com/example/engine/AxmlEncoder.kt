package com.example.engine

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Generates a valid Android Binary XML (AXML) AndroidManifest.xml with
 * launchable Activity, INTERNET permission, resource references, and extracts
 * metadata from existing binary or text manifests.
 */
object AxmlEncoder {

    private const val RES_STRING_POOL_TYPE = 0x0001
    private const val RES_XML_TYPE = 0x0003
    private const val RES_XML_FIRST_CHUNK_TYPE = 0x0100
    private const val RES_XML_END_NAMESPACE_TYPE = 0x0101
    private const val RES_XML_START_ELEMENT_TYPE = 0x0102
    private const val RES_XML_END_ELEMENT_TYPE = 0x0103
    private const val RES_XML_RESOURCE_MAP_TYPE = 0x0180

    private const val TYPE_REFERENCE = 0x01
    private const val TYPE_STRING = 0x03
    private const val TYPE_INT_DEC = 0x10
    private const val TYPE_INT_HEX = 0x11
    private const val TYPE_INT_BOOLEAN = 0x12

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
        if (!isBinaryAxml(bytes) || bytes.size < 36) return null
        val textUtf16 = try {
            String(bytes, StandardCharsets.UTF_16LE)
        } catch (_: Exception) {
            ""
        }
        val pkgCandidate = Regex("""[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*){1,6}""")
            .findAll(textUtf16)
            .map { it.value }
            .firstOrNull { !it.startsWith("schemas.android") && !it.startsWith("android.intent") && !it.startsWith("android.permission") && !it.startsWith("com.zipbuilder.shell") }
        if (pkgCandidate != null) return pkgCandidate

        val textUtf8 = String(bytes, StandardCharsets.UTF_8)
        return Regex("""[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*){1,6}""")
            .findAll(textUtf8)
            .map { it.value }
            .firstOrNull { !it.startsWith("schemas.android") && !it.startsWith("android.intent") && !it.startsWith("android.permission") && !it.startsWith("com.zipbuilder.shell") }
    }

    fun encodeManifest(
        packageName: String,
        appLabel: String,
        versionName: String,
        versionCode: Int,
        minSdk: Int = 24,
        targetSdk: Int = 35,
        activityClassName: String = "com.zipbuilder.shell.MainActivity",
        useResourceRefs: Boolean = true
    ): ByteArray {
        val cleanPkg = packageName.ifBlank { "com.herabarman.zipapp" }
        val cleanLabel = appLabel.ifBlank { "ZipApp" }
        val cleanVerName = versionName.ifBlank { "1.0.0" }

        // First 11 strings map 1:1 to Android R.attr resource IDs
        val strings = mutableListOf(
            "label",                 // 0  -> 0x01010001
            "icon",                  // 1  -> 0x01010002
            "name",                  // 2  -> 0x01010003
            "exported",              // 3  -> 0x01010010
            "configChanges",         // 4  -> 0x0101001f
            "minSdkVersion",         // 5  -> 0x0101020c
            "versionCode",           // 6  -> 0x0101021b
            "versionName",           // 7  -> 0x0101021c
            "targetSdkVersion",      // 8  -> 0x01010270
            "usesCleartextTraffic",  // 9  -> 0x010104ec
            "compileSdkVersion",     // 10 -> 0x01010572
            "android",               // 11
            "http://schemas.android.com/apk/res/android", // 12
            "manifest",              // 13
            "package",               // 14
            cleanPkg,                // 15
            cleanVerName,            // 16
            "uses-sdk",              // 17
            "uses-permission",       // 18
            "android.permission.INTERNET", // 19
            "application",           // 20
            cleanLabel,              // 21
            "activity",              // 22
            activityClassName,       // 23
            "intent-filter",         // 24
            "action",                // 25
            "android.intent.action.MAIN", // 26
            "category",              // 27
            "android.intent.category.LAUNCHER" // 28
        )

        val resourceIds = intArrayOf(
            0x01010001,
            0x01010002,
            0x01010003,
            0x01010010,
            0x0101001f,
            0x0101020c,
            0x0101021b,
            0x0101021c,
            0x01010270,
            0x010104ec,
            0x01010572
        )

        val stringPoolChunk = buildStringPoolChunk(strings)
        val resourceMapChunk = buildResourceMapChunk(resourceIds)

        val body = ByteArrayOutputStream()
        body.write(stringPoolChunk)
        body.write(resourceMapChunk)

        val nsUriIdx = 12
        body.write(buildNamespaceChunk(RES_XML_FIRST_CHUNK_TYPE, line = 2, prefixIdx = 11, uriIdx = nsUriIdx))

        // <manifest package="..." android:versionCode="..." android:versionName="..." android:compileSdkVersion="35">
        body.write(
            buildStartElementChunk(
                line = 2,
                nsIdx = -1,
                nameIdx = 13,
                attrs = listOf(
                    AttrSpec(nsIdx = -1, nameIdx = 14, rawValIdx = 15, valueType = TYPE_STRING, data = 15),
                    AttrSpec(nsIdx = nsUriIdx, nameIdx = 6, rawValIdx = -1, valueType = TYPE_INT_DEC, data = versionCode),
                    AttrSpec(nsIdx = nsUriIdx, nameIdx = 7, rawValIdx = 16, valueType = TYPE_STRING, data = 16),
                    AttrSpec(nsIdx = nsUriIdx, nameIdx = 10, rawValIdx = -1, valueType = TYPE_INT_DEC, data = targetSdk)
                )
            )
        )

        // <uses-sdk android:minSdkVersion="24" android:targetSdkVersion="35" />
        body.write(
            buildStartElementChunk(
                line = 4,
                nsIdx = -1,
                nameIdx = 17,
                attrs = listOf(
                    AttrSpec(nsIdx = nsUriIdx, nameIdx = 5, rawValIdx = -1, valueType = TYPE_INT_DEC, data = minSdk),
                    AttrSpec(nsIdx = nsUriIdx, nameIdx = 8, rawValIdx = -1, valueType = TYPE_INT_DEC, data = targetSdk)
                )
            )
        )
        body.write(buildEndElementChunk(line = 4, nsIdx = -1, nameIdx = 17))

        // <uses-permission android:name="android.permission.INTERNET" />
        body.write(
            buildStartElementChunk(
                line = 5,
                nsIdx = -1,
                nameIdx = 18,
                attrs = listOf(
                    AttrSpec(nsIdx = nsUriIdx, nameIdx = 2, rawValIdx = 19, valueType = TYPE_STRING, data = 19)
                )
            )
        )
        body.write(buildEndElementChunk(line = 5, nsIdx = -1, nameIdx = 18))

        // <application android:label="..." android:icon="..." android:usesCleartextTraffic="true">
        val appAttrs = mutableListOf<AttrSpec>()
        if (useResourceRefs) {
            appAttrs.add(AttrSpec(nsIdx = nsUriIdx, nameIdx = 0, rawValIdx = -1, valueType = TYPE_REFERENCE, data = ResourcesArscEncoder.RES_ID_APP_NAME))
            appAttrs.add(AttrSpec(nsIdx = nsUriIdx, nameIdx = 1, rawValIdx = -1, valueType = TYPE_REFERENCE, data = ResourcesArscEncoder.RES_ID_IC_APP))
        } else {
            appAttrs.add(AttrSpec(nsIdx = nsUriIdx, nameIdx = 0, rawValIdx = 21, valueType = TYPE_STRING, data = 21))
        }
        appAttrs.add(AttrSpec(nsIdx = nsUriIdx, nameIdx = 9, rawValIdx = -1, valueType = TYPE_INT_BOOLEAN, data = -1))
        body.write(buildStartElementChunk(line = 7, nsIdx = -1, nameIdx = 20, attrs = appAttrs))

        // <activity android:name="com.zipbuilder.shell.MainActivity" android:exported="true" android:label="..." android:configChanges="0x04a0">
        val actAttrs = mutableListOf(
            AttrSpec(nsIdx = nsUriIdx, nameIdx = 2, rawValIdx = 23, valueType = TYPE_STRING, data = 23),
            AttrSpec(nsIdx = nsUriIdx, nameIdx = 3, rawValIdx = -1, valueType = TYPE_INT_BOOLEAN, data = -1),
            if (useResourceRefs) {
                AttrSpec(nsIdx = nsUriIdx, nameIdx = 0, rawValIdx = -1, valueType = TYPE_REFERENCE, data = ResourcesArscEncoder.RES_ID_APP_NAME)
            } else {
                AttrSpec(nsIdx = nsUriIdx, nameIdx = 0, rawValIdx = 21, valueType = TYPE_STRING, data = 21)
            },
            AttrSpec(nsIdx = nsUriIdx, nameIdx = 4, rawValIdx = -1, valueType = TYPE_INT_HEX, data = 0x04a0)
        )
        body.write(buildStartElementChunk(line = 8, nsIdx = -1, nameIdx = 22, attrs = actAttrs))

        // <intent-filter>
        body.write(buildStartElementChunk(line = 9, nsIdx = -1, nameIdx = 24, attrs = emptyList()))
        // <action android:name="android.intent.action.MAIN" />
        body.write(
            buildStartElementChunk(
                line = 10,
                nsIdx = -1,
                nameIdx = 25,
                attrs = listOf(AttrSpec(nsIdx = nsUriIdx, nameIdx = 2, rawValIdx = 26, valueType = TYPE_STRING, data = 26))
            )
        )
        body.write(buildEndElementChunk(line = 10, nsIdx = -1, nameIdx = 25))
        // <category android:name="android.intent.category.LAUNCHER" />
        body.write(
            buildStartElementChunk(
                line = 11,
                nsIdx = -1,
                nameIdx = 27,
                attrs = listOf(AttrSpec(nsIdx = nsUriIdx, nameIdx = 2, rawValIdx = 28, valueType = TYPE_STRING, data = 28))
            )
        )
        body.write(buildEndElementChunk(line = 11, nsIdx = -1, nameIdx = 27))
        // </intent-filter>
        body.write(buildEndElementChunk(line = 12, nsIdx = -1, nameIdx = 24))

        // </activity>
        body.write(buildEndElementChunk(line = 13, nsIdx = -1, nameIdx = 22))
        // </application>
        body.write(buildEndElementChunk(line = 14, nsIdx = -1, nameIdx = 20))
        // </manifest>
        body.write(buildEndElementChunk(line = 15, nsIdx = -1, nameIdx = 13))
        // End Namespace
        body.write(buildNamespaceChunk(RES_XML_END_NAMESPACE_TYPE, line = 15, prefixIdx = 11, uriIdx = nsUriIdx))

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
        buf.putInt(strings.size)
        buf.putInt(0)
        buf.putInt(0)
        buf.putInt(stringsStart)
        buf.putInt(0)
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
        buf.putInt(-1)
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
        buf.putInt(-1)
        buf.putInt(nsIdx)
        buf.putInt(nameIdx)
        buf.putShort(20.toShort())
        buf.putShort(20.toShort())
        buf.putShort(attrs.size.toShort())
        buf.putShort(0)
        buf.putShort(0)
        buf.putShort(0)
        for (attr in attrs) {
            buf.putInt(attr.nsIdx)
            buf.putInt(attr.nameIdx)
            buf.putInt(attr.rawValIdx)
            buf.putShort(8.toShort())
            buf.put(0.toByte())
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
