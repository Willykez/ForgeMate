package dev.graft.app.ai.data.workspace

import dev.graft.app.ai.data.FileNode
import dev.graft.app.ai.data.core.Checkpoint
import dev.graft.app.ai.data.core.Patcher
import dev.graft.app.ai.data.organizer.ProjectAnalyzer

/** Operations built on top of any [WorkspaceEngine], so the sandbox and an attached folder behave identically. */
object WorkspaceOps {

    private val BINARY_EXT = setOf("png", "jpg", "jpeg", "gif", "webp", "zip", "jar", "aar", "apk", "so", "ttf", "otf", "woff", "woff2", "pdf", "ico", "mp3", "mp4")

    /** Reads, applies a unique-match edit (tolerant of indentation), writes. Returns a short result for the model. */
    suspend fun patch(engine: WorkspaceEngine, path: String, search: String, replace: String): PatchOutcome {
        val original = engine.readFile(path)
        return when (val r = Patcher.apply(original, search, replace)) {
            is Patcher.Result.Fail -> throw WorkspaceEngine.WorkspaceException(r.message)
            is Patcher.Result.Ok -> {
                engine.writeFile(path, r.text)
                PatchOutcome(
                    "Patched $path at line ${r.line}" + if (r.fuzzy) " (matched ignoring whitespace differences)" else "",
                    before = original, after = r.text
                )
            }
        }
    }

    class PatchOutcome(val message: String, val before: String, val after: String)

    /** grep for the agent: path:line: text, capped so a common word can't flood the context. */
    suspend fun search(engine: WorkspaceEngine, query: String, scope: String = ""): String {
        val q = query.trim()
        if (q.length < 2) return "Error: give a query of at least 2 characters"
        val base = scope.trim().replace('\\', '/').trim('/')
        val hits = ArrayList<String>()
        var scanned = 0
        suspend fun walk(node: FileNode) {
            for (c in node.children) {
                if (hits.size >= 60 || scanned >= 600) return
                if (ProjectAnalyzer.isIgnored(c.path)) continue
                if (c.isDirectory) { walk(c); continue }
                if (base.isNotEmpty() && c.path != base && !c.path.startsWith("$base/")) continue
                if (c.sizeBytes > 300_000 || c.path.substringAfterLast('.', "").lowercase() in BINARY_EXT) continue
                scanned++
                val text = runCatching { engine.readFile(c.path) }.getOrNull() ?: continue
                text.lineSequence().forEachIndexed { i, line ->
                    if (hits.size < 60 && line.contains(q, ignoreCase = true)) hits += "${c.path}:${i + 1}: ${line.trim().take(160)}"
                }
            }
        }
        walk(engine.fileTree())
        return if (hits.isEmpty()) "No matches for \"$q\"." else hits.joinToString("\n") + if (hits.size >= 60) "\n(first 60 matches shown)" else ""
    }

    /** Lets a [Checkpoint] undo its journal through whichever engine the project uses. */
    fun filesOf(engine: WorkspaceEngine) = object : Checkpoint.Files {
        override suspend fun exists(path: String) = engine.fileExists(path)
        override suspend fun write(path: String, content: String) { engine.writeFile(path, content) }
        override suspend fun delete(path: String) { engine.deleteFile(path) }
        override suspend fun move(from: String, to: String) { engine.moveFile(from, to) }
    }
}
