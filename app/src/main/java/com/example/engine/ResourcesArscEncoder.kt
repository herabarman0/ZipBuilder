package com.example.engine

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Encodes a valid Android binary resources.arsc table containing:
 * - 0x7f010000 (drawable/ic_app -> "res/drawable/ic_app.png")
 * - 0x7f020000 (string/app_name -> user appLabel)
 */
object ResourcesArscEncoder {

    const val RES_ID_IC_APP = 0x7f010000
    const val RES_ID_APP_NAME = 0x7f020000

    private const val RES_STRING_POOL_TYPE = 0x0001
    private const val RES_TABLE_TYPE = 0x0002
    private const val RES_TABLE_PACKAGE_TYPE = 0x0200
    private const val RES_TABLE_TYPE_TYPE = 0x0201
    private const val RES_TABLE_TYPE_SPEC_TYPE = 0x0202

    private const val TYPE_STRING = 0x03

    fun encode(packageName: String, appLabel: String, iconEntryPath: String = "res/drawable/ic_app.png"): ByteArray {
        val cleanPkg = packageName.ifBlank { "com.herabarman.zipapp" }
        val cleanLabel = appLabel.ifBlank { "ZipApp" }

        // Global string pool: [0] = icon file path, [1] = app_name text
        val globalPool = buildStringPool(listOf(iconEntryPath, cleanLabel))
        val typePool = buildStringPool(listOf("drawable", "string"))
        val keyPool = buildStringPool(listOf("ic_app", "app_name"))

        // Type 1: drawable (id=1), entry 0 -> key 0 ("ic_app"), global string 0
        val drawableSpec = buildTypeSpec(typeId = 1, entryCount = 1)
        val drawableType = buildTypeChunk(typeId = 1, keyIndex = 0, globalStringIndex = 0)

        // Type 2: string (id=2), entry 0 -> key 1 ("app_name"), global string 1
        val stringSpec = buildTypeSpec(typeId = 2, entryCount = 1)
        val stringType = buildTypeChunk(typeId = 2, keyIndex = 1, globalStringIndex = 1)

        val pkgHeaderSize = 288
        val typeStringsOffset = pkgHeaderSize
        val keyStringsOffset = pkgHeaderSize + typePool.size
        val pkgBodySize = typePool.size + keyPool.size +
            drawableSpec.size + drawableType.size +
            stringSpec.size + stringType.size
        val pkgTotalSize = pkgHeaderSize + pkgBodySize

        val pkgBuf = ByteBuffer.allocate(pkgTotalSize).order(ByteOrder.LITTLE_ENDIAN)
        pkgBuf.putShort(RES_TABLE_PACKAGE_TYPE.toShort())
        pkgBuf.putShort(pkgHeaderSize.toShort())
        pkgBuf.putInt(pkgTotalSize)
        pkgBuf.putInt(0x7f) // App package ID

        // 256-byte fixed UTF-16LE package name (128 chars)
        val pkgNameBytes = cleanPkg.take(127).toByteArray(StandardCharsets.UTF_16LE)
        val paddedPkgName = ByteArray(256)
        System.arraycopy(pkgNameBytes, 0, paddedPkgName, 0, minOf(pkgNameBytes.size, 254))
        pkgBuf.put(paddedPkgName)

        pkgBuf.putInt(typeStringsOffset)
        pkgBuf.putInt(2) // lastPublicType
        pkgBuf.putInt(keyStringsOffset)
        pkgBuf.putInt(2) // lastPublicKey
        pkgBuf.putInt(0) // typeIdOffset

        pkgBuf.put(typePool)
        pkgBuf.put(keyPool)
        pkgBuf.put(drawableSpec)
        pkgBuf.put(drawableType)
        pkgBuf.put(stringSpec)
        pkgBuf.put(stringType)

        val pkgBytes = pkgBuf.array()
        val tableHeaderSize = 12
        val totalTableSize = tableHeaderSize + globalPool.size + pkgBytes.size

        val root = ByteBuffer.allocate(totalTableSize).order(ByteOrder.LITTLE_ENDIAN)
        root.putShort(RES_TABLE_TYPE.toShort())
        root.putShort(tableHeaderSize.toShort())
        root.putInt(totalTableSize)
        root.putInt(1) // packageCount
        root.put(globalPool)
        root.put(pkgBytes)
        return root.array()
    }

    private fun buildTypeSpec(typeId: Int, entryCount: Int): ByteArray {
        val headerSize = 16
        val chunkSize = headerSize + entryCount * 4
        val buf = ByteBuffer.allocate(chunkSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(RES_TABLE_TYPE_SPEC_TYPE.toShort())
        buf.putShort(headerSize.toShort())
        buf.putInt(chunkSize)
        buf.put(typeId.toByte())
        buf.put(0.toByte())
        buf.putShort(0.toShort())
        buf.putInt(entryCount)
        repeat(entryCount) {
            buf.putInt(0)
        }
        return buf.array()
    }

    private fun buildTypeChunk(typeId: Int, keyIndex: Int, globalStringIndex: Int): ByteArray {
        // ResTable_type header (20 bytes) + ResTable_config (64 bytes) = 84 bytes
        val configSize = 64
        val headerSize = 20 + configSize
        val entriesStart = headerSize + 4 // 1 uint32 entry offset
        val entrySize = 16 // 8-byte ResTable_entry + 8-byte Res_value
        val chunkSize = entriesStart + entrySize

        val buf = ByteBuffer.allocate(chunkSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(RES_TABLE_TYPE_TYPE.toShort())
        buf.putShort(headerSize.toShort())
        buf.putInt(chunkSize)
        buf.put(typeId.toByte())
        buf.put(0.toByte()) // flags
        buf.putShort(0.toShort()) // reserved
        buf.putInt(1) // entryCount
        buf.putInt(entriesStart)

        // ResTable_config (64 bytes, first 4 bytes = size = 64, remaining = default config 0)
        buf.putInt(configSize)
        buf.put(ByteArray(configSize - 4))

        // Entry offset table [0] = 0
        buf.putInt(0)

        // ResTable_entry (8 bytes)
        buf.putShort(8.toShort()) // size
        buf.putShort(0.toShort()) // flags
        buf.putInt(keyIndex)

        // Res_value (8 bytes)
        buf.putShort(8.toShort()) // size
        buf.put(0.toByte())       // res0
        buf.put(TYPE_STRING.toByte())
        buf.putInt(globalStringIndex)

        return buf.array()
    }

    private fun buildStringPool(strings: List<String>): ByteArray {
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
        buf.putInt(0) // UTF-16LE
        buf.putInt(stringsStart)
        buf.putInt(0)
        for (off in offsets) {
            buf.putInt(off)
        }
        buf.put(stringsBytes)
        return buf.array()
    }
}
