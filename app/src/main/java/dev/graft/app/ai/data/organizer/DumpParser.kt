package dev.graft.app.ai.data.organizer

/** One file found inside a pasted dump. [guessed] means its name was inferred, so the user should check it. */
data class DetectedFile(
    val path: String,
    val content: String,
    val language: String?,
    val guessed: Boolean
)

/**
 * Splits a big pasted blob into files WITHOUT a model: it recognises the ways people actually label
 * files when they paste code (markdown fences with a file name, "// File: x" comments, "=== x ===" and
 * "### x" separators, <file path="x"> tags, a bold or backticked name above a code block) and falls
 * back to naming unlabeled code from what it contains. The result is only a proposal: the Import tab
 * lets the user fix names and tick files off before anything is written.
 */
object DumpParser {

    private val KNOWN_EXT = setOf(
        "kt", "kts", "java", "py", "js", "jsx", "ts", "tsx", "mjs", "html", "htm", "css", "scss", "xml", "json",
        "md", "txt", "yml", "yaml", "toml", "gradle", "properties", "sh", "bat", "sql", "c", "h", "cpp", "hpp",
        "cs", "go", "rs", "swift", "dart", "php", "rb", "svg", "gitignore", "env", "cfg", "ini", "lock", "pro"
    )
    private val SPECIAL_NAMES = setOf("Dockerfile", "Makefile", "LICENSE", "Procfile", "Gemfile", "CMakeLists.txt", ".gitignore", ".env")

    private val FENCE = Regex("^\\s*(`{3,}|~{3,})\\s*([^\\n]*)$")
    private val PATHISH = Regex("^[\\w.@+\\-/\\\\]+$")

    /** The file name written on a marker line, or null if the line isn't one. */
    private fun markerName(raw: String): String? {
        val line = raw.trim()
        if (line.isEmpty() || line.length > 200) return null
        val patterns = listOf(
            Regex("^(?:=+|-{3,}|\\*{3,}|#{1,6})\\s*(?:file(?:name)?\\s*[:\\-]\\s*)?(.+?)\\s*(?:=+|-{3,}|\\*{3,}|#{0,6})$", RegexOption.IGNORE_CASE),
            Regex("^(?://|#|--|;|/\\*|<!--)\\s*(?:file(?:name)?|path)\\s*[:=\\-]\\s*(.+?)\\s*(?:\\*/|-->)?$", RegexOption.IGNORE_CASE),
            Regex("^(?:file(?:name)?|path)\\s*[:=]\\s*(.+)$", RegexOption.IGNORE_CASE),
            Regex("^\\*\\*(.+?)\\*\\*:?$"),
            Regex("^`([^`]+)`:?$"),
            Regex("^\\[(.+?)]:?$"),
            Regex("^(\\S+):$")
        )
        for (p in patterns) {
            val m = p.find(line) ?: continue
            val candidate = clean(m.groupValues[1])
            if (looksLikePath(candidate)) return candidate
        }
        return null
    }

    private fun clean(s: String): String =
        s.trim().trim('`', '*', '"', '\'', '=', '-', '#', ' ', '[', ']', '(', ')').replace('\\', '/').removePrefix("./").trimStart('/')

    fun looksLikePath(s: String): Boolean {
        if (s.isBlank() || s.length > 160 || ".." in s.split('/') || !PATHISH.matches(s)) return false
        val name = s.substringAfterLast('/')
        if (name in SPECIAL_NAMES) return true
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in KNOWN_EXT && name.length > ext.length + 1
    }

    private class Buffer(var name: String?, var lang: String? = null) {
        var fenced = false
        val lines = ArrayList<String>()
        fun text() = lines.joinToString("\n").trim('\n')
    }

    fun parse(raw: String): List<DetectedFile> {
        val src = raw.replace("\r\n", "\n").replace('\r', '\n')
        if (src.isBlank()) return emptyList()
        val xml = parseXmlTags(src)
        if (xml.isNotEmpty()) return finish(xml)

        val out = ArrayList<Buffer>()
        var cur = Buffer(null)
        var pending: String? = null
        var inFence = false
        var fenceMarker = ""

        fun flushLoose() {
            if (cur.text().isNotBlank()) out += cur
            cur = Buffer(null)
        }

        for (line in src.split('\n')) {
            val fence = FENCE.find(line)
            if (!inFence) {
                if (fence != null) {
                    flushLoose()
                    inFence = true
                    fenceMarker = fence.groupValues[1]
                    val info = fence.groupValues[2].trim()
                    cur = Buffer(fenceName(info) ?: pending, fenceLang(info)).also { it.fenced = true }
                    pending = null
                    continue
                }
                val name = markerName(line)
                if (name != null) {
                    flushLoose()
                    pending = name
                    cur = Buffer(name)
                    continue
                }
                cur.lines += line
            } else {
                if (fence != null && fence.groupValues[1].startsWith(fenceMarker.take(3)) && fence.groupValues[2].isBlank()) {
                    inFence = false
                    out += cur
                    cur = Buffer(null)
                    continue
                }
                cur.lines += line
            }
        }
        if (cur.text().isNotBlank()) out += cur
        return finish(out)
    }

    /** <file path="a/B.kt">…</file> or <file name="…">, as some chat exports produce. */
    private fun parseXmlTags(src: String): List<Buffer> {
        val re = Regex("<file\\s+(?:path|name)\\s*=\\s*[\"']([^\"']+)[\"']\\s*>\\n?([\\s\\S]*?)</file>", RegexOption.IGNORE_CASE)
        return re.findAll(src).map { m -> Buffer(clean(m.groupValues[1])).also { it.lines += m.groupValues[2].trim('\n').split('\n') } }.toList()
    }

    /** ```kotlin title="Main.kt"   ```kotlin:src/Main.kt   ```kt Main.kt   ```Main.kt */
    private fun fenceName(info: String): String? {
        if (info.isBlank()) return null
        Regex("(?:title|file(?:name)?|path)\\s*=\\s*[\"']?([^\"'\\s]+)", RegexOption.IGNORE_CASE).find(info)?.let {
            clean(it.groupValues[1]).takeIf { looksLikePath(it) }?.let { n -> return n }
        }
        for (token in info.split(Regex("[\\s:]+"))) clean(token).takeIf { looksLikePath(it) }?.let { return it }
        return null
    }

    private fun fenceLang(info: String): String? {
        val first = info.split(Regex("[\\s:{]+")).firstOrNull().orEmpty().lowercase()
        return first.takeIf { it.isNotBlank() && !looksLikePath(first) }
    }

    // ------------------------------------------------------------------ naming

    private fun finish(buffers: List<Buffer>): List<DetectedFile> {
        val used = HashSet<String>()
        var counter = 0
        val files = ArrayList<DetectedFile>()
        // When the paste has any structure (names or code fences), loose unlabeled text between the
        // blocks is chat prose ("Here is the app."), not a file. A paste with no structure at all is
        // treated as one file.
        val structured = buffers.any { it.name != null || it.fenced }
        for (b in if (structured) buffers.filter { it.name != null || it.fenced } else buffers) {
            var text = b.text()
            if (text.isBlank()) continue
            var name = b.name
            var guessed = false
            if (name == null) {
                // A first-line comment can carry the name: "// src/Main.kt" or "# file: util.py"
                val first = text.lineSequence().first()
                val fromComment = Regex("^(?://|#|--|/\\*|<!--)\\s*(?:file(?:name)?\\s*[:=]\\s*)?([\\w./\\\\-]+\\.[A-Za-z0-9]{1,8})\\s*(?:\\*/|-->)?$", RegexOption.IGNORE_CASE).find(first.trim())
                    ?.let { clean(it.groupValues[1]) }?.takeIf { looksLikePath(it) }
                if (fromComment != null) {
                    name = fromComment
                    text = text.lines().drop(1).joinToString("\n").trim('\n')
                }
            }
            val lang = b.lang?.let(::langFromHint) ?: guessLanguage(text)
            if (name == null) {
                name = inferName(text, lang, ++counter)
                guessed = true
            } else if (!name.substringAfterLast('/').contains('.') && name.substringAfterLast('/') !in SPECIAL_NAMES) {
                name += "." + extFor(lang)
            }
            val base: String = name ?: "file${++counter}.txt"
            var unique = base
            var n = 2
            while (!used.add(unique)) {
                unique = base.substringBeforeLast('.', base) + "_" + n++ + base.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
            }
            files += DetectedFile(unique, text, lang, guessed)
        }
        return files
    }

    private fun langFromHint(h: String): String? = when (h.lowercase()) {
        "kt", "kotlin", "kts" -> "kotlin"
        "java" -> "java"
        "py", "python" -> "python"
        "js", "javascript", "jsx", "node" -> "javascript"
        "ts", "typescript", "tsx" -> "typescript"
        "html" -> "html"
        "css", "scss" -> "css"
        "json" -> "json"
        "xml" -> "xml"
        "yml", "yaml" -> "yaml"
        "sh", "bash", "shell" -> "bash"
        "md", "markdown" -> "markdown"
        "sql" -> "sql"
        "gradle", "groovy" -> "gradle"
        "toml" -> "toml"
        else -> null
    }

    fun guessLanguage(t: String): String? = when {
        Regex("(?m)^\\s*package\\s+[\\w.]+\\s*$").containsMatchIn(t) && Regex("\\b(fun|val|var|object|data class)\\b").containsMatchIn(t) -> "kotlin"
        Regex("(?m)^\\s*package\\s+[\\w.]+;").containsMatchIn(t) || Regex("\\bpublic\\s+(class|interface|enum)\\b").containsMatchIn(t) -> "java"
        Regex("(?m)^\\s*(def|class)\\s+\\w+.*:\\s*$").containsMatchIn(t) || Regex("(?m)^(import|from)\\s+[\\w.]+(\\s+import\\b.*)?$").containsMatchIn(t) && !t.contains(";") -> "python"
        t.trimStart().startsWith("<?xml") || t.contains("<manifest") || t.contains("<resources") -> "xml"
        Regex("(?is)<!doctype html|<html[\\s>]").containsMatchIn(t) -> "html"
        t.trimStart().let { it.startsWith("{") || it.startsWith("[") } && runCatching { kotlinx.serialization.json.Json.parseToJsonElement(t) }.isSuccess -> "json"
        Regex("(?m)^\\s*[.#]?[\\w-]+(\\s*[.#>][\\w-]+)*\\s*\\{[^}]*:[^}]*;").containsMatchIn(t) -> "css"
        Regex("\\b(const|let|function|=>|require\\(|import .* from)").containsMatchIn(t) -> "javascript"
        t.trimStart().startsWith("#!") && (t.contains("bash") || t.contains("sh")) -> "bash"
        Regex("(?m)^#{1,6}\\s+\\S").containsMatchIn(t) -> "markdown"
        else -> null
    }

    private fun extFor(lang: String?) = when (lang) {
        "kotlin" -> "kt"; "java" -> "java"; "python" -> "py"; "javascript" -> "js"; "typescript" -> "ts"
        "html" -> "html"; "css" -> "css"; "json" -> "json"; "xml" -> "xml"; "yaml" -> "yml"; "bash" -> "sh"
        "markdown" -> "md"; "sql" -> "sql"; "gradle" -> "gradle"; "toml" -> "toml"; else -> "txt"
    }

    private fun inferName(text: String, lang: String?, n: Int): String {
        val ext = extFor(lang)
        if (lang == "kotlin" || lang == "java") {
            val cls = Regex("(?m)^(?:(?:public|internal|private|open|abstract|final|sealed|data|enum)\\s+)*(?:class|interface|object|enum class|record)\\s+([A-Z]\\w*)").find(text)?.groupValues?.get(1)
            if (cls != null) return "$cls.$ext"
        }
        if (lang == "xml" && text.contains("<manifest")) return "AndroidManifest.xml"
        return when (lang) {
            "html" -> if (n == 1) "index.html" else "page$n.html"
            "css" -> "styles.css"
            "javascript" -> "script.js"
            "python" -> "main.py"
            "markdown" -> "README.md"
            "json" -> "data.json"
            "gradle" -> "build.gradle"
            else -> "file$n.$ext"
        }
    }

    /**
     * Optionally arranges Kotlin/Java files that have no folder into their package folders
     * (src/main/kotlin/com/example/Foo.kt), so a flat paste becomes a real source tree.
     */
    fun arrangeByPackage(files: List<DetectedFile>): List<DetectedFile> = files.map { f ->
        val ext = f.path.substringAfterLast('.', "")
        if (f.path.contains('/') || (ext != "kt" && ext != "java")) f else {
            val pkg = Regex("(?m)^\\s*package\\s+([\\w.]+)").find(f.content)?.groupValues?.get(1)
            val root = if (ext == "java") "src/main/java" else "src/main/kotlin"
            f.copy(path = if (pkg != null) "$root/${pkg.replace('.', '/')}/${f.path}" else "$root/${f.path}")
        }
    }
}
