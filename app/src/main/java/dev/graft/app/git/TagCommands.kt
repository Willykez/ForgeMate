package dev.graft.app.git

/**
 * The pure logic behind the console's `tag` and `push` commands: argument parsing, version ordering, glob
 * matching, and - the interesting one - deciding which refspecs a `push` should send. None of it touches
 * JGit, so each rule is covered by a plain unit test.
 */

// ---------------------------------------------------------------------------------------------- tag

/** Parsed `git tag ...` arguments. See [parseTagArgs]. */
data class TagArgs(
    val delete: Boolean = false,
    val list: Boolean = false,
    val force: Boolean = false,
    val annotate: Boolean = false,
    /** Every `-m`, in order. */
    val messages: List<String> = emptyList(),
    /** `-n[<num>]`: how many lines of each tag's annotation to show in a listing. */
    val noteLines: Int? = null,
    val positionals: List<String> = emptyList(),
    val error: String? = null,
) {
    /** The first `-m` is the title, later ones the body; git joins them with a blank line between. */
    val message: String get() = messages.joinToString("\n\n")

    /** `-a`, or any `-m` at all, makes a real tag object (tagger, date, message) rather than a bare pointer. */
    val isAnnotated: Boolean get() = annotate || messages.isNotEmpty()

    val name: String? get() = positionals.getOrNull(0)

    /** Optional second positional: the commit to tag (default HEAD). */
    val target: String? get() = positionals.getOrNull(1)
}

/**
 * Handles long options (`--message`, `--message=...`, `--annotate`, `--delete`, `--list`, `--force`), short
 * options, and short-option clusters like `-am "msg"`. A short `-m` takes the rest of its cluster as the value
 * (`-mfoo`) or else the next argument.
 */
fun parseTagArgs(args: List<String>): TagArgs {
    var delete = false; var list = false; var force = false; var annotate = false
    var noteLines: Int? = null
    val messages = ArrayList<String>()
    val positionals = ArrayList<String>()
    var i = 0
    fun fail(message: String) = TagArgs(error = message)

    while (i < args.size) {
        val a = args[i]
        when {
            a == "--message" -> {
                val v = args.getOrNull(i + 1) ?: return fail("option --message requires a value")
                messages.add(v); i++
            }
            a.startsWith("--message=") -> messages.add(a.removePrefix("--message="))
            a == "--annotate" -> annotate = true
            a == "--delete" -> delete = true
            a == "--list" -> list = true
            a == "--force" -> force = true
            a.startsWith("--") -> return fail("unknown option $a")
            a.length > 1 && a.startsWith("-") -> {
                var j = 1
                while (j < a.length) {
                    when (val ch = a[j]) {
                        'a' -> annotate = true
                        'd' -> delete = true
                        'l' -> list = true
                        'f' -> force = true
                        'm' -> {
                            val rest = a.substring(j + 1)
                            if (rest.isNotEmpty()) messages.add(rest)
                            else {
                                val v = args.getOrNull(i + 1) ?: return fail("option -m requires a value")
                                messages.add(v); i++
                            }
                            j = a.length
                        }
                        'n' -> {
                            noteLines = a.substring(j + 1).toIntOrNull() ?: 1
                            list = true
                            j = a.length
                        }
                        else -> return fail("unknown option -$ch")
                    }
                    j++
                }
            }
            else -> positionals.add(a)
        }
        i++
    }
    return TagArgs(delete, list, force, annotate, messages, noteLines, positionals)
}

/**
 * Orders names the way people expect versions to read: `v1.2.9` before `v1.2.10`, and a pre-release
 * (`v1.0.0-rc1`) before its release (`v1.0.0`). Plain alphabetical gets both wrong.
 */
fun compareVersionNames(a: String, b: String): Int {
    fun chunks(s: String): List<String> {
        val out = ArrayList<String>()
        var i = 0
        while (i < s.length) {
            val digit = s[i].isDigit()
            var j = i
            while (j < s.length && s[j].isDigit() == digit) j++
            out.add(s.substring(i, j))
            i = j
        }
        return out
    }
    val ca = chunks(a)
    val cb = chunks(b)
    val common = minOf(ca.size, cb.size)
    for (k in 0 until common) {
        val x = ca[k]
        val y = cb[k]
        if (x == y) continue
        val numeric = x.first().isDigit() && y.first().isDigit()
        if (numeric) {
            val nx = x.trimStart('0')
            val ny = y.trimStart('0')
            if (nx.length != ny.length) return nx.length.compareTo(ny.length)
            val c = nx.compareTo(ny)
            if (c != 0) return c
        } else {
            val c = x.compareTo(y)
            if (c != 0) return c
        }
    }
    if (ca.size == cb.size) return 0
    // One is a prefix of the other. A trailing "-rc1" style suffix means "before the release".
    val longer = if (ca.size > cb.size) ca else cb
    val extraIsPrerelease = longer[common].startsWith("-")
    val longerIsA = ca.size > cb.size
    return if (extraIsPrerelease) { if (longerIsA) -1 else 1 } else { if (longerIsA) 1 else -1 }
}

/** `*` and `?` globbing, as `git tag -l 'v1.*'` expects. */
fun globToRegex(glob: String): Regex {
    val sb = StringBuilder()
    for (c in glob) {
        when (c) {
            '*' -> sb.append(".*")
            '?' -> sb.append('.')
            else -> sb.append(Regex.escape(c.toString()))
        }
    }
    return Regex("^$sb$")
}

// ---------------------------------------------------------------------------------------------- push

/** What exists locally, so the planner can tell a tag argument from a branch argument. */
data class PushContext(
    val tags: Set<String>,
    val branches: Set<String>,
    val remotes: Set<String>,
    val currentBranch: String?,
)

/**
 * @property refSpecs  empty means "plain push": let the engine use its default (the current branch). Tags are
 *                     never part of a plain push.
 */
data class PushPlan(
    val remote: String,
    val refSpecs: List<String>,
    val force: Boolean,
    val error: String? = null,
) {
    val includesTags: Boolean get() = refSpecs.any { it.contains("refs/tags/") }
    val deletes: Boolean get() = refSpecs.any { it.startsWith(":") }
}

private val VERSION_LIKE = Regex("""^v?\d""")

/**
 * Turns `push` arguments into refspecs.
 *
 * - Plain `push` / `push origin`: no refspecs - the current branch only; **tags are not sent**.
 * - `push origin v1.2.0`: if `refs/tags/v1.2.0` exists locally it is a tag, and the refspec is
 *   `refs/tags/v1.2.0:refs/tags/v1.2.0`. Tags are checked **before** branches, because a repo can have both
 *   and "I just made that tag" is overwhelmingly what the person meant.
 * - `push origin main`: `refs/heads/main:refs/heads/main`. `HEAD` means the current branch.
 * - `push --tags`: every tag (all of `refs/tags`), together with the current branch when no ref was named.
 * - `push --delete origin v1.2.0`: `:refs/tags/v1.2.0` (or the branch equivalent).
 * - Anything containing `:` or starting with `refs/` is passed through for people who know what they want.
 */
fun planPush(args: List<String>, ctx: PushContext): PushPlan {
    val flags = args.filter { it.startsWith("-") }
    val positionals = args.filter { !it.startsWith("-") }
    val force = "--force" in flags || "-f" in flags
    val withTags = "--tags" in flags
    val delete = "--delete" in flags || "-d" in flags

    var remote = "origin"
    var refs = positionals
    if (positionals.isNotEmpty()) {
        val first = positionals.first()
        if (first in ctx.remotes || positionals.size >= 2) {
            remote = first
            refs = positionals.drop(1)
        }
    }

    fun headsSpec(branch: String) = "refs/heads/$branch:refs/heads/$branch"
    val specs = ArrayList<String>()
    for (ref in refs) {
        when {
            delete -> when {
                ref.startsWith(":") -> specs.add(ref)
                ref.startsWith("refs/") -> specs.add(":$ref")
                ref in ctx.tags -> specs.add(":refs/tags/$ref")
                ref in ctx.branches -> specs.add(":refs/heads/$ref")
                VERSION_LIKE.containsMatchIn(ref) -> specs.add(":refs/tags/$ref")   // already deleted locally, still on the remote
                else -> return PushPlan(remote, emptyList(), force,
                    "not sure whether '$ref' is a tag or a branch on the remote - write refs/tags/$ref or refs/heads/$ref")
            }
            ref.contains(':') -> specs.add(ref)
            ref.startsWith("refs/") -> specs.add("$ref:$ref")
            ref == "HEAD" && ctx.currentBranch != null -> specs.add(headsSpec(ctx.currentBranch))
            ref in ctx.tags -> specs.add("refs/tags/$ref:refs/tags/$ref")
            ref in ctx.branches -> specs.add(headsSpec(ref))
            else -> return PushPlan(remote, emptyList(), force,
                "src refspec '$ref' does not match any local tag or branch")
        }
    }
    if (withTags && !delete) {
        if (specs.isEmpty() && ctx.currentBranch != null) specs.add(headsSpec(ctx.currentBranch))
        specs.add("refs/tags/*:refs/tags/*")
    }
    return PushPlan(remote, specs, force)
}

/** Readable label for a refspec, used in the push summary. */
fun describeRefSpec(spec: String): String = when {
    spec == "refs/tags/*:refs/tags/*" -> "all tags"
    spec.startsWith(":refs/tags/") -> "deleted tag ${spec.removePrefix(":refs/tags/")}"
    spec.startsWith(":refs/heads/") -> "deleted branch ${spec.removePrefix(":refs/heads/")}"
    spec.startsWith("refs/tags/") -> "tag ${spec.removePrefix("refs/tags/").substringBefore(':')}"
    spec.startsWith("refs/heads/") -> "branch ${spec.removePrefix("refs/heads/").substringBefore(':')}"
    else -> spec
}
