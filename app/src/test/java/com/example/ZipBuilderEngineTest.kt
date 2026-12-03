package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.crypto.KeystoreManager
import com.example.data.WorkspaceRepository
import com.example.engine.AxmlEncoder
import com.example.engine.ZipApkBuilder
import com.example.model.ArchiveType
import com.example.model.BuildConfigOptions
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ZipBuilderEngineTest {

    @Test
    fun `build signed aligned apk from sample zip with v1 and v2 signatures`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val repo = WorkspaceRepository(context)
        val keystoreManager = KeystoreManager(context)
        val builder = ZipApkBuilder(keystoreManager)

        // Create sample ZIP via WorkspaceRepository
        val sampleZip = repo.createStarterSampleZip()
        assertTrue(sampleZip.exists())

        // Inspect archive
        val inspection = builder.inspectArchive(sampleZip)
        assertEquals(ArchiveType.JAVA_ANDROID_PROJECT, inspection.archiveType)
        assertEquals("com.herabarman.starterapp", inspection.detectedPackageName)
        assertEquals("StarterApp", inspection.detectedAppLabel)

        // Build APK
        val logs = mutableListOf<String>()
        val result = builder.buildApk(
            inspection = inspection,
            options = BuildConfigOptions(
                outputFileName = "test_output.apk",
                packageName = "com.herabarman.starterapp",
                appLabel = "StarterApp",
                zipAlign = true,
                signV1 = true,
                signV2 = true
            ),
            outputDir = repo.buildsDir
        ) { _, detail -> logs.add(detail) }

        assertTrue(result.apkFile.exists())
        assertTrue(result.sizeBytes > 0L)
        assertTrue(result.v1Signed)
        assertTrue(result.v2Signed)
        assertTrue(logs.isNotEmpty())

        // Verify ZIP structure & v1 META-INF entries + Binary AXML manifest
        ZipFile(result.apkFile).use { apkZip ->
            val manifestEntry = apkZip.getEntry("AndroidManifest.xml")
            assertTrue(manifestEntry != null)
            val manifestBytes = apkZip.getInputStream(manifestEntry).readBytes()
            assertTrue(AxmlEncoder.isBinaryAxml(manifestBytes))

            assertTrue(apkZip.getEntry("META-INF/MANIFEST.MF") != null)
            assertTrue(apkZip.getEntry("META-INF/CERT.SF") != null)
            assertTrue(apkZip.getEntry("META-INF/CERT.RSA") != null)
        }

        // Verify APK Sig Block 42 magic exists inside APK file
        val allBytes = RandomAccessFile(result.apkFile, "r").use { raf ->
            ByteArray(raf.length().toInt()).also { raf.readFully(it) }
        }
        val contentStr = String(allBytes, Charsets.ISO_8859_1)
        assertTrue("APK Signing Block v2 magic missing", contentStr.contains("APK Sig Block 42"))
    }

    @Test
    fun `workspace file manager creates folder, extracts zip, and re-zips`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val repo = WorkspaceRepository(context)

        val folder = repo.createFolder(repo.workspaceRoot, "MyProject")
        assertTrue(folder.exists() && folder.isDirectory)

        val sampleZip = repo.createStarterSampleZip()
        val extracted = repo.extractZip(sampleZip, folder)
        assertTrue(File(extracted, "AndroidManifest.xml").exists())
        assertTrue(File(extracted, "src/com/herabarman/starterapp/MainActivity.java").exists())

        val rezipped = repo.createZipArchive(listOf(extracted), folder, "RebuiltArchive")
        assertTrue(rezipped.exists() && rezipped.name == "RebuiltArchive.zip")
    }
}
