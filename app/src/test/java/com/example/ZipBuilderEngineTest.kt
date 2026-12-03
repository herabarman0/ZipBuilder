package com.example

import com.example.crypto.KeystoreManager
import com.example.data.WorkspaceRepository
import com.example.engine.AxmlEncoder
import com.example.engine.ZipApkBuilder
import com.example.model.ArchiveType
import com.example.model.BuildConfigOptions
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZipBuilderEngineTest {

    private fun loadAsset(name: String): ByteArray? {
        val candidates = listOf(
            File("app/src/main/assets/$name"),
            File("src/main/assets/$name")
        )
        return candidates.firstOrNull { it.exists() }?.readBytes()
    }

    @Test
    fun `compile java project zip into real signed aligned installable apk`() {
        val tempRoot = Files.createTempDirectory("zipbuilder_java_test_").toFile()
        try {
            val repo = WorkspaceRepository(File(tempRoot, "workspace"))
            val keystoreManager = KeystoreManager(File(tempRoot, "keystores"))
            val builder = ZipApkBuilder(keystoreManager, File(tempRoot, "cache"), ::loadAsset)

            val sampleZip = repo.createStarterSampleZip()
            assertTrue(sampleZip.exists())

            val inspection = builder.inspectArchive(sampleZip)
            assertEquals(ArchiveType.JAVA_ANDROID_PROJECT, inspection.archiveType)
            assertEquals("com.herabarman.starterapp", inspection.detectedPackageName)
            assertEquals("StarterApp", inspection.detectedAppLabel)

            val logs = mutableListOf<String>()
            val result = builder.buildApk(
                inspection = inspection,
                options = BuildConfigOptions(
                    outputFileName = "java_app.apk",
                    packageName = "com.herabarman.starterapp",
                    appLabel = "StarterApp",
                    zipAlign = true,
                    signV1 = true,
                    signV2 = true
                ),
                outputDir = repo.buildsDir
            ) { _, detail -> logs.add(detail) }

            assertTrue(result.apkFile.exists())
            assertTrue(result.containsDex)
            assertTrue(logs.any { it.contains("Generated classes.dex") })

            verifyWithAndroidSdkTools(
                apkFile = result.apkFile,
                expectedPackage = "com.herabarman.starterapp",
                expectedLaunchActivity = "com.herabarman.starterapp.MainActivity"
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `compile kotlin project zip via transpiler + ecj + dx into real installable apk`() {
        val tempRoot = Files.createTempDirectory("zipbuilder_kt_test_").toFile()
        try {
            val repo = WorkspaceRepository(File(tempRoot, "workspace"))
            val keystoreManager = KeystoreManager(File(tempRoot, "keystores"))
            val builder = ZipApkBuilder(keystoreManager, File(tempRoot, "cache"), ::loadAsset)

            val ktZip = File(repo.importsDir, "KotlinDemo.zip")
            ZipOutputStream(BufferedOutputStream(FileOutputStream(ktZip))).use { zos ->
                val manifest = """
                    <?xml version="1.0" encoding="utf-8"?>
                    <manifest xmlns:android="http://schemas.android.com/apk/res/android"
                        package="com.herabarman.ktdemo"
                        android:versionCode="1"
                        android:versionName="1.0.0">
                        <application android:label="KotlinDemo">
                            <activity android:name=".MainActivity" android:exported="true" />
                        </application>
                    </manifest>
                """.trimIndent()
                val ktMain = """
                    package com.herabarman.ktdemo

                    import android.app.Activity
                    import android.os.Bundle
                    import android.widget.TextView

                    class MainActivity : Activity() {
                        override fun onCreate(savedInstanceState: Bundle?) {
                            super.onCreate(savedInstanceState)
                            val tv = TextView(this)
                            val title = "KotlinDemo"
                            tv.setText("Hello " + title)
                            setContentView(tv)
                        }
                    }
                """.trimIndent()
                zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zos.write(manifest.toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("src/com/herabarman/ktdemo/MainActivity.kt"))
                zos.write(ktMain.toByteArray())
                zos.closeEntry()
            }

            val inspection = builder.inspectArchive(ktZip)
            assertEquals(ArchiveType.JAVA_ANDROID_PROJECT, inspection.archiveType)

            val result = builder.buildApk(
                inspection = inspection,
                options = BuildConfigOptions(
                    outputFileName = "kotlin_app.apk",
                    packageName = "com.herabarman.ktdemo",
                    appLabel = "KotlinDemo",
                    zipAlign = true,
                    signV1 = true,
                    signV2 = true
                ),
                outputDir = repo.buildsDir
            ) { _, _ -> }

            assertTrue(result.apkFile.exists())
            verifyWithAndroidSdkTools(
                apkFile = result.apkFile,
                expectedPackage = "com.herabarman.ktdemo",
                expectedLaunchActivity = "com.herabarman.ktdemo.MainActivity"
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `workspace file manager creates folder, extracts zip, and re-zips`() {
        val tempRoot = Files.createTempDirectory("zipbuilder_files_").toFile()
        try {
            val repo = WorkspaceRepository(File(tempRoot, "workspace"))

            val folder = repo.createFolder(repo.workspaceRoot, "MyProject")
            assertTrue(folder.exists() && folder.isDirectory)

            val sampleZip = repo.createStarterSampleZip()
            val extracted = repo.extractZip(sampleZip, folder)
            assertTrue(File(extracted, "AndroidManifest.xml").exists())
            assertTrue(File(extracted, "src/com/herabarman/starterapp/MainActivity.java").exists())

            val rezipped = repo.createZipArchive(listOf(extracted), folder, "RebuiltArchive")
            assertTrue(rezipped.exists() && rezipped.name == "RebuiltArchive.zip")
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `package web html zip into signed aligned installable apk`() {
        val tempRoot = Files.createTempDirectory("zipbuilder_web_test_").toFile()
        try {
            val repo = WorkspaceRepository(File(tempRoot, "workspace"))
            val keystoreManager = KeystoreManager(File(tempRoot, "keystores"))
            val builder = ZipApkBuilder(keystoreManager, File(tempRoot, "cache"), ::loadAsset)

            val webZip = File(repo.importsDir, "MiniWebApp.zip")
            ZipOutputStream(BufferedOutputStream(FileOutputStream(webZip))).use { zos ->
                zos.putNextEntry(ZipEntry("index.html"))
                zos.write("<!doctype html><html><body><h1>Hi</h1></body></html>".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("app.js"))
                zos.write("console.log('ready');".toByteArray())
                zos.closeEntry()
            }

            val inspection = builder.inspectArchive(webZip)
            assertEquals(ArchiveType.WEB_APP_ARCHIVE, inspection.archiveType)

            val result = builder.buildApk(
                inspection = inspection,
                options = BuildConfigOptions(
                    outputFileName = "mini_web.apk",
                    packageName = "com.herabarman.miniweb",
                    appLabel = "MiniWeb",
                    zipAlign = true,
                    signV1 = true,
                    signV2 = true
                ),
                outputDir = repo.buildsDir
            ) { _, _ -> }

            assertTrue(result.apkFile.exists())
            verifyWithAndroidSdkTools(
                apkFile = result.apkFile,
                expectedPackage = "com.herabarman.miniweb",
                expectedLaunchActivity = "com.zipbuilder.shell.MainActivity"
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `broken java source reports clean compilation error instead of crashing`() {
        val tempRoot = Files.createTempDirectory("zipbuilder_badjava_").toFile()
        try {
            val repo = WorkspaceRepository(File(tempRoot, "workspace"))
            val keystoreManager = KeystoreManager(File(tempRoot, "keystores"))
            val builder = ZipApkBuilder(keystoreManager, File(tempRoot, "cache"), ::loadAsset)

            val badZip = File(repo.importsDir, "BrokenJava.zip")
            ZipOutputStream(BufferedOutputStream(FileOutputStream(badZip))).use { zos ->
                val badJava = """
                    package com.herabarman.broken;
                    import android.app.Activity;
                    public class MainActivity extends Activity {
                        broken_syntax_here(
                    }
                """.trimIndent()
                zos.putNextEntry(ZipEntry("src/com/herabarman/broken/MainActivity.java"))
                zos.write(badJava.toByteArray())
                zos.closeEntry()
            }

            val inspection = builder.inspectArchive(badZip)
            var thrown: Throwable? = null
            try {
                builder.buildApk(
                    inspection = inspection,
                    options = BuildConfigOptions(
                        outputFileName = "broken.apk",
                        packageName = "com.herabarman.broken",
                        appLabel = "Broken"
                    ),
                    outputDir = repo.buildsDir
                ) { _, _ -> }
            } catch (t: Throwable) {
                thrown = t
            }
            assertNotNull(thrown)
            assertTrue("Expected IllegalStateException, got $thrown", thrown is IllegalStateException)
            assertTrue(
                "Expected compilation failure message, got: ${thrown?.message}",
                thrown?.message?.contains("Java compilation failed") == true
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    private fun verifyWithAndroidSdkTools(
        apkFile: File,
        expectedPackage: String,
        expectedLaunchActivity: String
    ) {
        ZipFile(apkFile).use { apkZip ->
            val manifestEntry = apkZip.getEntry("AndroidManifest.xml")
            assertNotNull(manifestEntry)
            assertTrue(AxmlEncoder.isBinaryAxml(apkZip.getInputStream(manifestEntry).readBytes()))

            val dexEntry = apkZip.getEntry("classes.dex")
            assertNotNull("classes.dex missing", dexEntry)
            assertTrue(dexEntry.size > 500)

            val arscEntry = apkZip.getEntry("resources.arsc")
            assertNotNull("resources.arsc missing", arscEntry)
            assertEquals(ZipEntry.STORED, arscEntry.method)

            assertNotNull(apkZip.getEntry("res/drawable/ic_app.png"))
            assertNotNull(apkZip.getEntry("META-INF/MANIFEST.MF"))
            assertNotNull(apkZip.getEntry("META-INF/CERT.SF"))
            assertNotNull(apkZip.getEntry("META-INF/CERT.RSA"))
        }

        val allBytes = RandomAccessFile(apkFile, "r").use { raf ->
            ByteArray(raf.length().toInt()).also { raf.readFully(it) }
        }
        assertTrue(String(allBytes, Charsets.ISO_8859_1).contains("APK Sig Block 42"))

        val sdkRoot = System.getenv("ANDROID_SDK_ROOT") ?: System.getenv("ANDROID_HOME") ?: return
        val buildToolsDir = File(sdkRoot, "build-tools")
            .listFiles()
            ?.filter { it.isDirectory }
            ?.maxByOrNull { it.name } ?: return

        val aapt2 = File(buildToolsDir, "aapt2")
        if (aapt2.exists()) {
            val proc = ProcessBuilder(aapt2.absolutePath, "dump", "badging", apkFile.absolutePath)
                .redirectErrorStream(true).start()
            val output = proc.inputStream.bufferedReader().readText()
            assertEquals("aapt2 dump badging failed: $output", 0, proc.waitFor())
            assertTrue("Missing package: $output", output.contains("package: name='$expectedPackage'"))
            assertTrue("Missing activity $expectedLaunchActivity: $output", output.contains("launchable-activity: name='$expectedLaunchActivity'"))
        }

        val zipalign = File(buildToolsDir, "zipalign")
        if (zipalign.exists()) {
            val proc = ProcessBuilder(zipalign.absolutePath, "-c", "4", apkFile.absolutePath)
                .redirectErrorStream(true).start()
            val output = proc.inputStream.bufferedReader().readText()
            assertEquals("zipalign -c 4 failed: $output", 0, proc.waitFor())
        }

        val apksigner = File(buildToolsDir, "apksigner")
        if (apksigner.exists()) {
            val proc = ProcessBuilder(
                apksigner.absolutePath, "verify", "--verbose", "--min-sdk-version", "23",
                apkFile.absolutePath
            ).redirectErrorStream(true).start()
            val output = proc.inputStream.bufferedReader().readText()
            assertEquals("apksigner verify failed: $output", 0, proc.waitFor())
            assertTrue(output.contains("Verified using v1 scheme (JAR signing): true"))
            assertTrue(output.contains("Verified using v2 scheme (APK Signature Scheme v2): true"))
        }
    }
}
