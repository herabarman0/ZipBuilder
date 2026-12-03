package com.example.model

import java.io.File

enum class ArchiveType {
    ANDROID_APK_BUNDLE,
    JAVA_ANDROID_PROJECT,
    WEB_APP_ARCHIVE,
    GENERAL_ARCHIVE
}

data class ZipEntryInfo(
    val path: String,
    val compressedSize: Long,
    val uncompressedSize: Long,
    val crc32: Long,
    val isDirectory: Boolean
)

data class ArchiveInspection(
    val sourceFile: File,
    val displayName: String,
    val fileSizeBytes: Long,
    val totalUncompressedBytes: Long,
    val entryCount: Int,
    val archiveType: ArchiveType,
    val hasBinaryManifest: Boolean,
    val hasTextManifest: Boolean,
    val hasDex: Boolean,
    val dexCount: Int,
    val javaKotlinCount: Int,
    val nativeLibCount: Int,
    val resourceCount: Int,
    val assetCount: Int,
    val webEntryCount: Int,
    val detectedPackageName: String?,
    val detectedAppLabel: String?,
    val entries: List<ZipEntryInfo>
)

data class SigningKeyInfo(
    val alias: String,
    val commonName: String,
    val organization: String,
    val sha256Fingerprint: String,
    val sha1Fingerprint: String,
    val validUntilMillis: Long,
    val isDefault: Boolean
)

data class BuildConfigOptions(
    val outputFileName: String,
    val packageName: String,
    val appLabel: String,
    val versionName: String = "1.0.0",
    val versionCode: Int = 1,
    val signingAlias: String = "zipbuilder_release",
    val zipAlign: Boolean = true,
    val signV1: Boolean = true,
    val signV2: Boolean = true,
    val stripExistingMetaInf: Boolean = true
)

enum class BuildStage {
    IDLE,
    INSPECTING,
    PACKAGING,
    ALIGNING,
    SIGNING,
    COMPLETED,
    FAILED
}

data class BuildLogLine(
    val timestamp: String,
    val message: String,
    val isError: Boolean = false,
    val isSuccess: Boolean = false
)

data class BuildResult(
    val apkFile: File,
    val packageName: String,
    val appLabel: String,
    val sizeBytes: Long,
    val entryCount: Int,
    val sha256Checksum: String,
    val v1Signed: Boolean,
    val v2Signed: Boolean,
    val alignedEntries: Int,
    val containsDex: Boolean,
    val durationMs: Long
)

enum class FileSortOption {
    NAME_ASC,
    DATE_DESC,
    SIZE_DESC,
    TYPE_ASC
}

data class WorkspaceItem(
    val file: File,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModifiedMillis: Long,
    val childCount: Int = 0,
    val extension: String = ""
)
