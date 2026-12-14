package dev.graft.app.ai.data.core

/** One row of a rendered diff. [oldNo]/[newNo] are 1-based line numbers (null on the side that has none). */
data class DiffLine(val kind: Kind, val text: String, val oldNo: Int?, val newNo: Int?) {
    enum class Kind { SAME, ADD, DEL, SKIP }
}

/**
 * A small, dependency-free line diff: trims the common head/tail, then runs an LCS over the changed
 * middle. Output is trimmed to [context] unchanged lines around each change, with a SKIP marker where
 * lines were hidden. This is what the "Changes" view of an edited file shows.
 */
object LineDiff {

    /** Above this many LCS cells we stop being exact and show the whole middle as one replaced block. */
    private const val MAX_CELLS = 4_000_000L

    private fun lines(s: String?): List<String> {
        if (s.isNullOrEmpty()) return emptyList()
        return s.replace("\r\n", "\n").removeSuffix("\n").split('\n')
    }

    fun diff(old: String?, new: String, context: Int = 3): List<DiffLine> {
        val a = lines(old)
        val b = lines(new)
        var head = 0
        while (head < a.size && head < b.size && a[head] == b[head]) head++
        var tail = 0
        while (tail < a.size - head && tail < b.size - head && a[a.size - 1 - tail] == b[b.size - 1 - tail]) tail++
        val am = a.subList(head, a.size - tail)
        val bm = b.subList(head, b.size - tail)

        val all = ArrayList<DiffLine>(a.size + b.size)
        for (i in 0 until head) all += DiffLine(DiffLine.Kind.SAME, a[i], i + 1, i + 1)
        all += middle(am, bm, head)
        for (k in 0 until tail) {
            val ai = a.size - tail + k
            val bi = b.size - tail + k
            all += DiffLine(DiffLine.Kind.SAME, a[ai], ai + 1, bi + 1)
        }
        return collapse(all, context)
    }

    private fun middle(a: List<String>, b: List<String>, offset: Int): List<DiffLine> {
        val out = ArrayList<DiffLine>()
        if (a.isEmpty() || b.isEmpty() || a.size.toLong() * b.size > MAX_CELLS) {
            a.forEachIndexed { i, t -> out += DiffLine(DiffLine.Kind.DEL, t, offset + i + 1, null) }
            b.forEachIndexed { i, t -> out += DiffLine(DiffLine.Kind.ADD, t, null, offset + i + 1) }
            return out
        }
        val n = a.size
        val m = b.size
        val lcs = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) {
            lcs[i][j] = if (a[i] == b[j]) lcs[i + 1][j + 1] + 1 else maxOf(lcs[i + 1][j], lcs[i][j + 1])
        }
        var i = 0
        var j = 0
        while (i < n && j < m) {
            when {
                a[i] == b[j] -> { out += DiffLine(DiffLine.Kind.SAME, a[i], offset + i + 1, offset + j + 1); i++; j++ }
                lcs[i + 1][j] >= lcs[i][j + 1] -> { out += DiffLine(DiffLine.Kind.DEL, a[i], offset + i + 1, null); i++ }
                else -> { out += DiffLine(DiffLine.Kind.ADD, b[j], null, offset + j + 1); j++ }
            }
        }
        while (i < n) { out += DiffLine(DiffLine.Kind.DEL, a[i], offset + i + 1, null); i++ }
        while (j < m) { out += DiffLine(DiffLine.Kind.ADD, b[j], null, offset + j + 1); j++ }
        return out
    }

    private fun collapse(all: List<DiffLine>, context: Int): List<DiffLine> {
        if (all.none { it.kind != DiffLine.Kind.SAME }) return emptyList()
        val keep = BooleanArray(all.size)
        for (i in all.indices) if (all[i].kind != DiffLine.Kind.SAME) {
            for (k in maxOf(0, i - context)..minOf(all.lastIndex, i + context)) keep[k] = true
        }
        val out = ArrayList<DiffLine>()
        var hidden = 0
        for (i in all.indices) {
            if (keep[i]) {
                if (hidden > 0) { out += DiffLine(DiffLine.Kind.SKIP, "$hidden unchanged line${if (hidden == 1) "" else "s"}", null, null); hidden = 0 }
                out += all[i]
            } else hidden++
        }
        if (hidden > 0) out += DiffLine(DiffLine.Kind.SKIP, "$hidden unchanged line${if (hidden == 1) "" else "s"}", null, null)
        return out
    }

    /** "+12 −3" for the header badge, or "no changes". */
    fun stat(old: String?, new: String): String {
        if (old == null) return "+${lines(new).size}"
        val d = diff(old, new, 0)
        val add = d.count { it.kind == DiffLine.Kind.ADD }
        val del = d.count { it.kind == DiffLine.Kind.DEL }
        return if (add == 0 && del == 0) "no changes" else "+$add −$del"
    }
}
