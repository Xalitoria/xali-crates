package com.xalitoria.crates.editor

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension

/** Extracted class-level KDoc and per-field documentation map for one model class. */
data class ClassDocs(val doc: String, val fields: Map<String, FieldDocs>, val supertypes: List<String> = [])

/** Extracted KDoc text and optional source-literal default for a single model field. */
data class FieldDocs(val doc: String, val default: String?)

/**
 * Reads KDoc comments and literal default expressions of schema model classes out of Kotlin source files.
 * Kept identical across `menu/editor` and `crates/editor` (verified by `scripts/xali verify`).
 *
 * Classes are keyed by their serial name (`@SerialName` when present, otherwise their qualified name).
 * When multiple classes share a serial name (for example an action and a condition), pass [base] to disambiguate.
 */
class SourceDocs(private val classes: Map<String, List<ClassDocs>>) {
    /** Returns the docs for [serialName], optionally filtered by supertype [base]. */
    fun find(serialName: String, base: String? = null): ClassDocs? =
        classes[serialName]?.let { candidates ->
            if (base == null) candidates.firstOrNull() else candidates.firstOrNull { base in it.supertypes }
        }

    companion object {
        private val DECLARATION = Regex("""\b(class|interface|object)\s+(\w+)""")
        private val ANNOTATION = Regex("""@\w+(\([^)]*\))?""")
        private val WHITESPACE = Regex("""\s+""")
        private val MODIFIERS = setOf(
            "data", "sealed", "enum", "abstract", "open", "internal",
            "private", "public", "fun", "annotation", "value",
        )
        private val SERIAL_NAME = Regex("""@SerialName\("([^"]+)"\)""")
        private val KDOC_BLOCK = Regex("""/\*\*.*?\*/""", RegexOption.DOT_MATCHES_ALL)
        private val BLOCK_COMMENT = Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL)
        private val PARAM_DECL = Regex("""\b(?:val|var)\s+(\w+)\s*:\s*(.+?)(?:=(.*))?$""", RegexOption.DOT_MATCHES_ALL)
        private val LINK = Regex("""(?<!`)\[([A-Za-z_][\w.]*)](?!\()""")

        /** Scans every `.kt` file under [roots], skipping roots that do not exist. */
        fun scan(vararg roots: Path): SourceDocs {
            val found = mutableMapOf<String, MutableList<ClassDocs>>()
            for (root in roots) {
                if (!Files.exists(root)) continue
                Files.walk(root).use { paths ->
                    paths.filter { it.extension == "kt" }.forEach { file ->
                        for ([serialName, docs] in scanFile(Files.readString(file))) {
                            found.getOrPut(serialName) { mutableListOf() } += docs
                        }
                    }
                }
            }
            return SourceDocs(found)
        }

        internal fun scanFile(text: String): List<Pair<String, ClassDocs>> {
            val lines = text.split('\n')
            val pkg = lines.firstOrNull { it.startsWith("package ") }?.removePrefix("package ")?.trim().orEmpty()
            val result = mutableListOf<Pair<String, ClassDocs>>()
            val stack = ArrayDeque<Pair<String, Int>>()
            var index = 0
            while (index < lines.size) {
                val line = lines[index]
                val match = DECLARATION.find(line)
                val before = match?.let { line.substring(0, it.range.first).replace(ANNOTATION, " ").trim() }
                val isDeclaration = match != null && before!!.split(WHITESPACE).all { it.isEmpty() || it in MODIFIERS } &&
                    line.trimStart().let { !it.startsWith("//") && !it.startsWith("*") && !it.startsWith("/*") }
                if (!isDeclaration) {
                    index++
                    continue
                }
                val indent = line.length - line.trimStart().length
                while (stack.isNotEmpty() && stack.last().second >= indent) stack.removeLast()
                val name = match.groupValues[2]
                stack.addLast(name to indent)

                val [doc, annotations] = leadingComment(lines, index)
                val serialName = SERIAL_NAME.find(line)?.groupValues?.get(1)
                    ?: SERIAL_NAME.find(annotations)?.groupValues?.get(1)
                    ?: (listOf(pkg) + stack.map { it.first }).filter { it.isNotEmpty() }.joinToString(".")

                val open = line.indexOf('(', match.range.last)
                var rest = line.substring(match.range.last)
                val fields = if (open >= 0) {
                    val [body, end, tail] = balanced(lines, index, open)
                    index = end
                    rest = tail
                    parameters(body)
                } else emptyMap()
                val supertypes: List<String> = rest.indexOf(':').takeIf { it >= 0 }
                    ?.let { colon ->
                        rest.substring(colon + 1).substringBefore('{').split(',')
                            .map { it.trim().substringBefore('<').substringBefore('(').trim() }
                            .filter { it.isNotEmpty() }
                    } ?: []
                result += serialName to ClassDocs(doc, fields, supertypes)
                index++
            }
            return result
        }

        private fun leadingComment(lines: List<String>, at: Int): Pair<String, String> {
            var i = at - 1
            val annotations = StringBuilder()
            while (i >= 0 && lines[i].trim().startsWith("@")) {
                annotations.append(lines[i]).append(' ')
                i--
            }
            if (i < 0 || !lines[i].trim().endsWith("*/")) return "" to annotations.toString()
            var start = i
            while (start >= 0 && !lines[start].contains("/**")) start--
            if (start < 0) return "" to annotations.toString()
            return clean(lines.subList(start, i + 1).joinToString("\n")) to annotations.toString()
        }

        /** Extracts the primary constructor parameter list, ignoring strings, block comments, and `//` line comments. */
        private fun balanced(lines: List<String>, from: Int, column: Int): Triple<String, Int, String> {
            val body = StringBuilder()
            var depth = 0
            var inString = false
            var inBlockComment = false
            var lineIndex = from
            var col = column
            while (lineIndex < lines.size) {
                val text = lines[lineIndex]
                while (col < text.length) {
                    val c = text[col]
                    when {
                        inBlockComment -> {
                            body.append(c)
                            if (c == '*' && text.getOrNull(col + 1) == '/') {
                                body.append('/')
                                col++
                                inBlockComment = false
                            }
                        }
                        inString -> {
                            if (c == '\\') {
                                body.append(c)
                                col++
                                if (col < text.length) body.append(text[col])
                            } else {
                                body.append(c)
                                if (c == '"') inString = false
                            }
                        }
                        c == '/' && text.getOrNull(col + 1) == '/' -> break // Skip `//` line comment to end of line.
                        c == '/' && text.getOrNull(col + 1) == '*' -> { inBlockComment = true; body.append(c) }
                        c == '"' -> { inString = true; body.append(c) }
                        c == '(' -> { depth++; if (depth > 1) body.append(c) }
                        c == ')' -> {
                            depth--
                            if (depth == 0) return Triple(body.toString(), lineIndex, text.substring(col + 1))
                            body.append(c)
                        }
                        else -> body.append(c)
                    }
                    col++
                }
                body.append('\n')
                lineIndex++
                col = 0
            }
            return Triple(body.toString(), lines.lastIndex, "")
        }

        /** Splits a parameter list at top-level commas outside brackets, strings, and comments. */
        private fun parameters(body: String): Map<String, FieldDocs> {
            val parts = mutableListOf<String>()
            val current = StringBuilder()
            var depth = 0
            var inString = false
            var inComment = false
            var inLineComment = false
            var i = 0
            while (i < body.length) {
                val c = body[i]
                when {
                    inLineComment -> if (c == '\n') { inLineComment = false; current.append(c) }
                    inComment -> {
                        current.append(c)
                        if (c == '*' && body.getOrNull(i + 1) == '/') {
                            current.append('/')
                            i++
                            inComment = false
                        }
                    }
                    inString -> {
                        current.append(c)
                        if (c == '\\') {
                            i++
                            current.append(body.getOrNull(i) ?: ' ')
                        } else if (c == '"') {
                            inString = false
                        }
                    }
                    c == '/' && body.getOrNull(i + 1) == '/' -> { inLineComment = true; i++ }
                    c == '/' && body.getOrNull(i + 1) == '*' -> { inComment = true; current.append(c) }
                    c == '"' -> { inString = true; current.append(c) }
                    c in "([{<" -> { depth++; current.append(c) }
                    c in ")]}" -> { depth--; current.append(c) }
                    c == '>' && body.getOrNull(i - 1) != '-' -> { depth--; current.append(c) }
                    c == ',' && depth == 0 -> { parts += current.toString(); current.clear() }
                    else -> current.append(c)
                }
                i++
            }
            if (current.isNotBlank()) parts += current.toString()

            val result = mutableMapOf<String, FieldDocs>()
            for (part in parts) {
                val comment = KDOC_BLOCK.find(part)
                val serial = SERIAL_NAME.find(part)?.groupValues?.get(1)
                val rest = part.replace(BLOCK_COMMENT, " ")
                val decl = PARAM_DECL.find(rest) ?: continue
                val fieldDocs = FieldDocs(
                    doc = comment?.let { clean(it.value) }.orEmpty(),
                    default = decl.groupValues[3].trim().ifEmpty { null },
                )
                result[decl.groupValues[1]] = fieldDocs
                if (serial != null) result[serial] = fieldDocs
            }
            return result
        }

        /** Formats a KDoc block into Markdown paragraphs, preserving fenced code blocks and bullet lists, with `[Name]` links converted to inline code. */
        internal fun clean(block: String): String {
            val lines = block.lines().map(::stripDocLine)
            val blocks = mutableListOf<String>()
            val current = StringBuilder()
            var inFence = false
            val fenceLines = mutableListOf<String>()
            val listItems = mutableListOf<StringBuilder>()

            fun flushParagraph() {
                if (current.isNotEmpty()) {
                    blocks += convertLinks(current.toString())
                    current.clear()
                }
            }

            fun flushList() {
                if (listItems.isNotEmpty()) {
                    blocks += listItems.joinToString("\n") { convertLinks(it.toString()) }
                    listItems.clear()
                }
            }

            for (line in lines) {
                val trimmed = line.trim()
                if (inFence) {
                    fenceLines += line
                    if (trimmed.startsWith("```")) {
                        blocks += fenceLines.joinToString("\n")
                        fenceLines.clear()
                        inFence = false
                    }
                    continue
                }
                if (trimmed.startsWith("```")) {
                    flushParagraph()
                    flushList()
                    inFence = true
                    fenceLines += trimmed
                    continue
                }
                if (trimmed.isEmpty()) {
                    flushParagraph()
                    flushList()
                    continue
                }
                if (trimmed.startsWith("- ")) {
                    flushParagraph()
                    listItems += StringBuilder(trimmed)
                } else if (listItems.isNotEmpty()) {
                    listItems.last().append(' ').append(trimmed)
                } else {
                    if (current.isNotEmpty()) current.append(' ')
                    current.append(trimmed)
                }
            }
            if (fenceLines.isNotEmpty()) blocks += fenceLines.joinToString("\n")
            flushParagraph()
            flushList()
            return blocks.joinToString("\n\n")
        }

        private fun stripDocLine(raw: String): String {
            var s = raw.trimStart()
            val isOpen = s.startsWith("/**")
            if (isOpen) s = s.removePrefix("/**")
            if (s.trimEnd().endsWith("*/")) s = s.trimEnd().removeSuffix("*/")
            if (isOpen) return s.trim()
            if (s.startsWith("*")) {
                s = s.removePrefix("*")
                if (s.startsWith(" ")) s = s.removePrefix(" ")
            }
            return s.trimEnd()
        }

        private fun convertLinks(text: String): String = LINK.replace(text) { m -> "`${m.groupValues[1]}`" }
    }
}
