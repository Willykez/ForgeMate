package dev.graft.app.ai.ui.components

import androidx.compose.material.icons.filled.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.ListAlt
import androidx.compose.material.icons.filled.QuestionAnswer
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.graft.app.ai.data.ToolChip
import dev.graft.app.ai.data.ToolRegistry
import dev.graft.app.ai.data.ToolStatus
import dev.graft.app.ai.ui.theme.ErrorRed
import dev.graft.app.ai.ui.theme.MonoFamily
import dev.graft.app.ai.ui.theme.SuccessGreen

/**
 * One tool call in an assistant turn. A file write is shown as its code (live while it's being
 * written, then a preview you can expand); anything else is a compact one-line row, so a long
 * agent run reads like a clean activity log instead of a stack of heavy cards.
 */
@Composable
fun ActionCard(chip: ToolChip, modifier: Modifier = Modifier, onAnswer: (String) -> Unit = {}) {
    when (chip.toolName) {
        ToolRegistry.WRITE_FILE, ToolRegistry.PATCH_FILE -> WriteFileCard(chip, modifier)
        ToolRegistry.ASK_USER -> QuestionCard(chip, modifier, onAnswer)
        ToolRegistry.PROPOSE_PLAN -> PlanCard(chip, modifier, onAnswer)
        else -> ToolLine(chip, modifier)
    }
}

@Composable
private fun WriteFileCard(chip: ToolChip, modifier: Modifier) {
    val path = chip.path.orEmpty()
    val name = path.substringAfterLast('/').ifBlank { "file" }
    val dir = path.substringBeforeLast('/', "").ifBlank { null }
    val writing = chip.status == ToolStatus.RUNNING && chip.isStreaming
    val verb = when {
        chip.status == ToolStatus.ERROR -> "Failed"
        writing -> if (chip.toolName == ToolRegistry.PATCH_FILE) "Patching" else "Writing"
        chip.status == ToolStatus.RUNNING -> "Saving"
        chip.toolName == ToolRegistry.PATCH_FILE -> "Patched"
        chip.isNewFile == false -> "Edited"
        else -> "Created"
    }
    CodeCard(
        code = chip.content.orEmpty(),
        language = languageFromPath(path),
        title = name,
        subtitle = dir,
        verb = verb,
        live = writing,
        isError = chip.status == ToolStatus.ERROR,
        errorText = chip.detail,
        showShare = false, // already saved in the project
        collapseWhenDone = true, // live progress while writing, then just the header row
        badge = if (chip.status == ToolStatus.DONE) chip.detail else null,
        before = chip.before.takeIf { chip.status == ToolStatus.DONE },
        modifier = modifier
    )
}

private fun iconFor(toolName: String): ImageVector = when (toolName) {
    ToolRegistry.READ_FILE -> Icons.Default.Visibility
    ToolRegistry.LIST_FILES -> Icons.Default.ListAlt
    ToolRegistry.ZIP_PROJECT -> Icons.Default.FolderZip
    ToolRegistry.MOVE_FILE -> Icons.AutoMirrored.Filled.ArrowForward
    ToolRegistry.DELETE_FILE -> Icons.Default.Delete
    ToolRegistry.SEARCH_FILES -> Icons.Default.Search
    "git_command" -> Icons.Default.Terminal
    "build_errors", "list_workflow_runs", "rerun_failed_jobs", "run_workflow" -> Icons.Default.Build
    "list_pull_requests", "get_pull_request", "create_pull_request", "merge_pull_request" -> Icons.Default.AccountTree
    "list_releases", "generate_release_notes", "create_release" -> Icons.Default.RocketLaunch
    else -> Icons.Default.Description
}

private fun labelFor(toolName: String, status: ToolStatus): String {
    val done = status != ToolStatus.RUNNING
    return when (toolName) {
        ToolRegistry.READ_FILE -> if (done) "Read" else "Reading"
        ToolRegistry.LIST_FILES -> if (done) "Listed" else "Listing"
        ToolRegistry.ZIP_PROJECT -> if (done) "Zipped" else "Zipping"
        ToolRegistry.MOVE_FILE -> if (done) "Moved" else "Moving"
        ToolRegistry.DELETE_FILE -> if (done) "Deleted" else "Deleting"
        ToolRegistry.SEARCH_FILES -> if (done) "Searched" else "Searching"
        "git_command" -> if (done) "Git" else "Running git"
        "build_errors" -> if (done) "Checked build errors" else "Checking build errors"
        else -> toolName.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }
}

@Composable
private fun ToolLine(chip: ToolChip, modifier: Modifier) {
    val tint = when (chip.status) {
        ToolStatus.RUNNING -> MaterialTheme.colorScheme.primary
        ToolStatus.DONE -> MaterialTheme.colorScheme.onSurfaceVariant
        ToolStatus.ERROR -> ErrorRed
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        shape = RoundedCornerShape(10.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(iconFor(chip.toolName), null, tint = tint, modifier = Modifier.size(15.dp))
                Text(
                    labelFor(chip.toolName, chip.status),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    when (chip.toolName) {
                        ToolRegistry.MOVE_FILE -> "${chip.path.orEmpty()}  →  ${chip.content.orEmpty()}"
                        ToolRegistry.SEARCH_FILES -> "\"${chip.content.orEmpty()}\""
                        else -> chip.path.orEmpty().ifBlank { if (chip.toolName == ToolRegistry.LIST_FILES) "project" else "" }
                    },
                    fontFamily = MonoFamily,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                when (chip.status) {
                    ToolStatus.RUNNING -> CircularProgressIndicator(
                        modifier = Modifier.size(12.dp), strokeWidth = 1.6.dp, color = tint
                    )
                    ToolStatus.DONE -> Icon(Icons.Default.Check, "Done", tint = SuccessGreen, modifier = Modifier.size(15.dp))
                    ToolStatus.ERROR -> Icon(Icons.Default.Close, "Failed", tint = ErrorRed, modifier = Modifier.size(15.dp))
                }
            }
            if (!chip.detail.isNullOrBlank()) {
                Text(
                    chip.detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (chip.status == ToolStatus.ERROR) ErrorRed else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 23.dp, top = 2.dp)
                )
            }
        }
    }
}


/**
 * The agent's question to the user: a short plan/question with tappable answers, plus a box for
 * typing something else. The agent loop is paused until this is answered. Once answered (or in
 * saved history) it shows the question and the chosen answer.
 */
@Composable
private fun QuestionCard(chip: ToolChip, modifier: Modifier, onAnswer: (String) -> Unit) {
    val waiting = chip.status == ToolStatus.RUNNING && !chip.isStreaming
    var custom by remember(chip.callKey) { mutableStateOf("") }
    val primary = MaterialTheme.colorScheme.primary

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = primary.copy(alpha = if (waiting) 0.08f else 0.04f),
        border = BorderStroke(1.dp, primary.copy(alpha = if (waiting) 0.55f else 0.25f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.QuestionAnswer, null, tint = primary, modifier = Modifier.size(16.dp))
                Text("Your call", style = MaterialTheme.typography.labelSmall, color = primary, fontWeight = FontWeight.SemiBold)
            }
            Text(
                chip.content.orEmpty().ifBlank { "…" },
                style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium
            )
            when {
                waiting -> {
                    for (option in chip.options) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onAnswer(option) }
                        ) {
                            Text(option, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp))
                        }
                    }
                    OutlinedTextField(
                        value = custom, onValueChange = { custom = it },
                        placeholder = { Text(if (chip.options.isEmpty()) "Type your answer" else "Or type your own answer") },
                        singleLine = true, shape = RoundedCornerShape(12.dp),
                        trailingIcon = {
                            IconButton(onClick = { onAnswer(custom) }, enabled = custom.isNotBlank()) {
                                Icon(Icons.AutoMirrored.Filled.Send, "Send answer")
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                chip.status == ToolStatus.DONE -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Check, null, tint = SuccessGreen, modifier = Modifier.size(16.dp))
                    Text(chip.detail.orEmpty(), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                }
                chip.status == ToolStatus.ERROR -> Text("Not answered", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> Unit
            }
        }
    }
}


/**
 * The Organizer agent's plan, shown for approval BEFORE it changes anything. While waiting it is open
 * with Approve / Reject (rejecting asks what to change); afterwards it collapses to a one-line result
 * that can be reopened to see exactly what was approved.
 */
@Composable
private fun PlanCard(chip: ToolChip, modifier: Modifier, onAnswer: (String) -> Unit) {
    val waiting = chip.status == ToolStatus.RUNNING && !chip.isStreaming
    var expanded by remember(chip.callKey, waiting) { mutableStateOf(waiting) }
    var rejecting by remember(chip.callKey) { mutableStateOf(false) }
    var feedback by remember(chip.callKey) { mutableStateOf("") }
    val primary = MaterialTheme.colorScheme.primary
    val approved = chip.status == ToolStatus.DONE && chip.detail.orEmpty().trim().equals("approved", ignoreCase = true)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = primary.copy(alpha = if (waiting) 0.08f else 0.04f),
        border = BorderStroke(1.dp, primary.copy(alpha = if (waiting) 0.55f else 0.25f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.AutoFixHigh, null, tint = primary, modifier = Modifier.size(16.dp))
                Text(
                    "Proposed plan" + if (chip.options.isNotEmpty()) " · ${chip.options.size} steps" else "",
                    style = MaterialTheme.typography.labelSmall, color = primary, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Icon(Icons.Default.ExpandMore, if (expanded) "Collapse plan" else "Expand plan", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
            Text(chip.content.orEmpty().ifBlank { "…" }, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            if (expanded && chip.options.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    chip.options.forEachIndexed { i, step ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("${i + 1}.", style = MaterialTheme.typography.labelSmall, color = primary, modifier = Modifier.padding(top = 2.dp))
                            Text(step, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            when {
                waiting && rejecting -> {
                    OutlinedTextField(
                        value = feedback, onValueChange = { feedback = it },
                        placeholder = { Text("What should change?") }, shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { rejecting = false }) { Text("Back") }
                        Button(onClick = { onAnswer("Rejected. " + feedback.trim().ifBlank { "Please propose a different plan." }) }, enabled = true) { Text("Send feedback") }
                    }
                }
                waiting -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { rejecting = true }, modifier = Modifier.weight(1f)) { Text("Reject") }
                    Button(onClick = { onAnswer("approved") }, modifier = Modifier.weight(1f)) { Text("Approve & apply") }
                }
                approved -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Check, null, tint = SuccessGreen, modifier = Modifier.size(16.dp))
                    Text("Approved", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                }
                chip.status == ToolStatus.DONE -> Text("Sent back: " + chip.detail.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                chip.status == ToolStatus.ERROR -> Text("Not decided", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> Unit
            }
        }
    }
}


/** Tool calls that only LOOK at the project. Runs of these collapse into one line once finished. */
fun isQuietTool(name: String) = name == ToolRegistry.READ_FILE || name == ToolRegistry.LIST_FILES || name == ToolRegistry.SEARCH_FILES

/**
 * "Explored 7 files": a finished run of reads/lists/searches folded into one tappable line, so a long
 * agent run reads as a short story instead of a wall of identical rows. Tap to see every one.
 */
@Composable
fun ExploredGroup(chips: List<ToolChip>, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    val running = chips.any { it.status == ToolStatus.RUNNING }
    val reads = chips.count { it.toolName == ToolRegistry.READ_FILE }
    val label = when {
        running -> "Reading…"
        reads == chips.size -> if (reads == 1) "Read 1 file" else "Read $reads files"
        else -> "Explored ${chips.size} items"
    }
    // While running, say what it is looking at right now.
    val current = chips.lastOrNull { it.status == ToolStatus.RUNNING }?.let {
        if (it.toolName == ToolRegistry.SEARCH_FILES) "\"${it.content.orEmpty()}\"" else it.path.orEmpty().ifBlank { "project" }
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        shape = RoundedCornerShape(10.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { open = !open }.padding(horizontal = 10.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.Visibility, null, tint = if (running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(15.dp))
                Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                if (current != null) {
                    Text(
                        current, fontFamily = MonoFamily, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    Box(Modifier.weight(1f))
                }
                if (running) CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 1.6.dp, color = MaterialTheme.colorScheme.primary)
                else Icon(Icons.Default.Check, "Done", tint = SuccessGreen, modifier = Modifier.size(15.dp))
                Icon(
                    Icons.Default.ExpandMore, if (open) "Collapse" else "Expand",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp).rotate(if (open) 180f else 0f)
                )
            }
            if (open) {
                Column(Modifier.padding(start = 6.dp, end = 6.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (chip in chips) ToolLine(chip, Modifier)
                }
            }
        }
    }
}
