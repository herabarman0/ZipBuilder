package com.example.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.model.FileSortOption
import com.example.model.WorkspaceItem
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class WorkspaceRepository private constructor(
    private val context: Context?,
    val workspaceRoot: File
) {

    constructor(context: Context) : this(
        context = context,
        workspaceRoot = File(context.filesDir, "workspace").apply { mkdirs() }
    )

    internal constructor(customWorkspaceRoot: File) : this(
        context = null,
        workspaceRoot = customWorkspaceRoot.apply { mkdirs() }
    )

    val importsDir: File = File(workspaceRoot, "Imports").apply { mkdirs() }
    val buildsDir: File = File(workspaceRoot, "Builds").apply { mkdirs() }
    val extractedDir: File = File(workspaceRoot, "Extracted").apply { mkdirs() }

    fun ensureBaseFolders() {
        workspaceRoot.mkdirs()
        importsDir.mkdirs()
        buildsDir.mkdirs()
        extractedDir.mkdirs()
    }

    fun listItems(
        directory: File,
        query: String = "",
        sortOption: FileSortOption = FileSortOption.NAME_ASC
    ): List<WorkspaceItem> {
        ensureBaseFolders()
        val safeDir = sanitizeInsideWorkspace(directory)
        val rawFiles = safeDir.listFiles()?.toList().orEmpty()
        val filtered = if (query.isBlank()) {
            rawFiles
        } else {
            rawFiles.filter { it.name.contains(query.trim(), ignoreCase = true) }
        }

        val items = filtered.map { file ->
            WorkspaceItem(
                file = file,
                name = file.name,
                isDirectory = file.isDirectory,
                sizeBytes = if (file.isDirectory) 0L else file.length(),
                lastModifiedMillis = file.lastModified(),
                childCount = if (file.isDirectory) (file.listFiles()?.size ?: 0) else 0,
                extension = if (file.isDirectory) "" else file.extension.lowercase()
            )
        }

        return when (sortOption) {
            FileSortOption.NAME_ASC -> items.sortedWith(compareBy<WorkspaceItem> { !it.isDirectory }.thenBy { it.name.lowercase() })
            FileSortOption.DATE_DESC -> items.sortedWith(compareBy<WorkspaceItem> { !it.isDirectory }.thenByDescending { it.lastModifiedMillis })
            FileSortOption.SIZE_DESC -> items.sortedWith(compareBy<WorkspaceItem> { !it.isDirectory }.thenByDescending { it.sizeBytes })
            FileSortOption.TYPE_ASC -> items.sortedWith(compareBy<WorkspaceItem> { !it.isDirectory }.thenBy { it.extension }.thenBy { it.name.lowercase() })
        }
    }

    fun importFromUri(uri: Uri, targetDir: File = importsDir): File {
        val safeTarget = sanitizeInsideWorkspace(targetDir).apply { mkdirs() }
        val displayName = resolveDisplayName(uri) ?: "imported_${System.currentTimeMillis()}.zip"
        val uniqueFile = resolveUniqueFile(safeTarget, displayName)
        val resolver = requireNotNull(context) { "Android Context required for URI import" }.contentResolver
        resolver.openInputStream(uri)?.use { input ->
            BufferedOutputStream(FileOutputStream(uniqueFile)).use { output ->
                input.copyTo(output)
            }
        } ?: error("Unable to open selected file")
        return uniqueFile
    }

    fun exportToUri(sourceFile: File, targetUri: Uri) {
        val resolver = requireNotNull(context) { "Android Context required for URI export" }.contentResolver
        resolver.openOutputStream(targetUri)?.use { output ->
            BufferedInputStream(FileInputStream(sourceFile)).use { input ->
                input.copyTo(output)
            }
        } ?: error("Unable to open destination URI for writing")
    }

    fun createFolder(parentDir: File, folderName: String): File {
        val safeParent = sanitizeInsideWorkspace(parentDir)
        val cleanName = sanitizeFileName(folderName).ifBlank { "NewFolder" }
        val target = resolveUniqueFile(safeParent, cleanName)
        check(target.mkdirs()) { "Could not create folder $cleanName" }
        return target
    }

    fun renameItem(item: File, newName: String): File {
        val safeItem = sanitizeInsideWorkspace(item)
        val cleanName = sanitizeFileName(newName)
        require(cleanName.isNotBlank()) { "Name cannot be empty" }
        val target = File(safeItem.parentFile ?: workspaceRoot, cleanName)
        require(!target.exists()) { "An item named '$cleanName' already exists" }
        check(safeItem.renameTo(target)) { "Failed to rename ${safeItem.name}" }
        return target
    }

    fun deleteItem(item: File): Boolean {
        val safeItem = sanitizeInsideWorkspace(item)
        if (safeItem == workspaceRoot) return false
        return safeItem.deleteRecursively()
    }

    fun extractZip(zipFile: File, targetParentDir: File = extractedDir): File {
        val safeZip = sanitizeInsideWorkspace(zipFile)
        val safeParent = sanitizeInsideWorkspace(targetParentDir)
        val folderName = safeZip.nameWithoutExtension.ifBlank { "extracted" }
        val destRoot = resolveUniqueFile(safeParent, folderName).apply { mkdirs() }
        val canonicalDestRoot = destRoot.canonicalPath

        ZipInputStream(BufferedInputStream(FileInputStream(safeZip))).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val outFile = File(destRoot, entry.name)
                val canonicalOut = outFile.canonicalPath
                // Zip-Slip guard
                if (!canonicalOut.startsWith(canonicalDestRoot + File.separator) && canonicalOut != canonicalDestRoot) {
                    throw SecurityException("Blocked unsafe ZIP entry path: ${entry.name}")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    BufferedOutputStream(FileOutputStream(outFile)).use { bos ->
                        zis.copyTo(bos)
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return destRoot
    }

    fun createZipArchive(items: List<File>, destinationDir: File, archiveName: String): File {
        require(items.isNotEmpty()) { "Select at least one file or folder" }
        val safeDestDir = sanitizeInsideWorkspace(destinationDir).apply { mkdirs() }
        val cleanName = sanitizeFileName(archiveName)
            .ifBlank { "archive_${System.currentTimeMillis()}" }
            .let { if (it.endsWith(".zip", ignoreCase = true)) it else "$it.zip" }
        val outputZip = resolveUniqueFile(safeDestDir, cleanName)

        ZipOutputStream(BufferedOutputStream(FileOutputStream(outputZip))).use { zos ->
            for (item in items) {
                val safeItem = sanitizeInsideWorkspace(item)
                if (safeItem.isDirectory) {
                    addDirectoryToZip(safeItem, safeItem.name, zos)
                } else {
                    addFileToZip(safeItem, safeItem.name, zos)
                }
            }
        }
        return outputZip
    }

    fun createStarterSampleZip(): File {
        val outFile = resolveUniqueFile(importsDir, "StarterJavaApp.zip")
        val manifestXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <manifest xmlns:android="http://schemas.android.com/apk/res/android"
                package="com.herabarman.starterapp"
                android:versionCode="1"
                android:versionName="1.0.0">
                <uses-sdk android:minSdkVersion="24" android:targetSdkVersion="35" />
                <application android:label="StarterApp">
                    <activity android:name=".MainActivity" android:exported="true">
                        <intent-filter>
                            <action android:name="android.intent.action.MAIN" />
                            <category android:name="android.intent.category.LAUNCHER" />
                        </intent-filter>
                    </activity>
                </application>
            </manifest>
        """.trimIndent()

        val mainActivityJava = """
            package com.herabarman.starterapp;

            import android.app.Activity;
            import android.os.Bundle;
            import android.widget.TextView;

            public class MainActivity extends Activity {
                @Override
                protected void onCreate(Bundle savedInstanceState) {
                    super.onCreate(savedInstanceState);
                    TextView tv = new TextView(this);
                    tv.setText("Built with ZipBuilder!");
                    setContentView(tv);
                }
            }
        """.trimIndent()

        val indexHtml = """
            <!doctype html>
            <html lang="en">
            <head><meta charset="utf-8"><title>StarterApp</title></head>
            <body><h1>Hello from ZipBuilder</h1><p>Packaged via ZipBuilder APK engine.</p></body>
            </html>
        """.trimIndent()

        ZipOutputStream(BufferedOutputStream(FileOutputStream(outFile))).use { zos ->
            writeStringEntry(zos, "AndroidManifest.xml", manifestXml)
            writeStringEntry(zos, "src/com/herabarman/starterapp/MainActivity.java", mainActivityJava)
            writeStringEntry(zos, "assets/index.html", indexHtml)
        }
        return outFile
    }

    fun readTextPreview(file: File, maxBytes: Int = 96 * 1024): String {
        val safeFile = sanitizeInsideWorkspace(file)
        if (!safeFile.exists() || safeFile.isDirectory) return ""
        val length = minOf(safeFile.length(), maxBytes.toLong()).toInt()
        val buf = ByteArray(length)
        FileInputStream(safeFile).use { fis ->
            var read = 0
            while (read < length) {
                val n = fis.read(buf, read, length - read)
                if (n <= 0) break
                read += n
            }
        }
        val text = String(buf, Charsets.UTF_8)
        return if (safeFile.length() > maxBytes) {
            "$text\n\n--- Preview truncated (${safeFile.length()} bytes total) ---"
        } else {
            text
        }
    }

    fun computeSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { fis ->
            val buf = ByteArray(16 * 1024)
            var n = fis.read(buf)
            while (n > 0) {
                md.update(buf, 0, n)
                n = fis.read(buf)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun getRelativeBreadcrumbs(currentDir: File): List<File> {
        val safe = sanitizeInsideWorkspace(currentDir)
        val chain = mutableListOf<File>()
        var cursor: File? = safe
        while (cursor != null && cursor.canonicalPath.startsWith(workspaceRoot.canonicalPath)) {
            chain.add(0, cursor)
            if (cursor == workspaceRoot) break
            cursor = cursor.parentFile
        }
        return if (chain.isEmpty()) listOf(workspaceRoot) else chain
    }

    private fun addDirectoryToZip(dir: File, entryPrefix: String, zos: ZipOutputStream) {
        val children = dir.listFiles().orEmpty()
        if (children.isEmpty()) {
            zos.putNextEntry(ZipEntry("$entryPrefix/"))
            zos.closeEntry()
            return
        }
        for (child in children) {
            val childPath = "$entryPrefix/${child.name}"
            if (child.isDirectory) {
                addDirectoryToZip(child, childPath, zos)
            } else {
                addFileToZip(child, childPath, zos)
            }
        }
    }

    private fun addFileToZip(file: File, entryPath: String, zos: ZipOutputStream) {
        zos.putNextEntry(ZipEntry(entryPath))
        BufferedInputStream(FileInputStream(file)).use { bis ->
            bis.copyTo(zos)
        }
        zos.closeEntry()
    }

    private fun writeStringEntry(zos: ZipOutputStream, path: String, content: String) {
        zos.putNextEntry(ZipEntry(path))
        zos.write(content.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
    }

    private fun sanitizeInsideWorkspace(file: File): File {
        val rootCanonical = workspaceRoot.canonicalPath
        val targetCanonical = file.canonicalPath
        return if (targetCanonical == rootCanonical || targetCanonical.startsWith(rootCanonical + File.separator)) {
            file
        } else {
            workspaceRoot
        }
    }

    private fun sanitizeFileName(raw: String): String =
        raw.trim().replace(Regex("[/\\\\:*?\"<>|]"), "_")

    private fun resolveUniqueFile(dir: File, desiredName: String): File {
        var candidate = File(dir, desiredName)
        if (!candidate.exists()) return candidate
        val base = candidate.nameWithoutExtension
        val ext = candidate.extension
        var idx = 1
        while (candidate.exists()) {
            val suffixName = if (ext.isNotEmpty()) "${base}_$idx.$ext" else "${base}_$idx"
            candidate = File(dir, suffixName)
            idx++
        }
        return candidate
    }

    private fun resolveDisplayName(uri: Uri): String? {
        context?.contentResolver?.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return cursor.getString(idx)
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }
}
