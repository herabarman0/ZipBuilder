package com.example.engine

/**
 * Lightweight source-to-source transpiler converting standard Android Kotlin (.kt)
 * Activity/helper classes into valid Java 8 (.java) source so ECJ + DX can compile
 * both Java and Kotlin Android project ZIPs on-device.
 */
object KotlinToJavaTranspiler {

    data class TranspileResult(
        val javaSource: String,
        val className: String,
        val warnings: List<String> = emptyList()
    )

    fun isUnsupportedComposeFile(ktSource: String): Boolean {
        return ktSource.contains("import androidx.compose.") || ktSource.contains("@Composable")
    }

    fun transpile(ktSource: String, fileName: String): TranspileResult {
        val warnings = mutableListOf<String>()
        if (isUnsupportedComposeFile(ktSource)) {
            warnings += "$fileName uses Jetpack Compose (@Composable), which requires Gradle + kotlinc."
        }

        val lines = ktSource.replace("\r\n", "\n").split("\n")
        val out = mutableListOf<String>()
        var detectedClassName = fileName.removeSuffix(".kt").removeSuffix(".KT")
        var insideClassBody = false
        var braceDepth = 0

        for (rawLine in lines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) {
                out += ""
                continue
            }
            if (trimmed.startsWith("//") || trimmed.startsWith("/*") || trimmed.startsWith("*")) {
                out += rawLine
                continue
            }

            // Package declaration
            if (trimmed.startsWith("package ")) {
                val pkgLine = trimmed.removeSuffix(";") + ";"
                out += pkgLine
                continue
            }

            // Import declaration
            if (trimmed.startsWith("import ")) {
                val imp = trimmed.removeSuffix(";")
                if (imp.startsWith("import kotlinx.") || imp.startsWith("import androidx.compose.")) {
                    out += "// skipped unsupported import: $imp"
                } else {
                    out += "$imp;"
                }
                continue
            }

            // Class declaration: e.g. class MainActivity : Activity() {
            val classRegex = Regex("""^(?:public\s+|open\s+|final\s+|abstract\s+)?class\s+([A-Za-z_][A-Za-z0-9_]*)\s*(?::\s*([^{]+))?(\{)?$""")
            val classMatch = classRegex.find(trimmed)
            if (classMatch != null && braceDepth == 0) {
                val clsName = classMatch.groupValues[1]
                detectedClassName = clsName
                val superClause = classMatch.groupValues[2].trim()
                val hasBrace = classMatch.groupValues[3] == "{"

                val javaHeritage = buildHeritageClause(superClause)
                val decl = "public class $clsName$javaHeritage" + if (hasBrace) " {" else ""
                out += decl
                insideClassBody = true
                if (hasBrace) braceDepth++
                continue
            }

            var line = rawLine

            // Annotations on same line as override fun
            val isOverride = trimmed.startsWith("override ")
            if (isOverride) {
                line = line.replaceFirst(Regex("""override\s+"""), "@Override public ")
            }

            // Function declaration: fun name(params): ReturnType {
            val funRegex = Regex("""^(\s*)(?:@Override\s+)?(?:public\s+|private\s+|protected\s+)?fun\s+([A-Za-z_][A-Za-z0-9_]*)\s*\(([^)]*)\)\s*(?::\s*([A-Za-z0-9_.<>?]+))?\s*(\{)?\s*$""")
            val funMatch = funRegex.find(line.trim())
            if (funMatch != null || line.contains("fun ")) {
                val converted = convertFunctionLine(line, isOverride)
                if (converted != null) {
                    out += converted
                    braceDepth += countChar(converted, '{') - countChar(converted, '}')
                    continue
                }
            }

            // Property / local variable: val / var
            line = convertValVar(line)

            // Common Kotlin idioms -> Java
            line = convertKotlinIdioms(line)

            // Ensure statement semicolons where appropriate
            line = appendSemicolonIfNeeded(line)

            braceDepth += countChar(line, '{') - countChar(line, '}')
            out += line
        }

        if (insideClassBody && braceDepth > 0) {
            repeat(braceDepth) { out += "}" }
        }

        return TranspileResult(
            javaSource = out.joinToString("\n"),
            className = detectedClassName,
            warnings = warnings
        )
    }

    private fun buildHeritageClause(superClause: String): String {
        if (superClause.isBlank()) return ""
        val parts = superClause.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val extendsList = mutableListOf<String>()
        val implementsList = mutableListOf<String>()
        for (p in parts) {
            val clean = p.replace(Regex("""\(.*\)"""), "").trim()
            if (clean.endsWith("Listener") || clean.endsWith("Callback") || clean.startsWith("On")) {
                implementsList += clean
            } else if (extendsList.isEmpty()) {
                extendsList += clean
            } else {
                implementsList += clean
            }
        }
        val sb = StringBuilder()
        if (extendsList.isNotEmpty()) sb.append(" extends ").append(extendsList.first())
        if (implementsList.isNotEmpty()) sb.append(" implements ").append(implementsList.joinToString(", "))
        return sb.toString()
    }

    private fun convertFunctionLine(rawLine: String, wasOverride: Boolean): String? {
        val indent = rawLine.takeWhile { it.isWhitespace() }
        var body = rawLine.trim()
        val hasOverrideAnnotation = wasOverride || body.startsWith("@Override")
        body = body.removePrefix("@Override").trim()
        body = body.removePrefix("public ").removePrefix("private ").removePrefix("protected ").trim()
        if (!body.startsWith("fun ")) return null

        val regex = Regex("""^fun\s+([A-Za-z_][A-Za-z0-9_]*)\s*\(([^)]*)\)\s*(?::\s*([A-Za-z0-9_.<>?]+))?\s*(\{)?\s*$""")
        val m = regex.find(body) ?: return null
        val name = m.groupValues[1]
        val rawParams = m.groupValues[2]
        val rawRet = m.groupValues[3].trim()
        val hasBrace = m.groupValues[4] == "{"

        val javaRet = if (rawRet.isEmpty() || rawRet == "Unit") "void" else mapKotlinType(rawRet)
        val javaParams = if (rawParams.isBlank()) "" else {
            rawParams.split(",").joinToString(", ") { param ->
                val parts = param.trim().split(":").map { it.trim() }
                if (parts.size == 2) "${mapKotlinType(parts[1])} ${parts[0]}" else param.trim()
            }
        }

        val visibility = if (name == "onCreate" || hasOverrideAnnotation) "protected " else "public "
        val prefix = if (hasOverrideAnnotation) "@Override " else ""
        val brace = if (hasBrace) " {" else ""
        return "$indent$prefix$visibility$javaRet $name($javaParams)$brace"
    }

    private fun convertValVar(line: String): String {
        val indent = line.takeWhile { it.isWhitespace() }
        val trimmed = line.trim()

        // val/var x: Type = expr
        val typedRegex = Regex("""^(val|var)\s+([A-Za-z_][A-Za-z0-9_]*)\s*:\s*([A-Za-z0-9_.<>?]+)\s*=\s*(.+)$""")
        typedRegex.find(trimmed)?.let { m ->
            val kind = m.groupValues[1]
            val name = m.groupValues[2]
            val type = mapKotlinType(m.groupValues[3])
            val rhs = m.groupValues[4]
            val mod = if (kind == "val") "final " else ""
            return "$indent$mod$type $name = $rhs"
        }

        // val/var x = expr (simple type inference)
        val inferredRegex = Regex("""^(val|var)\s+([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.+)$""")
        inferredRegex.find(trimmed)?.let { m ->
            val kind = m.groupValues[1]
            val name = m.groupValues[2]
            val rhs = m.groupValues[3]
            val inferredType = inferJavaType(rhs)
            val mod = if (kind == "val") "final " else ""
            return "$indent$mod$inferredType $name = $rhs"
        }

        return line
    }

    private fun inferJavaType(rhs: String): String {
        val r = rhs.trim().removeSuffix(";")
        return when {
            r.startsWith("\"") -> "String"
            r == "true" || r == "false" -> "boolean"
            r.matches(Regex("""-?\d+""")) -> "int"
            r.matches(Regex("""-?\d+[lL]""")) -> "long"
            r.matches(Regex("""-?\d+\.\d+[fF]""")) -> "float"
            r.matches(Regex("""-?\d+\.\d+""")) -> "double"
            r.startsWith("TextView(") -> "TextView"
            r.startsWith("Button(") -> "Button"
            r.startsWith("LinearLayout(") -> "LinearLayout"
            r.startsWith("ScrollView(") -> "ScrollView"
            r.startsWith("WebView(") -> "WebView"
            r.startsWith("EditText(") -> "EditText"
            r.startsWith("Intent(") -> "Intent"
            r.startsWith("Bundle(") -> "Bundle"
            r.contains("findViewById<") -> {
                Regex("""findViewById<([A-Za-z0-9_.]+)>""").find(r)?.groupValues?.getOrNull(1) ?: "View"
            }
            else -> "Object"
        }
    }

    private fun convertKotlinIdioms(input: String): String {
        var line = input
        // Constructor calls without 'new' for common Android classes
        val androidClasses = listOf(
            "TextView", "Button", "LinearLayout", "ScrollView", "WebView",
            "EditText", "ImageView", "Intent", "Bundle", "ArrayList", "StringBuilder"
        )
        for (cls in androidClasses) {
            line = line.replace(Regex("""(?<!new\s)\b$cls\("""), "new $cls(")
        }
        // findViewById<TextView>(id) -> (TextView) findViewById(id)
        line = line.replace(Regex("""findViewById<([A-Za-z0-9_.]+)>\(([^)]*)\)"""), "($1) findViewById($2)")
        // println(...) -> System.out.println(...)
        line = line.replace(Regex("""\bprintln\("""), "System.out.println(")
        // Simple string templates: "Hello $name" -> "Hello " + name
        line = convertStringTemplates(line)
        // Simple button click lambda: btn.setOnClickListener { expr } -> anonymous OnClickListener
        val clickRegex = Regex("""^(\s*)(.+)\.setOnClickListener\s*\{\s*(.+)\s*\}\s*$""")
        clickRegex.find(line)?.let { m ->
            val ind = m.groupValues[1]
            val target = m.groupValues[2]
            val stmt = appendSemicolonIfNeeded(m.groupValues[3].trim())
            line = "${ind}${target}.setOnClickListener(new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) { $stmt } })"
        }
        return line
    }

    private fun convertStringTemplates(line: String): String {
        if (!line.contains("$") || !line.contains("\"")) return line
        // Replace ${expr} and $ident inside string literals
        var out = line
        out = out.replace(Regex("""\$\{([^}]+)\}"""), "\" + ($1) + \"")
        out = out.replace(Regex("""\$([A-Za-z_][A-Za-z0-9_]*)"""), "\" + $1 + \"")
        // Clean empty "" concatenation artifacts
        out = out.replace("\"\" + ", "").replace(" + \"\"", "")
        return out
    }

    private fun appendSemicolonIfNeeded(line: String): String {
        val t = line.trim()
        if (t.isEmpty() ||
            t.endsWith(";") ||
            t.endsWith("{") ||
            t.endsWith("}") ||
            t.startsWith("@") ||
            t.startsWith("//") ||
            t.startsWith("/*") ||
            t.startsWith("*") ||
            t.startsWith("if ") || t.startsWith("if(") ||
            t.startsWith("else") ||
            t.startsWith("for ") || t.startsWith("for(") ||
            t.startsWith("while ") || t.startsWith("while(")
        ) {
            return line
        }
        return "$line;"
    }

    private fun mapKotlinType(type: String): String {
        val clean = type.removeSuffix("?")
        return when (clean) {
            "Int" -> "int"
            "Long" -> "long"
            "Float" -> "float"
            "Double" -> "double"
            "Boolean" -> "boolean"
            "Char" -> "char"
            "Byte" -> "byte"
            "Short" -> "short"
            "Any" -> "Object"
            "Unit" -> "void"
            else -> clean
        }
    }

    private fun countChar(s: String, ch: Char): Int = s.count { it == ch }
}
