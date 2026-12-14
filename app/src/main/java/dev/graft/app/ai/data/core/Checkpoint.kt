package dev.graft.app.ai.data.core

/** One file-system change the agent made, with exactly what is needed to take it back. */
sealed interface Change {
    /** [before] == null means the file did not exist (so undo = delete it). */
    data class Wrote(val path: String, val before: String?) : Change
    data class Moved(val from: String, val to: String) : Change
    /** [content] == null means it could not be read as text, so it cannot be restored. */
    data class Deleted(val path: String, val content: String?) : Change
}

/**
 * Everything one agent run changed. Undo walks the journal newest-first. Unreadable (binary) deletes are
 * reported as not restorable rather than silently skipped.
 */
class Checkpoint(val id: String, val createdAt: Long = System.currentTimeMillis()) {
    private val journal = ArrayList<Change>()
    private val firstSeen = HashSet<String>()

    val changes: List<Change> get() = journal
    val isEmpty: Boolean get() = journal.isEmpty()

    /** Distinct paths touched (a file written three times counts once). */
    val fileCount: Int
        get() = journal.flatMap {
            when (it) { is Change.Wrote -> listOf(it.path); is Change.Moved -> listOf(it.to); is Change.Deleted -> listOf(it.path) }
        }.toSet().size

    /** Only the FIRST write to a path keeps its "before": later writes would otherwise hide the true original. */
    fun recordWrite(path: String, before: String?) {
        if (firstSeen.add(path)) journal += Change.Wrote(path, before)
    }

    fun recordMove(from: String, to: String) { journal += Change.Moved(from, to) }
    fun recordDelete(path: String, content: String?) { journal += Change.Deleted(path, content) }

    class UndoReport(val restored: Int, val failed: List<String>)

    /** Minimal file operations undo needs, so this class has no Android or engine dependency. */
    interface Files {
        suspend fun exists(path: String): Boolean
        suspend fun write(path: String, content: String)
        suspend fun delete(path: String)
        suspend fun move(from: String, to: String)
    }

    suspend fun undo(files: Files): UndoReport {
        var ok = 0
        val failed = ArrayList<String>()
        for (c in journal.asReversed()) {
            try {
                when (c) {
                    is Change.Wrote -> if (c.before == null) { if (files.exists(c.path)) files.delete(c.path) } else files.write(c.path, c.before)
                    is Change.Moved -> {
                        if (files.exists(c.from)) throw IllegalStateException("${c.from} exists again")
                        files.move(c.to, c.from)
                    }
                    is Change.Deleted -> {
                        if (c.content == null) throw IllegalStateException("${c.path} was not a text file, so it can't be restored")
                        files.write(c.path, c.content)
                    }
                }
                ok++
            } catch (e: Exception) {
                failed += (e.message ?: "undo failed")
            }
        }
        return UndoReport(ok, failed)
    }
}
