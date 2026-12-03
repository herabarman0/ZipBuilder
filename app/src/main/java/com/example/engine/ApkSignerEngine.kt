package com.example.engine

import com.example.crypto.DerEncoder
import com.example.crypto.LoadedSigningIdentity
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.Signature

/**
 * Cryptographic APK Signer supporting:
 * 1) APK Signature Scheme v1 (JAR MANIFEST.MF, CERT.SF, PKCS#7 SignedData CERT.RSA)
 * 2) APK Signature Scheme v2 (APK Sig Block 42 with RSA-PKCS1-v1.5-SHA256)
 */
object ApkSignerEngine {

    private const val OID_PKCS7_DATA = "1.2.840.113549.1.7.1"
    private const val OID_PKCS7_SIGNED_DATA = "1.2.840.113549.1.7.2"
    private const val OID_SHA256 = "2.16.840.1.101.3.4.2.1"
    private const val OID_RSA_ENCRYPTION = "1.2.840.113549.1.1.1"

    private const val APK_SIG_BLOCK_V2_ID = 0x7109871a
    private const val SIG_RSA_PKCS1_V1_5_WITH_SHA256 = 0x0103
    private val APK_SIG_BLOCK_MAGIC = "APK Sig Block 42".toByteArray(StandardCharsets.US_ASCII)
    private const val CHUNK_SIZE = 1024 * 1024 // 1 MB

    data class V1SignatureFiles(
        val manifestMf: ByteArray,
        val certSf: ByteArray,
        val certRsa: ByteArray
    )

    fun createV1SignatureFiles(
        entryDigests: List<Pair<String, ByteArray>>,
        identity: LoadedSigningIdentity
    ): V1SignatureFiles {
        val manifestSb = StringBuilder()
        manifestSb.append("Manifest-Version: 1.0\r\n")
        manifestSb.append("Created-By: ZipBuilder 1.0 (Android)\r\n\r\n")

        val sfEntriesSb = StringBuilder()

        for ((name, rawBytes) in entryDigests) {
            val sha256B64 = encodeBase64(sha256(rawBytes))
            val section = "Name: $name\r\nSHA-256-Digest: $sha256B64\r\n\r\n"
            manifestSb.append(section)

            val sectionHashB64 = encodeBase64(sha256(section.toByteArray(StandardCharsets.UTF_8)))
            sfEntriesSb.append("Name: $name\r\nSHA-256-Digest: $sectionHashB64\r\n\r\n")
        }

        val manifestBytes = manifestSb.toString().toByteArray(StandardCharsets.UTF_8)
        val manifestDigestB64 = encodeBase64(sha256(manifestBytes))

        val sfHeader = StringBuilder()
        sfHeader.append("Signature-Version: 1.0\r\n")
        sfHeader.append("Created-By: ZipBuilder 1.0 (Android)\r\n")
        sfHeader.append("SHA-256-Digest-Manifest: $manifestDigestB64\r\n")
        sfHeader.append("X-Android-APK-Signed: 2\r\n\r\n")
        sfHeader.append(sfEntriesSb)

        val certSfBytes = sfHeader.toString().toByteArray(StandardCharsets.UTF_8)
        val certRsaBytes = buildPkcs7SignedData(certSfBytes, identity)

        return V1SignatureFiles(
            manifestMf = manifestBytes,
            certSf = certSfBytes,
            certRsa = certRsaBytes
        )
    }

    private fun buildPkcs7SignedData(
        contentToSign: ByteArray,
        identity: LoadedSigningIdentity
    ): ByteArray {
        val sig = Signature.getInstance("SHA256withRSA").apply {
            initSign(identity.privateKey)
            update(contentToSign)
        }.sign()

        val cert = identity.certificate
        val issuerAndSerial = DerEncoder.sequence(
            cert.issuerX500Principal.encoded,
            DerEncoder.integer(cert.serialNumber)
        )

        val digestAlgId = DerEncoder.algorithmIdentifier(OID_SHA256, includeNullParam = true)
        val sigEncAlgId = DerEncoder.algorithmIdentifier(OID_RSA_ENCRYPTION, includeNullParam = true)

        val signerInfo = DerEncoder.sequence(
            DerEncoder.integer(1),
            issuerAndSerial,
            digestAlgId,
            sigEncAlgId,
            DerEncoder.octetString(sig)
        )

        val signedData = DerEncoder.sequence(
            DerEncoder.integer(1), // version
            DerEncoder.set(digestAlgId), // digestAlgorithms
            DerEncoder.sequence(DerEncoder.oid(OID_PKCS7_DATA)), // contentInfo (detached)
            DerEncoder.implicitTag(0, constructed = true, content = cert.encoded), // certificates [0]
            DerEncoder.set(signerInfo) // signerInfos
        )

        return DerEncoder.sequence(
            DerEncoder.oid(OID_PKCS7_SIGNED_DATA),
            DerEncoder.explicitTag(0, signedData)
        )
    }

    /**
     * Appends an APK Signature Scheme v2 block before the Central Directory of [apkFile]
     * and patches the EOCD Central Directory offset in place.
     */
    fun applyApkSignatureV2(apkFile: File, identity: LoadedSigningIdentity) {
        RandomAccessFile(apkFile, "rw").use { raf ->
            val fileLen = raf.length()
            val eocdOffset = findEocdOffset(raf, fileLen)
            require(eocdOffset >= 0) { "Invalid ZIP/APK: EOCD record not found" }

            raf.seek(eocdOffset + 12)
            val cdSize = readUInt32LE(raf)
            val cdOffset = readUInt32LE(raf)
            require(cdOffset + cdSize <= eocdOffset) { "Invalid ZIP offsets" }

            // Read Central Directory and EOCD
            val cdBytes = ByteArray(cdSize.toInt())
            raf.seek(cdOffset)
            raf.readFully(cdBytes)

            val eocdBytes = ByteArray((fileLen - eocdOffset).toInt())
            raf.seek(eocdOffset)
            raf.readFully(eocdBytes)

            // Compute 1MB chunked root SHA-256 digest across:
            // Section 1: [0, cdOffset)
            // Section 2: Central Directory
            // Section 3: EOCD (with cdOffset unchanged = original cdOffset, per APK v2 spec)
            val rootDigest = computeApkV2Digest(raf, cdOffset, cdBytes, eocdBytes)

            val certEncoded = identity.certificate.encoded
            val publicKeyEncoded = identity.certificate.publicKey.encoded

            val digestsBlock = lenPrefixed(
                lenPrefixed(
                    int32LE(SIG_RSA_PKCS1_V1_5_WITH_SHA256) + lenPrefixed(rootDigest)
                )
            )
            val certsBlock = lenPrefixed(lenPrefixed(certEncoded))
            val attrsBlock = lenPrefixed(ByteArray(0))

            val signedData = digestsBlock + certsBlock + attrsBlock

            val sigBytes = Signature.getInstance("SHA256withRSA").apply {
                initSign(identity.privateKey)
                update(signedData)
            }.sign()

            val signaturesBlock = lenPrefixed(
                lenPrefixed(
                    int32LE(SIG_RSA_PKCS1_V1_5_WITH_SHA256) + lenPrefixed(sigBytes)
                )
            )

            val signerBlock = lenPrefixed(signedData) + signaturesBlock + lenPrefixed(publicKeyEncoded)
            val signersBlock = lenPrefixed(lenPrefixed(signerBlock))

            // APK Signing Block pair: uint64(4 + value.size) + uint32(id) + value
            val pairPayload = int32LE(APK_SIG_BLOCK_V2_ID) + signersBlock
            val pairEntry = int64LE(pairPayload.size.toLong()) + pairPayload

            // Align total APK Signing Block to multiple of 4096 bytes if needed, or exact block size:
            // size_of_block_excluding_first_8 = pairs + 8 (size_of_block) + 16 (magic)
            val sizeExcludingFirst8 = pairEntry.size.toLong() + 8L + 16L
            val apkSigBlock = ByteArrayOutputStream().apply {
                write(int64LE(sizeExcludingFirst8))
                write(pairEntry)
                write(int64LE(sizeExcludingFirst8))
                write(APK_SIG_BLOCK_MAGIC)
            }.toByteArray()

            // Patch EOCD's Central Directory offset to point after the inserted Signing Block
            val newCdOffset = cdOffset + apkSigBlock.size.toLong()
            val patchedEocd = eocdBytes.copyOf()
            ByteBuffer.wrap(patchedEocd).order(ByteOrder.LITTLE_ENDIAN).apply {
                position(16)
                putInt(newCdOffset.toInt())
            }

            // Write: [0..cdOffset) + apkSigBlock + cdBytes + patchedEocd
            raf.seek(cdOffset)
            raf.write(apkSigBlock)
            raf.write(cdBytes)
            raf.write(patchedEocd)
            raf.setLength(cdOffset + apkSigBlock.size + cdBytes.size + patchedEocd.size)
        }
    }

    private fun computeApkV2Digest(
        raf: RandomAccessFile,
        entriesLength: Long,
        cdBytes: ByteArray,
        eocdBytes: ByteArray
    ): ByteArray {
        val chunkDigests = mutableListOf<ByteArray>()

        // Section 1: File contents [0, entriesLength)
        raf.seek(0L)
        chunkFileRegion(raf, entriesLength, chunkDigests)

        // Section 2: Central Directory
        chunkByteArray(cdBytes, chunkDigests)

        // Section 3: EOCD
        chunkByteArray(eocdBytes, chunkDigests)

        // Top-level digest: 0x5a + uint32_le(chunkCount) + all chunk digests
        val topMd = MessageDigest.getInstance("SHA-256")
        topMd.update(0x5a.toByte())
        topMd.update(int32LE(chunkDigests.size))
        for (cd in chunkDigests) {
            topMd.update(cd)
        }
        return topMd.digest()
    }

    private fun chunkFileRegion(
        raf: RandomAccessFile,
        totalBytes: Long,
        outDigests: MutableList<ByteArray>
    ) {
        var remaining = totalBytes
        val buf = ByteArray(64 * 1024)
        while (remaining > 0L) {
            val chunkLen = minOf(remaining, CHUNK_SIZE.toLong()).toInt()
            val md = MessageDigest.getInstance("SHA-256")
            md.update(0xa5.toByte())
            md.update(int32LE(chunkLen))
            var chunkRemaining = chunkLen
            while (chunkRemaining > 0) {
                val read = raf.read(buf, 0, minOf(buf.size, chunkRemaining))
                if (read <= 0) break
                md.update(buf, 0, read)
                chunkRemaining -= read
            }
            outDigests.add(md.digest())
            remaining -= chunkLen
        }
    }

    private fun chunkByteArray(bytes: ByteArray, outDigests: MutableList<ByteArray>) {
        var offset = 0
        while (offset < bytes.size) {
            val chunkLen = minOf(bytes.size - offset, CHUNK_SIZE)
            val md = MessageDigest.getInstance("SHA-256")
            md.update(0xa5.toByte())
            md.update(int32LE(chunkLen))
            md.update(bytes, offset, chunkLen)
            outDigests.add(md.digest())
            offset += chunkLen
        }
    }

    private fun findEocdOffset(raf: RandomAccessFile, fileLen: Long): Long {
        if (fileLen < 22) return -1L
        val searchLen = minOf(fileLen, 65557L).toInt()
        val buf = ByteArray(searchLen)
        raf.seek(fileLen - searchLen)
        raf.readFully(buf)
        for (i in searchLen - 22 downTo 0) {
            if (buf[i] == 0x50.toByte() &&
                buf[i + 1] == 0x4b.toByte() &&
                buf[i + 2] == 0x05.toByte() &&
                buf[i + 3] == 0x06.toByte()
            ) {
                return (fileLen - searchLen) + i
            }
        }
        return -1L
    }

    private fun readUInt32LE(raf: RandomAccessFile): Long {
        val b = ByteArray(4)
        raf.readFully(b)
        return (b[0].toLong() and 0xFF) or
            ((b[1].toLong() and 0xFF) shl 8) or
            ((b[2].toLong() and 0xFF) shl 16) or
            ((b[3].toLong() and 0xFF) shl 24)
    }

    private fun lenPrefixed(bytes: ByteArray): ByteArray = int32LE(bytes.size) + bytes

    private fun int32LE(v: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()

    private fun int64LE(v: Long): ByteArray =
        ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array()

    private fun sha256(bytes: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(bytes)

    private fun encodeBase64(input: ByteArray): String {
        if (input.isEmpty()) return ""
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val sb = StringBuilder(((input.size + 2) / 3) * 4)
        var i = 0
        while (i < input.size) {
            val b0 = input[i].toInt() and 0xFF
            val hasB1 = i + 1 < input.size
            val hasB2 = i + 2 < input.size
            val b1 = if (hasB1) input[i + 1].toInt() and 0xFF else 0
            val b2 = if (hasB2) input[i + 2].toInt() and 0xFF else 0

            val triple = (b0 shl 16) or (b1 shl 8) or b2
            sb.append(alphabet[(triple ushr 18) and 0x3F])
            sb.append(alphabet[(triple ushr 12) and 0x3F])
            sb.append(if (hasB1) alphabet[(triple ushr 6) and 0x3F] else '=')
            sb.append(if (hasB2) alphabet[triple and 0x3F] else '=')
            i += 3
        }
        return sb.toString()
    }
}
