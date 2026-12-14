package dev.graft.app.ai.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.graft.app.ai.data.FileNode
import dev.graft.app.ai.ui.theme.MonoFamily

/** The node at [path] ("" = the project root), or null if it no longer exists. */
fun findNodeByPath(root: FileNode, path: String): FileNode? {
    if (path.isEmpty()) return root
    var node = root
    for (segment in path.split('/')) {
        node = node.children.firstOrNull { it.name == segment && it.isDirectory } ?: return null
    }
    return node
}

private fun allNodes(node: FileNode, out: MutableList<FileNode> = ArrayList()): MutableList<FileNode> {
    for (c in node.children) {
        out += c
        if (c.isDirectory) allNodes(c, out)
    }
    return out
}

/**
 * Browse one project like a file manager: one folder at a time, a breadcrumb trail to jump back up,
 * and a search that looks through the whole project. Nothing is dumped at once. Opening a file hands
 * off to the code viewer.
 *
 * The current folder lives outside ([path], [onNavigate]) so the system Back button can walk up.
 */
@Composable
fun ProjectExplorer(
    root: FileNode,
    projectName: String,
    path: String,
    onNavigate: (String) -> Unit,
    onOpenFile: (FileNode) -> Unit,
    onRename: (FileNode) -> Unit,
    onDelete: (FileNode) -> Unit,
    modifier: Modifier = Modifier
) {
    var query by remember { mutableStateOf("") }
    // The folder may have been deleted or renamed; fall back to the root rather than showing nothing.
    val folder = findNodeByPath(root, path) ?: root
    val everything = remember(root) { allNodes(root) }
    val q = query.trim()
    val results = remember(q, everything) {
        if (q.isEmpty()) emptyList() else everything.filter { it.path.contains(q, ignoreCase = true) }.take(150)
    }

    Column(modifier) {
        OutlinedTextField(
            value = query, onValueChange = { query = it }, singleLine = true, shape = RoundedCornerShape(14.dp),
            placeholder = { Text("Search files in $projectName") }, leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Default.Clear, "Clear search") } },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
        )

        if (q.isEmpty()) {
            Breadcrumbs(projectName, folder.path, onNavigate)
            HorizontalDivider()
            if (folder.children.isEmpty()) {
                Text("This folder is empty.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(20.dp))
            }
            val sorted = remember(folder) {
                folder.children.sortedWith(compareByDescending<FileNode> { it.isDirectory }.thenBy { it.name.lowercase() })
            }
            LazyColumn(Modifier.fillMaxSize()) {
                items(sorted, key = { it.path }) { node ->
                    ExplorerRow(node, subtitle = null, onClick = { if (node.isDirectory) onNavigate(node.path) else onOpenFile(node) }, onRename = onRename, onDelete = onDelete)
                }
            }
        } else {
            Text(
                if (results.isEmpty()) "No files match \"$q\"." else "${results.size}${if (results.size == 150) "+" else ""} match${if (results.size == 1) "" else "es"}",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )
            HorizontalDivider()
            LazyColumn(Modifier.fillMaxSize()) {
                items(results, key = { it.path }) { node ->
                    ExplorerRow(
                        node, subtitle = node.path.substringBeforeLast('/', "").ifEmpty { null },
                        onClick = { if (node.isDirectory) { query = ""; onNavigate(node.path) } else onOpenFile(node) },
                        onRename = onRename, onDelete = onDelete
                    )
                }
            }
        }
    }
}

@Composable
private fun Breadcrumbs(projectName: String, path: String, onNavigate: (String) -> Unit) {
    val segments = if (path.isEmpty()) emptyList() else path.split('/')
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Crumb(projectName, isLast = segments.isEmpty()) { onNavigate("") }
        segments.forEachIndexed { i, seg ->
            Icon(Icons.Default.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
            Crumb(seg, isLast = i == segments.lastIndex) { onNavigate(segments.take(i + 1).joinToString("/")) }
        }
    }
}

@Composable
private fun Crumb(text: String, isLast: Boolean, onClick: () -> Unit) {
    Text(
        text, style = MaterialTheme.typography.bodyMedium,
        fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Normal,
        color = if (isLast) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
        maxLines = 1,
        modifier = Modifier.clickable(enabled = !isLast, onClick = onClick).padding(horizontal = 6.dp, vertical = 4.dp)
    )
}

@Composable
private fun ExplorerRow(node: FileNode, subtitle: String?, onClick: () -> Unit, onRename: (FileNode) -> Unit, onDelete: (FileNode) -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    val look = fileLook(node.name)
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (node.isDirectory) Icon(Icons.Default.Folder, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(22.dp))
        else Icon(look.first, null, tint = look.second, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Text(node.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, fontFamily = MonoFamily, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (node.isDirectory) {
            Text("${node.children.size}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Icon(Icons.Default.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 10.dp).size(18.dp))
        } else {
            Text(formatBytes(node.sizeBytes), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Box {
                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Default.MoreVert, "File actions", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text("Rename") }, leadingIcon = { Icon(Icons.Default.DriveFileRenameOutline, null) }, onClick = { menuOpen = false; onRename(node) })
                    DropdownMenuItem(text = { Text("Delete") }, leadingIcon = { Icon(Icons.Default.Delete, null) }, onClick = { menuOpen = false; onDelete(node) })
                }
            }
        }
    }
}
