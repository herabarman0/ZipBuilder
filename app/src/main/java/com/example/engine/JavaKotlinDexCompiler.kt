package com.example.engine

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import org.eclipse.jdt.internal.compiler.batch.Main as EcjMain

data class DexCompileResult(
    val dexBytes: ByteArray,
    val launcherActivityClassName: String,
    val compiledFileCount: Int,
    val compilerLogs: List<String>
)

/**
 * Compiles Java (.java) and transpiled Kotlin (.kt) Android project source files
 * into real Dalvik classes.dex bytecode on-device using Eclipse JDT (ECJ) + Dalvik DX.
 */
object JavaKotlinDexCompiler {

    fun compileSourcesToDex(
        sourceEntries: Map<String, ByteArray>,
        manifestXmlText: String?,
        packageName: String,
        stubsJarFile: File,
        workDir: File
    ): DexCompileResult {
        val logs = mutableListOf<String>()
        val srcDir = File(workDir, "src").apply { deleteRecursively(); mkdirs() }
        val classesDir = File(workDir, "classes").apply { deleteRecursively(); mkdirs() }
        val dexOutFile = File(workDir, "classes.dex").apply { delete() }

        val javaFilesToCompile = mutableListOf<File>()
        var detectedLauncherFromSource: String? = null
        var needsRClass = false

        for ((path, bytes) in sourceEntries) {
            val lower = path.lowercase()
            if (lower.endsWith(".java")) {
                val text = String(bytes, Charsets.UTF_8)
                if (text.contains("R.string.") || text.contains("R.drawable.") || text.contains("R.id.")) {
                    needsRClass = true
                }
                val relPath = normalizeSourceRelativePath(path, text, ".java")
                val outFile = File(srcDir, relPath).apply { parentFile?.mkdirs() }
                outFile.writeText(text, Charsets.UTF_8)
                javaFilesToCompile += outFile

                if (detectedLauncherFromSource == null && text.contains("extends Activity")) {
                    detectedLauncherFromSource = extractFqcn(text, outFile.nameWithoutExtension)
                }
            } else if (lower.endsWith(".kt")) {
                val ktText = String(bytes, Charsets.UTF_8)
                if (ktText.contains("R.string.") || ktText.contains("R.drawable.") || ktText.contains("R.id.")) {
                    needsRClass = true
                }
                val transpiled = KotlinToJavaTranspiler.transpile(ktText, File(path).name)
                transpiled.warnings.forEach { logs += "WARN: $it" }

                val relPath = normalizeSourceRelativePath(
                    path.removeSuffix(".kt") + ".java",
                    transpiled.javaSource,
                    ".java"
                )
                val outFile = File(srcDir, relPath).apply { parentFile?.mkdirs() }
                outFile.writeText(transpiled.javaSource, Charsets.UTF_8)
                javaFilesToCompile += outFile
                logs += "Transpiled ${File(path).name} -> ${outFile.name}"

                if (detectedLauncherFromSource == null && transpiled.javaSource.contains("extends Activity")) {
                    detectedLauncherFromSource = extractFqcn(transpiled.javaSource, transpiled.className)
                }
            }
        }

        require(javaFilesToCompile.isNotEmpty()) { "No .java or .kt source files found to compile" }

        // Generate minimal R.java if source references R.*
        if (needsRClass) {
            val cleanPkg = packageName.ifBlank { "com.herabarman.zipapp" }
            val rFile = File(srcDir, cleanPkg.replace('.', '/') + "/R.java").apply {
                parentFile?.mkdirs()
            }
            rFile.writeText(generateMinimalRJava(cleanPkg), Charsets.UTF_8)
            javaFilesToCompile += rFile
            logs += "Generated $cleanPkg.R resource constants"
        }

        val launcherActivity = resolveLauncherActivity(
            manifestXmlText = manifestXmlText,
            packageName = packageName,
            fallbackClassName = detectedLauncherFromSource
        ) ?: error("Could not identify a MainActivity extending android.app.Activity")

        logs += "Compiling ${javaFilesToCompile.size} Java source file(s) with ECJ…"

        val outWriter = StringWriter()
        val errWriter = StringWriter()
        val ecjArgs = mutableListOf(
            "-1.8",
            "-nowarn",
            "-encoding", "UTF-8",
            "-bootclasspath", stubsJarFile.absolutePath,
            "-sourcepath", srcDir.absolutePath,
            "-d", classesDir.absolutePath
        )
        javaFilesToCompile.forEach { ecjArgs += it.absolutePath }

        val ecjOk = EcjMain.compile(
            ecjArgs.toTypedArray(),
            PrintWriter(outWriter),
            PrintWriter(errWriter),
            null
        )

        val errText = errWriter.toString().trim()
        if (!ecjOk) {
            val snippet = errText.lines().take(12).joinToString("\n")
            error("Java compilation failed:\n$snippet")
        }

        val compiledClasses = classesDir.walkTopDown().filter { it.isFile && it.extension == "class" }.toList()
        require(compiledClasses.isNotEmpty()) { "ECJ produced no .class files" }
        logs += "Compiled ${compiledClasses.size} JVM .class file(s). Converting to Dalvik DEX…"

        // Run Dalvik DX to convert .class files into classes.dex
        val dxArgs = arrayOf(
            "--dex",
            "--min-sdk-version=24",
            "--output=${dexOutFile.absolutePath}",
            classesDir.absolutePath
        )
        com.android.dx.command.Main.main(dxArgs)

        require(dexOutFile.exists() && dexOutFile.length() > 0L) {
            "DX failed to emit classes.dex"
        }

        val dexBytes = dexOutFile.readBytes()
        logs += "Generated classes.dex (${dexBytes.size} bytes) with launcher $launcherActivity"

        return DexCompileResult(
            dexBytes = dexBytes,
            launcherActivityClassName = launcherActivity,
            compiledFileCount = javaFilesToCompile.size,
            compilerLogs = logs
        )
    }

    private fun normalizeSourceRelativePath(rawPath: String, javaText: String, ext: String): String {
        val pkgMatch = Regex("""^\s*package\s+([A-Za-z0-9_.]+)\s*;""", RegexOption.MULTILINE).find(javaText)
        val fileName = File(rawPath).nameWithoutExtension + ext
        return if (pkgMatch != null) {
            pkgMatch.groupValues[1].replace('.', '/') + "/" + fileName
        } else {
            rawPath
        }
    }

    private fun extractFqcn(javaText: String, simpleName: String): String {
        val pkg = Regex("""^\s*package\s+([A-Za-z0-9_.]+)\s*;""", RegexOption.MULTILINE)
            .find(javaText)?.groupValues?.getOrNull(1)
        return if (pkg != null) "$pkg.$simpleName" else simpleName
    }

    private fun resolveLauncherActivity(
        manifestXmlText: String?,
        packageName: String,
        fallbackClassName: String?
    ): String? {
        if (manifestXmlText != null) {
            val activityRegex = Regex("""<activity[^>]*android:name\s*=\s*["']([^"']+)["']""")
            val rawName = activityRegex.find(manifestXmlText)?.groupValues?.getOrNull(1)
            if (!rawName.isNullOrBlank()) {
                return when {
                    rawName.startsWith(".") -> "${packageName.trimEnd('.')}$rawName"
                    !rawName.contains(".") -> "${packageName.trimEnd('.')}.$rawName"
                    else -> rawName
                }
            }
        }
        return fallbackClassName
    }

    private fun generateMinimalRJava(packageName: String): String {
        return """
            package $packageName;

            public final class R {
                public static final class drawable {
                    public static final int ic_app = 0x7f010000;
                }
                public static final class string {
                    public static final int app_name = 0x7f020000;
                }
            }
        """.trimIndent()
    }
}
