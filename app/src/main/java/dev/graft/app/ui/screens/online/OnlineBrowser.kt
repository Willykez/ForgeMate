package dev.graft.app.ui.screens.online

import dev.graft.app.ui.components.ModernLinearProgress
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import android.net.Uri
import android.util.Base64
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.graft.app.data.github.GitHubApi
import dev.graft.app.data.github.GitHubResult
import dev.graft.app.ui.screens.editor.MarkdownPreview
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private data class Entry(val name: String, val path: String, val isDir: Boolean, val size: Long)
private data class Release(val title: String, val notes: String, val url: String)

private sealed interface Page {
    data object Loading : Page
    data class Failed(val message: String) : Page
    data class Folder(val entries: List<Entry>) : Page
    data class Document(val text: String, val markdown: Boolean) : Page
    data class Releases(val list: List<Release>) : Page
    data class Insights(
        val languages: List<Pair<String, Long>>,
        val contributors: List<Pair<String, Int>>,
        val recent: List<Triple<String, String, String>>,
    ) : Page
}

private fun decodeText(json: String): Page {
    val o = JSONObject(json)
    if (o.optString("encoding") != "base64") return Page.Failed("This file is too large to preview.")
    val text = String(Base64.decode(o.getString("content"), Base64.DEFAULT), Charsets.UTF_8)
    if (text.contains('\u0000')) return Page.Failed("Binary files can't be previewed.")
    return Page.Document(text, o.optString("name").endsWith(".md", ignoreCase = true))
}

private fun parseFolder(json: String): Page {
    val a = JSONArray(json)
    val list = (0 until a.length()).map { a.getJSONObject(it) }
        .map { Entry(it.getString("name"), it.getString("path"), it.getString("type") == "dir", it.optLong("size")) }
    return Page.Folder(list.sortedWith(compareBy<Entry> { !it.isDir }.thenBy { it.name.lowercase() }))
}

private fun parseReleases(json: String): Page {
    val a = JSONArray(json)
    return Page.Releases((0 until a.length()).map { a.getJSONObject(it) }.map {
        Release(it.optString("tag_name"), if (it.isNull("body")) "" else it.optString("body"), it.optString("html_url"))
    })
}

/** OctoGit-style browser: read a GitHub repository without cloning it. */
@Composable
fun OnlineBrowser(fullName: String, token: String?, onClose: () -> Unit) {
    var tab by remember { mutableStateOf("Code") }
    var path by remember { mutableStateOf("") }
    var file by remember { mutableStateOf<String?>(null) }
    var page by remember { mutableStateOf<Page>(Page.Loading) }
    var starred by remember { mutableStateOf<Boolean?>(null) }
    var starBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val links = LocalUriHandler.current
    val base = "https://api.github.com/repos/$fullName"
    val starUrl = "https://api.github.com/user/starred/$fullName"

    LaunchedEffect(Unit) {
        if (!token.isNullOrBlank()) {
            starred = when (val r = GitHubApi.http(starUrl, "GET", token)) {
                is GitHubResult.Success -> true
                is GitHubResult.Error -> if (r.message == "Not Found") false else null
            }
        }
    }
    LaunchedEffect(tab, path, file) {
        page = Page.Loading
        if (tab == "Insights") {
            page = loadInsights(base, token)
            return@LaunchedEffect
        }
        val url = when {
            tab == "README" -> "$base/readme"
            tab == "Releases" -> "$base/releases?per_page=20"
            else -> "$base/contents/${Uri.encode(file ?: path, "/")}"
        }
        page = when (val r = GitHubApi.http(url, "GET", token)) {
            is GitHubResult.Error -> Page.Failed(r.message)
            is GitHubResult.Success -> runCatching {
                when {
                    tab == "Releases" -> parseReleases(r.data)
                    tab == "README" || file != null -> decodeText(r.data)
                    else -> parseFolder(r.data)
                }
            }.getOrElse { Page.Failed("Couldn't read GitHub's response.") }
        }
    }

    fun back() {
        when {
            file != null -> file = null
            tab == "Code" && path.isNotEmpty() -> path = path.substringBeforeLast('/', "")
            else -> onClose()
        }
    }

    Dialog(onDismissRequest = { back() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding()) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalIconButton(onClick = { back() }) { Icon(Icons.Filled.ArrowBack, "Back") }
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(fullName.substringBefore('/'), style = MaterialTheme.typography.labelMedium)
                        Text(fullName.substringAfter('/'), style = MaterialTheme.typography.titleLarge,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    starred?.let { on ->
                        FilledTonalIconButton(enabled = !starBusy, onClick = {
                            starBusy = true
                            scope.launch {
                                val r = GitHubApi.http(starUrl, if (on) "DELETE" else "PUT", token, if (on) null else "")
                                if (r is GitHubResult.Success) starred = !on
                                starBusy = false
                            }
                        }) { Icon(if (on) Icons.Filled.Star else Icons.Filled.StarBorder, if (on) "Unstar" else "Star") }
                    }
                    FilledTonalIconButton(onClick = { links.openUri("https://github.com/$fullName") }) {
                        Icon(Icons.Filled.OpenInNew, "Open on GitHub")
                    }
                }
                Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Code", "README", "Releases", "Insights").forEach {
                        FilterChip(selected = tab == it, onClick = { tab = it; file = null }, label = { Text(it) })
                    }
                }
                if (tab == "Code") Text("/" + (file ?: path), Modifier.padding(16.dp, 4.dp), fontFamily = FontFamily.Monospace)
                when (val p = page) {
                    Page.Loading -> ModernLinearProgress(Modifier.fillMaxWidth().padding(16.dp))
                    is Page.Failed -> Text(p.message, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
                    is Page.Folder -> LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(p.entries, key = { it.path }) { e ->
                            Card(Modifier.fillMaxWidth().clickable { if (e.isDir) path = e.path else file = e.path }) {
                                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(if (e.isDir) Icons.Filled.Folder else Icons.Filled.Description, null)
                                    Text(e.name, Modifier.weight(1f).padding(horizontal = 12.dp))
                                    if (!e.isDir) Text("${e.size} B", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                    is Page.Document -> if (p.markdown) MarkdownPreview(p.text) else {
                        val lines = remember(p.text) { p.text.split('\n') }
                        LazyColumn(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()).width(1600.dp),
                            contentPadding = PaddingValues(12.dp)) {
                            itemsIndexed(lines) { i, line ->
                                Text("${(i + 1).toString().padStart(4)}  $line", fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp, softWrap = false)
                            }
                        }
                    }
                    is Page.Insights -> InsightsView(p)
                    is Page.Releases -> LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (p.list.isEmpty()) item { Text("No releases yet.") }
                        items(p.list) { r ->
                            Card(Modifier.fillMaxWidth().clickable { links.openUri(r.url) }) {
                                Column(Modifier.padding(16.dp)) {
                                    Text(r.title, style = MaterialTheme.typography.titleMedium)
                                    Text(r.notes, maxLines = 8, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private suspend fun loadInsights(base: String, token: String?): Page {
    val langs = GitHubApi.http("$base/languages", "GET", token)
    val people = GitHubApi.http("$base/contributors?per_page=8", "GET", token)
    val commits = GitHubApi.http("$base/commits?per_page=12", "GET", token)
    if (langs is GitHubResult.Error && people is GitHubResult.Error && commits is GitHubResult.Error) return Page.Failed(langs.message)
    val languages = runCatching {
        val o = JSONObject((langs as GitHubResult.Success).data)
        o.keys().asSequence().map { it to o.getLong(it) }.sortedByDescending { it.second }.toList()
    }.getOrDefault(emptyList())
    val contributors = runCatching {
        val a = JSONArray((people as GitHubResult.Success).data)
        (0 until a.length()).map { a.getJSONObject(it) }.map { it.getString("login") to it.getInt("contributions") }
    }.getOrDefault(emptyList())
    val recent = runCatching {
        val a = JSONArray((commits as GitHubResult.Success).data)
        (0 until a.length()).map { a.getJSONObject(it).getJSONObject("commit") }.map { c ->
            val who = c.optJSONObject("author")
            Triple(c.getString("message").lineSequence().first(), who?.optString("name").orEmpty(), who?.optString("date").orEmpty().take(10))
        }
    }.getOrDefault(emptyList())
    return Page.Insights(languages, contributors, recent)
}

@Composable
private fun InsightsView(p: Page.Insights) {
    val palette = listOf(0xFF4F8EF7, 0xFFF7B84F, 0xFF5CC98B, 0xFFE5645F, 0xFF9B7BEA, 0xFF3FC1C9, 0xFFE48AB5, 0xFF9AA0A6).map { Color(it) }
    val top = p.languages.take(8)
    val total = p.languages.sumOf { it.second }.coerceAtLeast(1L)
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Text("Languages", style = MaterialTheme.typography.titleMedium) }
        if (top.isEmpty()) item { Text("No language data yet.") } else {
            item {
                Row(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp))) {
                    top.forEachIndexed { i, l -> Box(Modifier.weight(l.second.toFloat().coerceAtLeast(1f)).fillMaxHeight().background(palette[i % palette.size])) }
                }
            }
            items(top.withIndex().toList()) { (i, l) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).background(palette[i % palette.size], CircleShape))
                    Spacer(Modifier.width(8.dp))
                    Text("${l.first}  ${"%.1f".format(l.second * 100.0 / total)}%")
                }
            }
        }
        item { Text("Contributors", style = MaterialTheme.typography.titleMedium) }
        if (p.contributors.isEmpty()) item { Text("No contributor data.") }
        items(p.contributors) { Text("${it.first}  ·  ${it.second} commits") }
        item { Text("Recent activity", style = MaterialTheme.typography.titleMedium) }
        if (p.recent.isEmpty()) item { Text("No recent commits.") }
        items(p.recent) {
            Column {
                Text(it.first, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("${it.second}  ·  ${it.third}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
