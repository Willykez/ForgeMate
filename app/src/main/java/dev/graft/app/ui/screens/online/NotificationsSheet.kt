@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.graft.app.ui.screens.online

import dev.graft.app.ui.components.ModernLinearProgress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.graft.app.data.github.GitHubApi
import dev.graft.app.data.github.GitHubResult
import dev.graft.app.ui.components.AppCard
import dev.graft.app.ui.components.GlassSheet
import kotlinx.coroutines.launch
import org.json.JSONArray

private data class Note(
    val id: String, val title: String, val repo: String, val type: String,
    val reason: String, val unread: Boolean, val updated: String, val url: String,
)

private const val NOTIFICATIONS_API = "https://api.github.com/notifications"

/** Turns a GitHub API address for an issue, pull request or commit into the page you'd open in a browser. */
private fun webUrl(api: String?, repo: String): String {
    if (api.isNullOrBlank() || api.contains("/releases/")) return "https://github.com/$repo"
    return api.replace("https://api.github.com/repos/", "https://github.com/")
        .replace("/pulls/", "/pull/").replace("/commits/", "/commit/")
}

private fun parseNotes(json: String): List<Note> {
    val a = JSONArray(json)
    return (0 until a.length()).map { a.getJSONObject(it) }.map {
        val subject = it.getJSONObject("subject")
        val repo = it.getJSONObject("repository").getString("full_name")
        Note(
            id = it.getString("id"), title = subject.getString("title"), repo = repo,
            type = subject.optString("type"), reason = it.optString("reason").replace('_', ' '),
            unread = it.optBoolean("unread"), updated = it.optString("updated_at"),
            url = webUrl(if (subject.isNull("url")) null else subject.optString("url"), repo),
        )
    }
}

/** Your GitHub inbox: unread first, tap to open on GitHub and mark as read. */
@Composable
fun NotificationsSheet(token: String?, onClose: () -> Unit) {
    var notes by remember { mutableStateOf<List<Note>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val links = LocalUriHandler.current

    LaunchedEffect(reload) {
        error = null
        when (val r = GitHubApi.http("$NOTIFICATIONS_API?per_page=50", "GET", token)) {
            is GitHubResult.Error -> error = r.message
            is GitHubResult.Success -> runCatching { notes = parseNotes(r.data) }
                .onFailure { error = "Couldn't read GitHub's response." }
        }
    }

    GlassSheet(onDismissRequest = onClose) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Notifications", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(
                    enabled = notes?.any { it.unread } == true,
                    onClick = { scope.launch { GitHubApi.http(NOTIFICATIONS_API, "PUT", token, "{}"); reload++ } },
                ) { Text("Mark all read") }
            }
            val list = notes
            val problem = error
            when {
                problem != null -> Text(
                    "$problem. The token needs the notifications or repo permission.",
                    color = MaterialTheme.colorScheme.error,
                )
                list == null -> ModernLinearProgress(Modifier.fillMaxWidth())
                list.isEmpty() -> Text("You're all caught up.")
                else -> LazyColumn(Modifier.heightIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(list, key = { it.id }) { n ->
                        AppCard(
                            Modifier.fillMaxWidth(),
                            accent = if (n.unread) MaterialTheme.colorScheme.primary else null,
                            onClick = {
                                links.openUri(n.url)
                                scope.launch {
                                    GitHubApi.http("$NOTIFICATIONS_API/threads/${n.id}", "PATCH", token, "")
                                    notes = notes?.map { if (it.id == n.id) it.copy(unread = false) else it }
                                }
                            },
                        ) {
                            Column(Modifier.padding(14.dp)) {
                                Text(n.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "${n.repo}  ·  ${n.type}  ·  ${n.reason}  ·  ${n.updated.take(10)}",
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
