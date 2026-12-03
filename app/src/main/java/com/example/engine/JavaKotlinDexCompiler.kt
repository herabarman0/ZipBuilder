package com.example.engine

import com.android.dx.command.dexer.DxContext
import com.android.dx.command.dexer.Main as DxMain
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.zip.ZipFile
import org.eclipse.jdt.core.compiler.CategorizedProblem
import org.eclipse.jdt.internal.compiler.CompilationResult
import org.eclipse.jdt.internal.compiler.Compiler as EcjCompiler
import org.eclipse.jdt.internal.compiler.DefaultErrorHandlingPolicies
import org.eclipse.jdt.internal.compiler.ICompilerRequestor
import org.eclipse.jdt.internal.compiler.classfmt.ClassFileReader
import org.eclipse.jdt.internal.compiler.env.ICompilationUnit
import org.eclipse.jdt.internal.compiler.env.INameEnvironment
import org.eclipse.jdt.internal.compiler.env.NameEnvironmentAnswer
import org.eclipse.jdt.internal.compiler.impl.CompilerOptions
import org.eclipse.jdt.internal.compiler.problem.DefaultProblemFactory

data class DexCompileResult(
    val dexBytes: ByteArray,
    val launcherActivityClassName: String,
    val compiledFileCount: Int,
    val compilerLogs: List<String>
)

/**
 * Compiles Java (.java) and transpiled Kotlin (.kt) Android project source files
 * into real Dalvik classes.dex bytecode on-device using Eclipse JDT core Compiler
 * (avoiding javax.lang.model / javax.tools references absent on Android ART)
 * and Dalvik DX runDx() (avoiding System.exit process termination).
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

        val sourceUnits = mutableListOf<InMemorySourceUnit>()
        var detectedLauncherFromSource: String? = null
        var needsRClass = false

        for ((path, bytes) in sourceEntries) {
            val lower = path.lowercase()
            if (lower.endsWith(".java")) {
                val text = String(bytes, Charsets.UTF_8)
                if (referencesAndroidR(text)) {
                    needsRClass = true
                }
                val relPath = normalizeSourceRelativePath(path, text, ".java")
                val outFile = File(srcDir, relPath).apply { parentFile?.mkdirs() }
                outFile.writeText(text, Charsets.UTF_8)
                sourceUnits += buildSourceUnit(relPath, text)

                if (detectedLauncherFromSource == null && isActivityClassSource(text)) {
                    detectedLauncherFromSource = extractFqcn(text, outFile.nameWithoutExtension)
                }
            } else if (lower.endsWith(".kt")) {
                val ktText = String(bytes, Charsets.UTF_8)
                if (referencesAndroidR(ktText)) {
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
                sourceUnits += buildSourceUnit(relPath, transpiled.javaSource)
                logs += "Transpiled ${File(path).name} -> ${outFile.name}"

                if (detectedLauncherFromSource == null && isActivityClassSource(transpiled.javaSource)) {
                    detectedLauncherFromSource = extractFqcn(transpiled.javaSource, transpiled.className)
                }
            }
        }

        require(sourceUnits.isNotEmpty()) { "No .java or .kt source files found to compile" }

        // Generate minimal R.java if source references R.*
        if (needsRClass) {
            val cleanPkg = packageName.ifBlank { "com.herabarman.zipapp" }
            val rRelPath = cleanPkg.replace('.', '/') + "/R.java"
            val rSource = generateMinimalRJava(cleanPkg)
            val rFile = File(srcDir, rRelPath).apply { parentFile?.mkdirs() }
            rFile.writeText(rSource, Charsets.UTF_8)
            sourceUnits += buildSourceUnit(rRelPath, rSource)
            logs += "Generated $cleanPkg.R resource constants"
        }

        val launcherActivity = resolveLauncherActivity(
            manifestXmlText = manifestXmlText,
            packageName = packageName,
            fallbackClassName = detectedLauncherFromSource
        ) ?: error("Could not identify a MainActivity extending android.app.Activity")

        logs += "Compiling ${sourceUnits.size} Java source file(s) with ECJ…"

        val compileErrors = mutableListOf<String>()
        var producedClassCount = 0

        val compilerOptions = CompilerOptions(
            mapOf(
                CompilerOptions.OPTION_Source to CompilerOptions.VERSION_1_8,
                CompilerOptions.OPTION_TargetPlatform to CompilerOptions.VERSION_1_8,
                CompilerOptions.OPTION_Compliance to CompilerOptions.VERSION_1_8,
                CompilerOptions.OPTION_Encoding to "UTF-8",
                CompilerOptions.OPTION_ReportDeprecation to CompilerOptions.IGNORE
            )
        )

        val requestor = ICompilerRequestor { result: CompilationResult ->
            val problems: Array<CategorizedProblem>? = result.errors
            if (problems != null) {
                for (problem in problems) {
                    if (problem.isError) {
                        val fileName = problem.originatingFileName?.let { String(it) } ?: "source"
                        compileErrors += "[$fileName:${problem.sourceLineNumber}] ${problem.message}"
                    }
                }
            }
            if (!result.hasErrors()) {
                for (cf in result.classFiles) {
                    val classRelPath = String(cf.fileName()) + ".class"
                    val outClassFile = File(classesDir, classRelPath)
                    outClassFile.parentFile?.mkdirs()
                    outClassFile.writeBytes(cf.bytes)
                    producedClassCount++
                }
            }
        }

        val unitsByFqcn = sourceUnits.associateBy { it.binaryNameSlash }
        val nameEnv = ZipAndSourceNameEnvironment(stubsJarFile, unitsByFqcn)
        try {
            val compiler = EcjCompiler(
                nameEnv,
                DefaultErrorHandlingPolicies.proceedWithAllProblems(),
                compilerOptions,
                requestor,
                DefaultProblemFactory(Locale.ENGLISH)
            )
            compiler.useSingleThread = true
            compiler.compile(sourceUnits.toTypedArray())
        } finally {
            nameEnv.cleanup()
        }

        if (compileErrors.isNotEmpty()) {
            val snippet = compileErrors.distinct().take(12).joinToString("\n")
            error("Java compilation failed:\n$snippet")
        }

        require(producedClassCount > 0) { "ECJ produced no .class files" }
        logs += "Compiled $producedClassCount JVM .class file(s). Converting to Dalvik DEX…"

        // Run Dalvik DX via runDx() directly instead of Main.main() so DX never calls System.exit()
        val dxOut = ByteArrayOutputStream()
        val dxErr = ByteArrayOutputStream()
        val dxContext = DxContext(dxOut, dxErr)
        val dxArgs = DxMain.Arguments(dxContext).apply {
            parseFlags(
                arrayOf(
                    "--min-sdk-version=24",
                    "--output=${dexOutFile.absolutePath}"
                )
            )
            fileNames = arrayOf(classesDir.absolutePath)
            numThreads = 1
            makeOptionsObjects()
        }

        val dxExitCode = try {
            DxMain.clearInternTables()
            DxMain(dxContext).runDx(dxArgs)
        } finally {
            DxMain.clearInternTables()
        }

        val dxErrorMsg = dxErr.toString("UTF-8").trim()
        if (dxExitCode != 0) {
            error("DX conversion failed (code $dxExitCode): ${dxErrorMsg.ifBlank { dxOut.toString("UTF-8").trim() }}")
        }

        require(dexOutFile.exists() && dexOutFile.length() > 0L) {
            "DX failed to emit classes.dex${if (dxErrorMsg.isNotBlank()) ": $dxErrorMsg" else ""}"
        }

        val dexBytes = dexOutFile.readBytes()
        logs += "Generated classes.dex (${dexBytes.size} bytes) with launcher $launcherActivity"

        return DexCompileResult(
            dexBytes = dexBytes,
            launcherActivityClassName = launcherActivity,
            compiledFileCount = sourceUnits.size,
            compilerLogs = logs
        )
    }

    private fun referencesAndroidR(sourceText: String): Boolean =
        sourceText.contains("R.string.") || sourceText.contains("R.drawable.") || sourceText.contains("R.id.")

    private fun isActivityClassSource(javaText: String): Boolean =
        javaText.contains("extends Activity") || javaText.contains("extends android.app.Activity")

    private fun buildSourceUnit(relPath: String, javaText: String): InMemorySourceUnit {
        val cleanRel = relPath.replace("\\", "/").trimStart('/')
        val pkgName = Regex("""^\s*package\s+([A-Za-z0-9_.]+)\s*;""", RegexOption.MULTILINE)
            .find(javaText)?.groupValues?.getOrNull(1)
        val pkgArray = if (pkgName.isNullOrBlank()) {
            emptyArray()
        } else {
            pkgName.split('.').map { it.toCharArray() }.toTypedArray()
        }
        val mainTypeStr = File(cleanRel).nameWithoutExtension
        val binarySlash = if (pkgName.isNullOrBlank()) {
            mainTypeStr
        } else {
            pkgName.replace('.', '/') + "/" + mainTypeStr
        }
        return InMemorySourceUnit(
            binaryNameSlash = binarySlash,
            sourceContents = javaText.toCharArray(),
            unitFileName = cleanRel.toCharArray(),
            mainType = mainTypeStr.toCharArray(),
            pkgName = pkgArray
        )
    }

    private class InMemorySourceUnit(
        val binaryNameSlash: String,
        private val sourceContents: CharArray,
        private val unitFileName: CharArray,
        private val mainType: CharArray,
        private val pkgName: Array<CharArray>
    ) : ICompilationUnit {
        override fun getContents(): CharArray = sourceContents
        override fun getFileName(): CharArray = unitFileName
        override fun getMainTypeName(): CharArray = mainType
        override fun getPackageName(): Array<CharArray> = pkgName
        override fun ignoreOptionalProblems(): Boolean = false
    }

    private class ZipAndSourceNameEnvironment(
        stubsJarFile: File,
        private val sourceUnitsByBinarySlash: Map<String, InMemorySourceUnit>
    ) : INameEnvironment {

        private val stubsZip = ZipFile(stubsJarFile)
        private val jarClasses = HashSet<String>(8192)
        private val knownPackages = HashSet<String>(1024)

        init {
            val entries = stubsZip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (!entry.isDirectory && entry.name.endsWith(".class")) {
                    val internalName = entry.name.removeSuffix(".class")
                    jarClasses.add(internalName)
                    addParentPackages(internalName)
                }
            }
            for (srcFqcn in sourceUnitsByBinarySlash.keys) {
                addParentPackages(srcFqcn)
            }
        }

        private fun addParentPackages(internalTypeName: String) {
            var slash = internalTypeName.indexOf('/')
            while (slash > 0) {
                knownPackages.add(internalTypeName.substring(0, slash))
                slash = internalTypeName.indexOf('/', slash + 1)
            }
        }

        override fun findType(compoundTypeName: Array<CharArray>): NameEnvironmentAnswer? {
            if (compoundTypeName.isEmpty()) return null
            val sb = StringBuilder()
            for (i in compoundTypeName.indices) {
                if (i > 0) sb.append('/')
                sb.append(compoundTypeName[i])
            }
            return lookupTypeBySlashName(sb.toString())
        }

        override fun findType(typeName: CharArray, packageName: Array<CharArray>): NameEnvironmentAnswer? {
            val sb = StringBuilder()
            for (part in packageName) {
                if (part.isNotEmpty()) {
                    sb.append(part).append('/')
                }
            }
            sb.append(typeName)
            return lookupTypeBySlashName(sb.toString())
        }

        private fun lookupTypeBySlashName(slashName: String): NameEnvironmentAnswer? {
            sourceUnitsByBinarySlash[slashName]?.let { unit ->
                return NameEnvironmentAnswer(unit, null)
            }
            if (slashName in jarClasses) {
                val reader = ClassFileReader.read(stubsZip, "$slashName.class", true)
                if (reader != null) {
                    return NameEnvironmentAnswer(reader, null)
                }
            }
            return null
        }

        override fun isPackage(parentPackageName: Array<CharArray>?, packageName: CharArray): Boolean {
            val sb = StringBuilder()
            if (parentPackageName != null) {
                for (part in parentPackageName) {
                    if (part.isNotEmpty()) {
                        sb.append(part).append('/')
                    }
                }
            }
            sb.append(packageName)
            return sb.toString() in knownPackages
        }

        override fun cleanup() {
            try {
                stubsZip.close()
            } catch (_: Exception) {
            }
        }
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
