package com.example.engine

import com.example.crypto.KeystoreManager
import com.example.model.ArchiveInspection
import com.example.model.ArchiveType
import com.example.model.BuildConfigOptions
import com.example.model.BuildResult
import com.example.model.ZipEntryInfo
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Core engine for inspecting ZIP archives and compiling/packaging/aligning/signing
 * them into real, installable Android APK files on-device.
 */
class ZipApkBuilder(
    private val keystoreManager: KeystoreManager,
    private val workCacheDir: File,
    private val assetLoader: (String) -> ByteArray?
) {

    fun inspectArchive(sourceFile: File, displayNameOverride: String? = null): ArchiveInspection {
        require(sourceFile.exists() && sourceFile.isFile) { "Source archive not found" }

        val entries = mutableListOf<ZipEntryInfo>()
        var totalUncompressed = 0L
        var hasBinaryManifest = false
        var hasTextManifest = false
        var dexCount = 0
        var javaKotlinCount = 0
        var nativeLibCount = 0
        var resourceCount = 0
        var assetCount = 0
        var webEntryCount = 0
        var detectedPkg: String? = null
        var detectedLabel: String? = null

        ZipInputStream(BufferedInputStream(FileInputStream(sourceFile))).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val name = entry.name.replace("\\", "/")
                val isDir = entry.isDirectory
                val rawBytes = if (!isDir) zis.readBytes() else ByteArray(0)
                val size = if (entry.size >= 0) entry.size else rawBytes.size.toLong()
                totalUncompressed += size

                entries.add(
                    ZipEntryInfo(
                        path = name,
                        compressedSize = maxOf(0L, entry.compressedSize),
                        uncompressedSize = size,
                        crc32 = entry.crc,
                        isDirectory = isDir
                    )
                )

                if (!isDir) {
                    val lower = name.lowercase()
                    when {
                        lower == "androidmanifest.xml" || lower.endsWith("/androidmanifest.xml") -> {
                            if (AxmlEncoder.isBinaryAxml(rawBytes)) {
                                hasBinaryManifest = true
                                if (detectedPkg == null) {
                                    detectedPkg = AxmlEncoder.extractStringsHeuristicFromAxml(rawBytes)
                                }
                            } else {
                                hasTextManifest = true
                                val text = String(rawBytes)
                                val (pkg, lbl) = AxmlEncoder.extractPackageFromTextManifest(text)
                                if (pkg != null) detectedPkg = pkg
                                if (lbl != null) detectedLabel = lbl
                            }
                        }
                        lower.endsWith(".dex") -> dexCount++
                        lower.endsWith(".java") || lower.endsWith(".kt") -> javaKotlinCount++
                        lower.endsWith(".so") || lower.startsWith("lib/") -> nativeLibCount++
                        lower.startsWith("res/") || lower == "resources.arsc" -> resourceCount++
                        lower.startsWith("assets/") -> assetCount++
                        lower.endsWith(".html") || lower.endsWith(".htm") || lower.endsWith(".js") || lower.endsWith(".css") -> webEntryCount++
                    }
                }

                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        val hasDex = dexCount > 0
        val archiveType = when {
            hasBinaryManifest && hasDex -> ArchiveType.ANDROID_APK_BUNDLE
            javaKotlinCount > 0 || hasTextManifest -> ArchiveType.JAVA_ANDROID_PROJECT
            webEntryCount > 0 -> ArchiveType.WEB_APP_ARCHIVE
            else -> ArchiveType.GENERAL_ARCHIVE
        }

        return ArchiveInspection(
            sourceFile = sourceFile,
            displayName = displayNameOverride ?: sourceFile.name,
            fileSizeBytes = sourceFile.length(),
            totalUncompressedBytes = totalUncompressed,
            entryCount = entries.count { !it.isDirectory },
            archiveType = archiveType,
            hasBinaryManifest = hasBinaryManifest,
            hasTextManifest = hasTextManifest,
            hasDex = hasDex,
            dexCount = dexCount,
            javaKotlinCount = javaKotlinCount,
            nativeLibCount = nativeLibCount,
            resourceCount = resourceCount,
            assetCount = assetCount,
            webEntryCount = webEntryCount,
            detectedPackageName = detectedPkg,
            detectedAppLabel = detectedLabel,
            entries = entries
        )
    }

    fun buildApk(
        inspection: ArchiveInspection,
        options: BuildConfigOptions,
        outputDir: File,
        customIconPng: ByteArray? = null,
        onProgress: (stage: String, detail: String) -> Unit
    ): BuildResult {
        val startMs = System.currentTimeMillis()
        outputDir.mkdirs()

        val cleanOutName = options.outputFileName
            .trim()
            .ifBlank { "app-release.apk" }
            .let { if (it.endsWith(".apk", ignoreCase = true)) it else "$it.apk" }
        val outputFile = File(outputDir, cleanOutName)
        if (outputFile.exists()) outputFile.delete()

        onProgress("INSPECTING", "Reading ${inspection.entryCount} entries from ${inspection.displayName}")

        val isNativeApkBundle = inspection.hasBinaryManifest && inspection.hasDex
        val packagedEntries = linkedMapOf<String, ByteArray>()
        val sourceEntries = linkedMapOf<String, ByteArray>()
        var textManifestXml: String? = null

        ZipInputStream(BufferedInputStream(FileInputStream(inspection.sourceFile))).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val rawPath = entry.name.replace("\\", "/")
                        .trimStart('/')
                        .removePrefix("./")
                        .replace(Regex("/+"), "/")
                    if (rawPath.isBlank() || rawPath.contains("..")) {
                        zis.closeEntry()
                        entry = zis.nextEntry
                        continue
                    }
                    val bytes = zis.readBytes()
                    val lower = rawPath.lowercase()

                    if (lower.endsWith(".java") || lower.endsWith(".kt")) {
                        sourceEntries[rawPath] = bytes
                    }
                    if ((lower == "androidmanifest.xml" || lower.endsWith("/androidmanifest.xml")) &&
                        !AxmlEncoder.isBinaryAxml(bytes)
                    ) {
                        textManifestXml = String(bytes, Charsets.UTF_8)
                    }

                    val isMetaInfSig = rawPath.startsWith("META-INF/", ignoreCase = true) &&
                        (rawPath.endsWith(".SF", true) ||
                            rawPath.endsWith(".RSA", true) ||
                            rawPath.endsWith(".DSA", true) ||
                            rawPath.endsWith(".EC", true) ||
                            rawPath.equals("META-INF/MANIFEST.MF", ignoreCase = true))

                    if (!(options.stripExistingMetaInf && isMetaInfSig)) {
                        val mappedPath = mapEntryPathForApk(rawPath, isNativeApkBundle, bytes)
                        if (mappedPath != null) {
                            packagedEntries[mappedPath] = bytes
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        if (!isNativeApkBundle) {
            var activityClassName = "com.zipbuilder.shell.MainActivity"
            var compiledDexBytes: ByteArray? = null

            if (sourceEntries.isNotEmpty()) {
                val hasActivityInSources = sourceEntries.values.any { bytes ->
                    val txt = String(bytes, Charsets.UTF_8)
                    txt.contains("extends Activity") ||
                        txt.contains("extends android.app.Activity") ||
                        txt.contains(": Activity") ||
                        txt.contains(": android.app.Activity")
                }

                if (hasActivityInSources) {
                    onProgress("PACKAGING", "Compiling ${sourceEntries.size} Java/Kotlin source file(s) to Dalvik DEX…")
                    val stubsFile = ensureStubsJar()
                    val compileWorkDir = File(workCacheDir, "dex_compile_work").apply {
                        deleteRecursively()
                        mkdirs()
                    }
                    try {
                        val compileRes = JavaKotlinDexCompiler.compileSourcesToDex(
                            sourceEntries = sourceEntries,
                            manifestXmlText = textManifestXml,
                            packageName = options.packageName,
                            stubsJarFile = stubsFile,
                            workDir = compileWorkDir
                        )
                        compileRes.compilerLogs.forEach { msg -> onProgress("PACKAGING", msg) }
                        compiledDexBytes = compileRes.dexBytes
                        activityClassName = compileRes.launcherActivityClassName
                    } finally {
                        compileWorkDir.deleteRecursively()
                    }
                } else {
                    onProgress("PACKAGING", "No Android Activity subclass detected; using interactive Asset Shell DEX")
                }
            } else {
                onProgress("PACKAGING", "Injecting Dalvik runtime shell (classes.dex) & launcher resources")
            }

            packagedEntries["classes.dex"] = compiledDexBytes ?: requireNotNull(assetLoader("shell_classes.dex")) {
                "Missing shell_classes.dex runtime asset"
            }

            val iconPng = customIconPng ?: requireNotNull(assetLoader("shell_ic_app.png")) {
                "Missing shell_ic_app.png icon asset"
            }
            packagedEntries["res/drawable/ic_app.png"] = iconPng

            onProgress("PACKAGING", "Compiling binary resources.arsc for '${options.appLabel}'")
            packagedEntries["resources.arsc"] = ResourcesArscEncoder.encode(
                packageName = options.packageName,
                appLabel = options.appLabel,
                iconEntryPath = "res/drawable/ic_app.png"
            )

            onProgress("PACKAGING", "Compiling binary AXML AndroidManifest.xml (${options.packageName} -> $activityClassName)")
            packagedEntries["AndroidManifest.xml"] = AxmlEncoder.encodeManifest(
                packageName = options.packageName,
                appLabel = options.appLabel,
                versionName = options.versionName,
                versionCode = options.versionCode,
                activityClassName = activityClassName,
                useResourceRefs = true
            )
        } else {
            onProgress("PACKAGING", "Repackaging native APK bundle (${packagedEntries.size} entries)")
            if (!packagedEntries.containsKey("resources.arsc")) {
                val iconPng = customIconPng ?: assetLoader("shell_ic_app.png")
                if (iconPng != null) {
                    packagedEntries["res/drawable/ic_app.png"] = iconPng
                }
                packagedEntries["resources.arsc"] = ResourcesArscEncoder.encode(
                    packageName = options.packageName,
                    appLabel = options.appLabel
                )
            }
        }

        val sortedEntries = packagedEntries.entries.sortedWith(
            compareBy<Map.Entry<String, ByteArray>> {
                when {
                    it.key == "AndroidManifest.xml" -> 0
                    it.key.startsWith("classes") && it.key.endsWith(".dex") -> 1
                    it.key == "resources.arsc" -> 2
                    it.key.startsWith("res/") -> 3
                    it.key.startsWith("lib/") -> 4
                    it.key.startsWith("assets/") -> 5
                    else -> 6
                }
            }.thenBy { it.key }
        )

        val identity = keystoreManager.loadIdentity(options.signingAlias)
        onProgress("SIGNING", "Loaded RSA-2048 identity alias '${identity.alias}'")

        val digestList = sortedEntries.map { it.key to it.value }
        val v1Files = if (options.signV1) {
            onProgress("SIGNING", "Generating JAR v1 MANIFEST.MF, CERT.SF & PKCS#7 CERT.RSA")
            ApkSignerEngine.createV1SignatureFiles(digestList, identity)
        } else null

        var alignedCount = 0
        val countingOut = CountingOutputStream(BufferedOutputStream(FileOutputStream(outputFile)))
        ZipOutputStream(countingOut).use { zos ->
            zos.setLevel(6)

            for ((path, data) in sortedEntries) {
                val mustStoreUncompressed = path == "resources.arsc" ||
                    (options.zipAlign && isUncompressedAssetOrLib(path))
                val zipEntry = ZipEntry(path)
                if (mustStoreUncompressed) {
                    zipEntry.method = ZipEntry.STORED
                    zipEntry.size = data.size.toLong()
                    zipEntry.compressedSize = data.size.toLong()
                    zipEntry.crc = CRC32().apply { update(data) }.value

                    val nameBytesLen = path.toByteArray(Charsets.UTF_8).size
                    val baseOffset = countingOut.bytesWritten + 30L + nameBytesLen
                    val paddingNeeded = ((4 - (baseOffset % 4)) % 4).toInt()
                    if (paddingNeeded > 0) {
                        val extra = ByteArray(4 + paddingNeeded)
                        extra[0] = 0x35.toByte()
                        extra[1] = 0xD9.toByte()
                        extra[2] = (paddingNeeded and 0xFF).toByte()
                        extra[3] = ((paddingNeeded ushr 8) and 0xFF).toByte()
                        zipEntry.extra = extra
                    }
                    alignedCount++
                } else {
                    zipEntry.method = ZipEntry.DEFLATED
                }

                zos.putNextEntry(zipEntry)
                zos.write(data)
                zos.closeEntry()
                zos.flush()
            }

            if (v1Files != null) {
                writeDeflatedEntry(zos, "META-INF/MANIFEST.MF", v1Files.manifestMf)
                writeDeflatedEntry(zos, "META-INF/CERT.SF", v1Files.certSf)
                writeDeflatedEntry(zos, "META-INF/CERT.RSA", v1Files.certRsa)
            }
        }

        if (alignedCount > 0) {
            onProgress("ALIGNING", "Aligned $alignedCount uncompressed resource/native entries on 4-byte boundaries")
        }

        if (options.signV2) {
            onProgress("SIGNING", "Writing APK Signature Scheme v2 block (APK Sig Block 42)")
            ApkSignerEngine.applyApkSignatureV2(outputFile, identity)
        }

        val sha256 = sha256File(outputFile)
        val durationMs = System.currentTimeMillis() - startMs
        onProgress("COMPLETED", "Built installable ${outputFile.name} (${outputFile.length()} bytes) in ${durationMs}ms")

        return BuildResult(
            apkFile = outputFile,
            packageName = options.packageName,
            appLabel = options.appLabel,
            sizeBytes = outputFile.length(),
            entryCount = sortedEntries.size + if (v1Files != null) 3 else 0,
            sha256Checksum = sha256,
            v1Signed = options.signV1,
            v2Signed = options.signV2,
            alignedEntries = alignedCount,
            containsDex = true,
            durationMs = durationMs
        )
    }

    private fun ensureStubsJar(): File {
        workCacheDir.mkdirs()
        val target = File(workCacheDir, "android_stubs_v36.jar")
        if (!target.exists() || target.length() == 0L) {
            val bytes = requireNotNull(assetLoader("android_stubs.jar")) {
                "Missing android_stubs.jar asset"
            }
            target.writeBytes(bytes)
        }
        return target
    }

    private fun mapEntryPathForApk(
        rawPath: String,
        isNativeApkBundle: Boolean,
        bytes: ByteArray
    ): String? {
        if (rawPath.isBlank()) return null
        val lower = rawPath.lowercase()
        if (isNativeApkBundle) {
            return rawPath
        }
        if (lower.startsWith("assets/")) {
            return rawPath
        }
        val assetsIdx = lower.indexOf("/assets/")
        if (assetsIdx >= 0) {
            return "assets/" + rawPath.substring(assetsIdx + "/assets/".length)
        }
        if (lower == "androidmanifest.xml" && AxmlEncoder.isBinaryAxml(bytes)) {
            return "assets/original_AndroidManifest.bin"
        }
        return "assets/$rawPath"
    }

    private fun isUncompressedAssetOrLib(path: String): Boolean {
        val lower = path.lowercase()
        return lower == "resources.arsc" ||
            lower.endsWith(".so") ||
            lower.endsWith(".png") ||
            lower.endsWith(".webp") ||
            lower.endsWith(".jpg") ||
            lower.endsWith(".mp3") ||
            lower.endsWith(".ogg")
    }

    private fun writeDeflatedEntry(zos: ZipOutputStream, name: String, data: ByteArray) {
        val entry = ZipEntry(name).apply { method = ZipEntry.DEFLATED }
        zos.putNextEntry(entry)
        zos.write(data)
        zos.closeEntry()
    }

    private fun sha256File(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { fis ->
            val buf = ByteArray(16 * 1024)
            var read = fis.read(buf)
            while (read > 0) {
                md.update(buf, 0, read)
                read = fis.read(buf)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private class CountingOutputStream(private val delegate: BufferedOutputStream) : java.io.OutputStream() {
        var bytesWritten: Long = 0L
            private set

        override fun write(b: Int) {
            delegate.write(b)
            bytesWritten++
        }

        override fun write(b: ByteArray) {
            delegate.write(b)
            bytesWritten += b.size
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            delegate.write(b, off, len)
            bytesWritten += len
        }

        override fun flush() = delegate.flush()
        override fun close() = delegate.close()
    }
}
