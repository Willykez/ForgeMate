@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.graft.app.ui.screens.importzip

import dev.graft.app.ui.components.LiquidOutlinedButton
import dev.graft.app.ui.components.LiquidTonalButton
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.Icons
import androidx.compose.ui.state.ToggleableState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.platform.LocalClipboardManager
import dev.graft.app.ui.components.ModernLinearProgress
import dev.graft.app.ui.components.LiquidButton
import dev.graft.app.ui.components.GlassTextField
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.graft.app.App
import dev.graft.app.ui.components.GlassSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipFile

/** A ZIP that reached the app: shared to it, opened with it, or picked in Settings. */
object IncomingFile {
    var uri by mutableStateOf<Uri?>(null)
        private set

    fun handle(intent: Intent?) {
        if (intent == null) return
        val isZip = intent.type?.contains("zip") == true
        val found = when (intent.action) {
            Intent.ACTION_SEND -> if (isZip) stream(intent) else null
            Intent.ACTION_VIEW -> if (isZip) intent.data else null
            else -> null
        }
        if (found != null) uri = found
    }

    fun set(value: Uri?) { uri = value }
    fun clear() { uri = null }

    @Suppress("DEPRECATION")
    private fun stream(i: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else i.getParcelableExtra(Intent.EXTRA_STREAM)
}

internal enum class Change { NEW, CHANGED, SAME }
internal data class ZipItem(val entry: String, val target: String, val size: Long, val change: Change)
internal class ZipPlan(val items: List<ZipItem>, val root: String?, val skipped: Int)
internal class ExtractResult(val written: Int, val failed: Int, val added: Int, val updated: Int, val created: List<File>, val backups: List<Pair<File, File>>)

private const val MAX_ZIP_BYTES = 300L * 1024 * 1024
private val secretName = Regex("(^|/)(\\.env(\\..*)?|id_rsa|id_ed25519|.*\\.(pem|p12|jks|keystore))$")
private val secretText = Regex(
    "ghp_[A-Za-z0-9]{36}|github_pat_[A-Za-z0-9_]{20,}|AKIA[0-9A-Z]{16}|-----BEGIN (RSA |EC |OPENSSH |DSA )?PRIVATE KEY-----|xox[baprs]-[A-Za-z0-9-]{10,}|sk-[A-Za-z0-9]{32,}",
)
private val binary = setOf("png", "jpg", "jpeg", "gif", "webp", "zip", "jar", "so", "apk", "ttf", "otf", "woff", "woff2", "ico", "pdf", "mp3", "mp4", "aar")
private val junkDirs = setOf("node_modules", "build", ".gradle", ".idea", "__pycache__", ".next", ".dart_tool", ".cxx", "Pods", ".venv", "venv")

private fun ignored(n: String) =
    n.startsWith("__MACOSX/") || "/__MACOSX/" in n || n.endsWith(".DS_Store") || n.startsWith(".git/") || "/.git/" in n

private fun isJunk(rel: String) = rel.split('/').any { it in junkDirs } || rel.endsWith(".iml") || rel.endsWith("local.properties")

private fun crc(f: File): Long {
    val c = CRC32()
    f.inputStream().use { s -> val b = ByteArray(8192); while (true) { val n = s.read(b); if (n < 0) break; c.update(b, 0, n) } }
    return c.value
}

/** Copies the shared file into the app's cache so it can be read in any order. */
private fun copyToCache(context: Context, uri: Uri): File {
    val out = File(context.cacheDir, "import.zip")
    var total = 0L
    context.contentResolver.openInputStream(uri)?.use { input ->
        out.outputStream().use { o ->
            val b = ByteArray(16384)
            while (true) {
                val n = input.read(b); if (n < 0) break
                total += n; if (total > MAX_ZIP_BYTES) error("This ZIP is larger than 300 MB")
                o.write(b, 0, n)
            }
        }
    } ?: error("Couldn't open the file")
    return out
}

/** Entries that look like they hold passwords or keys, found once per ZIP. */
private fun findRisky(zip: File): Set<String> = ZipFile(zip).use { z ->
    z.entries().asSequence().filter { !it.isDirectory && !ignored(it.name) }.filter { e ->
        secretName.containsMatchIn(e.name) ||
            (e.size in 1..512_000 && e.name.substringAfterLast('.', "") !in binary &&
                runCatching { secretText.containsMatchIn(z.getInputStream(e).bufferedReader().readText()) }.getOrDefault(false))
    }.map { it.name }.toSet()
}

internal fun analyze(zip: File, repoDir: File, strip: Boolean, sub: String, skipJunk: Boolean): ZipPlan = ZipFile(zip).use { z ->
    val usable = z.entries().asSequence().filter { !it.isDirectory }.take(20_000)
        .filter { !ignored(it.name) && !it.name.startsWith("/") && ".." !in it.name.split('/') }.toList()
    val root = usable.map { it.name.substringBefore('/', "") }.toSet().singleOrNull()
        ?.takeIf { it.isNotEmpty() && usable.all { e -> e.name.contains('/') } }
    val prefix = sub.trim().trim('/')
    var skipped = 0
    val items = usable.mapNotNull { e ->
        val rel = if (strip && root != null) e.name.removePrefix("$root/") else e.name
        if (skipJunk && isJunk(rel)) { skipped++; return@mapNotNull null }
        val target = listOf(prefix, rel).filter { it.isNotEmpty() }.joinToString("/")
        val existing = File(repoDir, target)
        val change = when {
            !existing.exists() -> Change.NEW
            existing.length() == e.size && crc(existing) == e.crc -> Change.SAME
            else -> Change.CHANGED
        }
        ZipItem(e.name, target, e.size, change)
    }
    ZipPlan(items.sortedBy { it.target }, root, skipped)
}

/** Writes the chosen files. Anything it overwrites is backed up first, so it can be undone. */
private fun extract(zip: File, repoDir: File, items: List<ZipItem>, undoDir: File, onProgress: (Int) -> Unit): ExtractResult {
    var failed = 0
    var added = 0
    var updated = 0
    val created = mutableListOf<File>()
    val backups = mutableListOf<Pair<File, File>>()
    val base = repoDir.canonicalFile
    ZipFile(zip).use { z ->
        items.forEachIndexed { index, i ->
            try {
                val entry = z.getEntry(i.entry) ?: return@forEachIndexed
                if (".git" in i.target.split('/')) { failed++; return@forEachIndexed }
                val out = File(base, i.target).canonicalFile
                require(out.path.startsWith(base.path + File.separator)) { "unsafe path" }
                out.parentFile?.let { if (!it.isDirectory && !it.mkdirs()) error("can't create folder") }
                if (out.exists()) {
                    val copy = File(undoDir, i.target).also { it.parentFile?.mkdirs() }
                    out.copyTo(copy, overwrite = true)
                    backups += copy to out
                    updated++
                } else {
                    created += out
                    added++
                }
                z.getInputStream(entry).use { input -> out.outputStream().use { input.copyTo(it) } }
            } catch (e: Exception) {
                failed++
            }
            onProgress(index + 1)
        }
    }
    return ExtractResult(added + updated, failed, added, updated, created, backups)
}

/** Puts every overwritten file back and removes the ones that were created. */
private fun undo(r: ExtractResult) {
    r.backups.forEach { (backup, original) -> runCatching { backup.copyTo(original, overwrite = true) } }
    r.created.forEach { f ->
        runCatching { f.delete() }
        var dir = f.parentFile
        while (dir != null && dir.isDirectory && dir.list().isNullOrEmpty() && dir.name != ".git") {
            val up = dir.parentFile; if (!dir.delete()) break; dir = up
        }
    }
}

/** A compact line diff (old to new) with one line of context, capped so it stays readable. */
private fun diffFor(zip: File, item: ZipItem, repoDir: File): List<String> = ZipFile(zip).use { z ->
    val entry = z.getEntry(item.entry) ?: return@use listOf("Not found in the ZIP")
    if (entry.size > 200_000 || item.entry.substringAfterLast('.', "") in binary) return@use listOf("Too large or not a text file to compare")
    val new = z.getInputStream(entry).bufferedReader().readText().lines()
    val oldFile = File(repoDir, item.target)
    val old = if (oldFile.exists() && oldFile.length() < 200_000) oldFile.readText().lines() else emptyList()
    if (old.size > 1500 || new.size > 1500) return@use listOf("Too many lines to compare here")
    val t = Array(old.size + 1) { IntArray(new.size + 1) }
    for (i in old.indices.reversed()) for (j in new.indices.reversed())
        t[i][j] = if (old[i] == new[j]) t[i + 1][j + 1] + 1 else maxOf(t[i + 1][j], t[i][j + 1])
    val out = mutableListOf<Pair<Char, String>>()
    var i = 0; var j = 0
    while (i < old.size || j < new.size) when {
        i < old.size && j < new.size && old[i] == new[j] -> { out += ' ' to old[i]; i++; j++ }
        j < new.size && (i == old.size || t[i][j + 1] >= t[i + 1][j]) -> { out += '+' to new[j]; j++ }
        else -> { out += '-' to old[i]; i++ }
    }
    val keep = BooleanArray(out.size) { k -> out[k].first != ' ' || (k > 0 && out[k - 1].first != ' ') || (k + 1 < out.size && out[k + 1].first != ' ') }
    val lines = out.indices.filter { keep[it] }.map { "${out[it].first} ${out[it].second}" }
    if (lines.isEmpty()) listOf("No differences") else lines.take(120) + if (lines.size > 120) listOf("… ${lines.size - 120} more lines") else emptyList()
}

private class ZipMeta(val root: String?, val children: Set<String>)

/** The single top folder all files sit in (if any), and the names directly inside it. */
private fun zipMeta(zip: File): ZipMeta = ZipFile(zip).use { z ->
    val names = z.entries().asSequence().filter { !it.isDirectory && !ignored(it.name) }.map { it.name }.take(20_000).toList()
    val root = names.map { it.substringBefore('/', "") }.toSet().singleOrNull()?.takeIf { it.isNotEmpty() && names.all { n -> n.contains('/') } }
    ZipMeta(root, if (root == null) emptySet() else names.map { it.removePrefix("$root/").substringBefore('/') }.toSet())
}

private fun cleanName(s: String) = s.lowercase().removeSuffix(".zip").replace(Regex("\\s*\\(\\d+\\)$"), "").replace(Regex("[-_](main|master|release|latest|source)$"), "")

/** Repositories named like the ZIP file or its top folder. Only a single clear match is picked for you. */
private fun matchingRepos(repos: List<dev.graft.app.data.db.entity.RepoEntity>, zipName: String, root: String?) =
    listOfNotNull(cleanName(zipName), root?.let { cleanName(it) }).filter { it.length >= 3 }.let { keys -> repos.filter { r -> r.name.lowercase() in keys } }

/**
 * Should the top folder be removed? Yes when it is just a wrapper: named like the repository or the
 * ZIP, a GitHub "-main" download, or the repository already has what is inside it but not the folder.
 * When unsure, keep the folder: one extra folder is easy to spot, files scattered into the root are not.
 */
private fun shouldStrip(meta: ZipMeta, repoDir: File, repoName: String, zipName: String): Boolean {
    val root = meta.root ?: return false
    val low = root.lowercase()
    if (cleanName(root) == repoName.lowercase() || cleanName(root) == cleanName(zipName) || low.endsWith("-main") || low.endsWith("-master")) return true
    val existing = repoDir.list()?.toSet().orEmpty()
    val overlap = meta.children.count { it in existing }
    return overlap > 0 && root !in existing
}

@Composable
fun ImportZipHost() {
    val uri = IncomingFile.uri ?: return
    ImportZipSheet(uri) { IncomingFile.clear() }
}

@Composable
private fun ImportZipSheet(uri: Uri, onClose: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as App
    val clipboard = LocalClipboardManager.current
    val repos by app.repoRepository.allRepos.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    var repoId by rememberSaveable { mutableStateOf(-1L) }
    var sub by rememberSaveable { mutableStateOf("") }
    var strip by rememberSaveable { mutableStateOf(true) }
    var skipJunk by rememberSaveable { mutableStateOf(true) }
    var zip by remember { mutableStateOf<File?>(null) }
    var risky by remember { mutableStateOf<Set<String>>(emptySet()) }
    var plan by remember { mutableStateOf<ZipPlan?>(null) }
    var chosen by remember { mutableStateOf<Set<String>?>(null) }
    var expanded by remember { mutableStateOf<Set<String>?>(null) }
    var comparing by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var done by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<ExtractResult?>(null) }
    // Never falls back to "the first repository": a wrong guess would write into the wrong project.
    val repo = repos.firstOrNull { it.id == repoId }
    var meta by remember { mutableStateOf<ZipMeta?>(null) }
    var matchNote by remember { mutableStateOf<String?>(null) }
    val zipName = uri.lastPathSegment?.substringAfterLast('/') ?: "ZIP"

    LaunchedEffect(uri) {
        runCatching { withContext(Dispatchers.IO) { copyToCache(context, uri).let { Triple(it, findRisky(it), zipMeta(it)) } } }
            .onSuccess { zip = it.first; risky = it.second; meta = it.third }
            .onFailure { problem = it.message ?: "Couldn't read this ZIP" }
    }
    LaunchedEffect(meta, repos) {
        val m = meta ?: return@LaunchedEffect
        if (repoId == -1L) matchingRepos(repos, zipName, m.root).singleOrNull()?.let { repoId = it.id; matchNote = "Chosen because its name matches this ZIP. Change it if that's wrong." }
    }
    LaunchedEffect(repo?.id, meta) {
        val m = meta ?: return@LaunchedEffect
        val r = repo ?: return@LaunchedEffect
        if (m.root != null) strip = withContext(Dispatchers.IO) { shouldStrip(m, File(r.fullSavePath), r.name, zipName) }
    }
    LaunchedEffect(zip, repo?.id, strip, sub, skipJunk) {
        val z = zip ?: return@LaunchedEffect
        val r = repo ?: return@LaunchedEffect
        runCatching { withContext(Dispatchers.IO) { analyze(z, File(r.fullSavePath), strip, sub, skipJunk) } }
            .onSuccess { p ->
                plan = p
                if (chosen == null) chosen = p.items.filter { it.entry !in risky }.map { it.entry }.toSet()
                if (expanded == null) expanded = if (p.items.size <= 60) p.items.map { it.target.substringBefore('/', "(root)") }.toSet() else emptySet()
            }
            .onFailure { problem = "This doesn't look like a valid ZIP." }
    }

    GlassSheet(onDismissRequest = { if (!busy) onClose() }) {
        val p = plan
        val picked = chosen ?: emptySet()
        val open = expanded ?: emptySet()
        val toWrite = p?.items?.filter { it.entry in picked && it.change != Change.SAME }.orEmpty()
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Extract ZIP into a repository", style = MaterialTheme.typography.titleLarge)
            Text(zipName, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            val res = result
            when {
                res != null -> {
                    Text("Extracted ${res.written} file(s) into ${repo?.name}", style = MaterialTheme.typography.titleMedium)
                    Text("${res.added} new  ·  ${res.updated} updated" + if (res.failed > 0) "  ·  ${res.failed} failed" else "")
                    Text("Next: open the repository's Changes tab, review, and commit.", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LiquidTonalButton(onClick = {
                            clipboard.setText(AnnotatedString("Import $zipName: ${res.added} added, ${res.updated} updated"))
                            Toast.makeText(context, "Commit message copied", Toast.LENGTH_SHORT).show()
                        }) { Text("Copy commit message") }
                        LiquidOutlinedButton(onClick = {
                            scope.launch { withContext(Dispatchers.IO) { undo(res) }; Toast.makeText(context, "Undone", Toast.LENGTH_SHORT).show(); onClose() }
                        }) { Text("Undo") }
                    }
                    LiquidButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text("Done") }
                }
                problem != null -> Text(problem!!, color = MaterialTheme.colorScheme.error)
                repos.isEmpty() -> Text("Add a repository first, then import the ZIP.")
                repo == null -> {
                    Text("Which repository should these files go into?", style = MaterialTheme.typography.titleMedium)
                    Text("Nothing is written until you choose one and tap Extract.", style = MaterialTheme.typography.bodySmall)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(repos, key = { it.id }) { r -> FilterChip(selected = false, onClick = { repoId = r.id }, label = { Text(r.name) }) }
                    }
                }
                p == null -> ModernLinearProgress(Modifier.fillMaxWidth())
                else -> {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(repos, key = { it.id }) { r ->
                            FilterChip(selected = r.id == repo?.id, onClick = { repoId = r.id }, label = { Text(r.name) })
                        }
                    }
                    Text(
                        "Writes into: ${repo.name}" + (sub.trim().trim('/').takeIf { it.isNotEmpty() }?.let { " / $it" } ?: ""),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    matchNote?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    GlassTextField(sub, { sub = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Folder inside the repository (optional)") })
                    if (p.root != null) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Remove the top folder \"${p.root}/\" (detected automatically)", Modifier.weight(1f))
                        Switch(checked = strip, onCheckedChange = { strip = it })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Skip build and dependency folders", Modifier.weight(1f))
                        Switch(checked = skipJunk, onCheckedChange = { skipJunk = it })
                    }
                    val new = p.items.count { it.change == Change.NEW }
                    val changed = p.items.count { it.change == Change.CHANGED }
                    val same = p.items.count { it.change == Change.SAME }
                    Text(
                        "$new new  ·  $changed overwrite  ·  $same identical" + (if (p.skipped > 0) "  ·  ${p.skipped} skipped" else "") +
                            (if (risky.isNotEmpty()) "  ·  ${risky.size} need attention" else ""),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { chosen = p.items.filter { it.entry !in risky }.map { it.entry }.toSet() }) { Text("Select all safe") }
                        TextButton(onClick = { chosen = p.items.filter { it.change == Change.CHANGED && it.entry !in risky }.map { it.entry }.toSet() }) { Text("Only changes") }
                        TextButton(onClick = { chosen = emptySet() }) { Text("None") }
                    }
                    val groups = remember(p) { p.items.groupBy { it.target.substringBefore('/', "(root)") }.toSortedMap() }
                    var shown = 0
                    LazyColumn(Modifier.heightIn(max = 340.dp)) {
                        groups.forEach { (folder, list) ->
                            item(key = "g:$folder") {
                                val on = list.count { it.entry in picked }
                                Row(Modifier.fillMaxWidth().clickable { expanded = if (folder in open) open - folder else open + folder }, verticalAlignment = Alignment.CenterVertically) {
                                    TriStateCheckbox(
                                        state = when (on) { 0 -> ToggleableState.Off; list.size -> ToggleableState.On; else -> ToggleableState.Indeterminate },
                                        onClick = { chosen = if (on == list.size) picked - list.map { it.entry }.toSet() else picked + list.map { it.entry } },
                                    )
                                    Text(if (folder == "(root)") "Project root" else "$folder/", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                                    Text("$on / ${list.size}", style = MaterialTheme.typography.labelSmall)
                                    Icon(if (folder in open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null)
                                }
                            }
                            if (folder in open) items(list.take(400), key = { it.entry }) { item ->
                                val danger = item.entry in risky
                                Column(Modifier.fillMaxWidth().padding(start = 12.dp)) {
                                    Row(Modifier.fillMaxWidth().clickable { chosen = if (item.entry in picked) picked - item.entry else picked + item.entry }, verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(item.entry in picked, { chosen = if (it) picked + item.entry else picked - item.entry })
                                        Column(Modifier.weight(1f)) {
                                            Text(item.target, fontFamily = FontFamily.Monospace, fontSize = 12.sp, maxLines = 2)
                                            Text(
                                                when (item.change) { Change.NEW -> "New file"; Change.CHANGED -> "Overwrites the existing file"; Change.SAME -> "Identical, will be skipped" } +
                                                    (if (danger) "  ·  may contain a secret" else "") + "  ·  ${item.size} B",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = when {
                                                    danger -> MaterialTheme.colorScheme.error
                                                    item.change == Change.CHANGED -> MaterialTheme.colorScheme.tertiary
                                                    item.change == Change.NEW -> MaterialTheme.colorScheme.primary
                                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                            )
                                        }
                                        if (item.change != Change.SAME) TextButton(onClick = { comparing = if (comparing == item.entry) null else item.entry }) {
                                            Text(if (comparing == item.entry) "Hide" else if (item.change == Change.CHANGED) "Compare" else "View")
                                        }
                                    }
                                    if (comparing == item.entry) {
                                        val lines by produceState<List<String>?>(null, item.entry, zip, repo?.id) {
                                            val z = zip; val r = repo
                                            value = if (z != null && r != null) withContext(Dispatchers.IO) { runCatching { diffFor(z, item, File(r.fullSavePath)) }.getOrElse { listOf("Couldn't compare") } } else null
                                        }
                                        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                                            Column(Modifier.padding(8.dp).heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                                                if (lines == null) ModernLinearProgress(Modifier.fillMaxWidth()) else lines!!.forEach { l ->
                                                    Text(
                                                        l, fontFamily = FontFamily.Monospace, fontSize = 11.sp, softWrap = false,
                                                        color = when { l.startsWith("+ ") -> MaterialTheme.colorScheme.primary; l.startsWith("- ") -> MaterialTheme.colorScheme.error; else -> MaterialTheme.colorScheme.onSurface },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (busy) ModernLinearProgress(progress = { if (toWrite.isEmpty()) 0f else done.toFloat() / toWrite.size }, modifier = Modifier.fillMaxWidth())
                    LiquidButton(
                        enabled = !busy && repo != null && toWrite.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        onClick = {
                            val z = zip ?: return@LiquidButton
                            val r = repo ?: return@LiquidButton
                            busy = true; done = 0
                            scope.launch {
                                val undoDir = File(context.cacheDir, "undo-${System.currentTimeMillis()}")
                                val res = withContext(Dispatchers.IO) { extract(z, File(r.fullSavePath), toWrite, undoDir) { done = it } }
                                busy = false
                                result = res
                            }
                        },
                    ) { Text(if (busy) "Extracting $done of ${toWrite.size}…" else "Extract ${toWrite.size} file(s) into ${repo?.name ?: "…"}") }
                }
            }
        }
    }
}
