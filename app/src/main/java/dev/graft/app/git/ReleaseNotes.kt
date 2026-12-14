package dev.graft.app.git

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.lib.Constants
import org.eclipse.jgit.lib.ObjectId
import org.eclipse.jgit.revwalk.RevCommit
import org.eclipse.jgit.revwalk.RevWalk

/** Commit subjects since the last release, grouped the way release notes read. */
data class Changelog(
    val added: List<String>,
    val fixed: List<String>,
    val changed: List<String>,
) {
    val isEmpty: Boolean get() = added.isEmpty() && fixed.isEmpty() && changed.isEmpty()
    val total: Int get() = added.size + fixed.size + changed.size
}

/**
 * Turns "what happened since the last tag" into a ready-to-edit `tag -a ... -m ...` command.
 *
 * It deliberately produces a *command for review* rather than creating the tag: you read the notes on your
 * phone, fix a word, and send it yourself (see the console's prefill).
 */
object ReleaseNotes {

    private val NOISE = listOf(
        Regex("^Auto-sync", RegexOption.IGNORE_CASE),
        Regex("^Merge (branch|remote-tracking branch)\\b", RegexOption.IGNORE_CASE),
    )
    private val NEW = Regex(
        "^(add|adds|added|create|creates|created|feat|feature|implement|implements|implemented|introduce|introduces|introduced|new)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val FIXED = Regex(
        "^(fix|fixes|fixed|resolve|resolves|resolved|bug|bugfix|hotfix)\\b",
        RegexOption.IGNORE_CASE,
    )
    /** `feat(ui): thing` / `fix!: thing` -> `thing`. */
    private val CONVENTIONAL_PREFIX = Regex("^\\w+(\\([^)]*\\))?!?:\\s*")

    /**
     * New: Add / Create / feat / Implement / Introduce / New. Fixed: Fix / Resolve / Bug. Changed: the rest.
     * Background-sync commits and "Merge branch" noise are dropped; repeats are collapsed.
     */
    fun categorize(subjects: List<String>): Changelog {
        val added = LinkedHashSet<String>()
        val fixed = LinkedHashSet<String>()
        val changed = LinkedHashSet<String>()
        for (raw in subjects) {
            val subject = raw.trim()
            if (subject.isEmpty() || NOISE.any { it.containsMatchIn(subject) }) continue
            val line = display(subject)
            when {
                FIXED.containsMatchIn(subject) -> fixed.add(line)
                NEW.containsMatchIn(subject) -> added.add(line)
                else -> changed.add(line)
            }
        }
        return Changelog(added.toList(), fixed.toList(), changed.toList())
    }

    private fun display(subject: String): String {
        val stripped = subject.replace(CONVENTIONAL_PREFIX, "").ifBlank { subject }
        return stripped.replaceFirstChar { it.uppercase() }
    }

    /**
     * The next version after [lastTag]: patch bump normally, minor bump when there's anything new, and a
     * pre-release tag (`v1.0.0-rc1`) promotes to its own release (`v1.0.0`). No tags yet -> `v0.1.0`.
     */
    fun suggestNextVersion(lastTag: String?, changelog: Changelog): String {
        if (lastTag == null) return "v0.1.0"
        val m = Regex("^(v?)(\\d+)\\.(\\d+)(?:\\.(\\d+))?(-.*)?$").matchEntire(lastTag) ?: return "v1.0.0"
        val (prefix, major, minor, patch, suffix) = m.destructured
        val ma = major.toInt()
        val mi = minor.toInt()
        val pa = if (patch.isEmpty()) 0 else patch.toInt()
        if (suffix.isNotEmpty()) return "$prefix$ma.$mi.$pa"
        return if (changelog.added.isNotEmpty()) "$prefix$ma.${mi + 1}.0" else "$prefix$ma.$mi.${pa + 1}"
    }

    /** Markdown sections, one per non-empty category - each becomes one `-m` (a paragraph) of the tag message. */
    fun sections(changelog: Changelog): List<String> = buildList {
        fun section(title: String, items: List<String>) {
            if (items.isNotEmpty()) add("## $title\n" + items.joinToString("\n") { "- $it" })
        }
        section("New", changelog.added)
        section("Fixed", changelog.fixed)
        section("Changed", changelog.changed)
    }

    /**
     * `tag -a <version> -m "<version>" -m "## New ..." -m "## Fixed ..."`. The first `-m` is the release
     * title; each later one is a paragraph of the changelog. Every message goes through
     * [ConsoleTokenizer.quote], so quotes and backslashes in commit subjects can't corrupt the command, and the
     * multi-line notes survive being read back by the tokenizer.
     */
    fun buildTagCommand(version: String, changelog: Changelog): String? {
        val body = sections(changelog)
        if (body.isEmpty()) return null
        return buildString {
            append("tag -a ").append(version)
            append(" -m ").append(ConsoleTokenizer.quote(version))
            body.forEach { append(" -m ").append(ConsoleTokenizer.quote(it)) }
        }
    }

    fun summary(lastTag: String?, changelog: Changelog, suggested: String): String {
        val since = if (lastTag != null) "Since $lastTag" else "No tags yet - all commits"
        val parts = listOfNotNull(
            changelog.added.size.takeIf { it > 0 }?.let { "$it new" },
            changelog.fixed.size.takeIf { it > 0 }?.let { "$it fixed" },
            changelog.changed.size.takeIf { it > 0 }?.let { "$it changed" },
        )
        return "$since: ${changelog.total} change${if (changelog.total == 1) "" else "s"} (${parts.joinToString(", ")}). Suggested version: $suggested"
    }
}

/** The raw material for a changelog: the nearest tag below HEAD, and the commit subjects since it. */
data class ReleaseDraft(val lastTag: String?, val subjects: List<String>)

object ReleaseDrafts {
    private const val MAX_COMMITS = 300

    /**
     * Equivalent of `git describe --tags --abbrev=0` followed by `git log <tag>..HEAD`.
     *
     * Tags are *peeled* first (an annotated tag points at a tag object, not a commit), so annotated and
     * lightweight tags are found alike. The nearest tagged ancestor is the first tagged commit met walking back
     * from HEAD; the range since it is then computed exactly (`HEAD` minus everything reachable from the tag),
     * which is more accurate than "stop at the first tag" when branches have been merged in.
     */
    suspend fun collect(git: Git): GitResult<ReleaseDraft> = withContext(Dispatchers.IO) {
        gitTry {
            val repo = git.repository
            val head = repo.resolve("HEAD") ?: return@gitTry ReleaseDraft(null, emptyList())

            val tagsByCommit = HashMap<ObjectId, MutableList<String>>()
            RevWalk(repo).use { walk ->
                repo.refDatabase.getRefsByPrefix(Constants.R_TAGS).forEach { ref ->
                    val peeled = walk.peel(walk.parseAny(ref.objectId))
                    if (peeled is RevCommit) {
                        tagsByCommit.getOrPut(peeled.copy()) { ArrayList() }.add(ref.name.removePrefix(Constants.R_TAGS))
                    }
                }
            }

            var nearest: ObjectId? = null
            var nearestTag: String? = null
            RevWalk(repo).use { walk ->
                walk.markStart(walk.parseCommit(head))
                for (commit in walk) {
                    val names = tagsByCommit[commit.copy()]
                    if (names != null) {
                        nearest = commit.copy()
                        nearestTag = names.maxWithOrNull { a, b -> compareVersionNames(a, b) }
                        break
                    }
                }
            }

            val subjects = ArrayList<String>()
            RevWalk(repo).use { walk ->
                walk.markStart(walk.parseCommit(head))
                nearest?.let { walk.markUninteresting(walk.parseCommit(it)) }
                for (commit in walk) {
                    subjects.add(commit.shortMessage)
                    if (subjects.size >= MAX_COMMITS) break
                }
            }
            ReleaseDraft(nearestTag, subjects)
        }
    }
}
