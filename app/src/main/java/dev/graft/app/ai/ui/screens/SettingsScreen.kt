package dev.graft.app.ai.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.graft.app.ai.data.AgentMode
import dev.graft.app.ai.data.AiProvider
import dev.graft.app.ai.data.AppSettings
import dev.graft.app.ai.data.Project
import dev.graft.app.ai.data.ProjectSource
import dev.graft.app.ai.data.ThemeMode
import dev.graft.app.ai.ui.components.ForgeMateMark
import dev.graft.app.ai.ui.theme.SuccessGreen

/**
 * Settings, redesigned as grouped inset lists: small uppercase section labels, one rounded group per topic,
 * compact 13sp rows with 11sp helper text, and segmented controls instead of big tiles.
 */
@Composable
fun SettingsScreen(
    settings: AppSettings?,
    activeProject: Project?,
    providers: List<AiProvider>,
    activeProviderId: String?,
    activeModelId: String?,
    onSaveCapabilities: (Boolean, Boolean) -> Unit,
    onSaveGeneration: (Float, Int) -> Unit,
    onOpenProjectPicker: () -> Unit,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSelectModel: (providerId: String, modelId: String) -> Unit,
    onAddProvider: () -> Unit,
    onEditProvider: (AiProvider) -> Unit,
    onDeleteProvider: (AiProvider) -> Unit,
    onToggleProvider: (AiProvider, Boolean) -> Unit,
    onToggleModel: (AiProvider, String, Boolean) -> Unit,
    onSaveInstructions: (String) -> Unit,
    onSetAgentMode: (AgentMode) -> Unit = {},
    onSetThinking: (String) -> Unit = {}
) {
    if (settings == null) return

    var filesEnabled by remember(settings.capabilities) { mutableStateOf(settings.capabilities.fileReadWriteEnabled) }
    var zipEnabled by remember(settings.capabilities) { mutableStateOf(settings.capabilities.zipEnabled) }
    var temperature by remember(settings.temperature) { mutableStateOf(settings.temperature) }
    var instructions by remember(settings.customInstructions) { mutableStateOf(settings.customInstructions) }
    var maxTokens by remember(settings.maxOutputTokens) { mutableStateOf(settings.maxOutputTokens.toString()) }
    val activeProvider = providers.find { it.id == activeProviderId }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {

        item {
            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ForgeMateMark(size = 44.dp)
                Column(Modifier.weight(1f)) {
                    Text("ForgeMate AI", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (activeProvider != null && activeModelId != null) "${activeProvider.name} · $activeModelId" else "No model selected",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                Box(Modifier.size(8.dp).background(if (activeProvider?.ready == true) SuccessGreen else MaterialTheme.colorScheme.error, CircleShape))
            }
        }

        item { Section("Appearance") }
        item {
            Group {
                Segmented(
                    options = listOf("System" to ThemeMode.SYSTEM, "Light" to ThemeMode.LIGHT, "Dark" to ThemeMode.DARK),
                    selected = settings.themeMode, onSelect = onSetThemeMode,
                    icons = listOf(Icons.Default.BrightnessAuto, Icons.Default.LightMode, Icons.Default.DarkMode),
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        item { Section("Project") }
        item {
            Group {
                Row(
                    Modifier.fillMaxWidth().clickable(onClick = onOpenProjectPicker).padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(Icons.Default.Folder, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    Column(Modifier.weight(1f)) {
                        Text(activeProject?.name ?: "No project selected", style = RowTitle)
                        Text(
                            when (activeProject?.source) {
                                is ProjectSource.AttachedFolder -> "Attached folder"
                                is ProjectSource.Sandbox -> "Private sandbox"
                                else -> "Tap to choose"
                            }, style = RowHint, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Icon(Icons.Default.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
            }
        }

        item { Section("AI models") }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (provider in providers) {
                    ProviderCard(
                        provider = provider,
                        activeModelId = if (provider.id == activeProviderId) activeModelId else null,
                        onSelectModel = { onSelectModel(provider.id, it) },
                        onEdit = { onEditProvider(provider) },
                        onDelete = { onDeleteProvider(provider) },
                        onToggleProvider = { onToggleProvider(provider, it) },
                        onToggleModel = { id, on -> onToggleModel(provider, id, on) }
                    )
                }
                Surface(
                    shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onAddProvider)
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                        Icon(Icons.Default.Add, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                        Text("  Add a provider", style = RowTitle, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }

        item { Section("Agent") }
        item {
            Group {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Default mode", style = RowTitle)
                        Segmented(
                            options = AgentMode.entries.map { it.label to it },
                            selected = settings.agentMode, onSelect = onSetAgentMode
                        )
                        Text(settings.agentMode.hint, style = RowHint, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Thinking", style = RowTitle)
                        Segmented(
                            options = listOf("Auto" to "auto", "Low" to "low", "Med" to "medium", "High" to "high"),
                            selected = settings.thinkingLevel, onSelect = onSetThinking
                        )
                        Text("Auto leaves it to the model. Only models that support reasoning levels receive the setting.", style = RowHint, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        item { Section("Instructions") }
        item {
            Group {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Standing rules for every chat. A project can add its own in NEXUS.md at its root.", style = RowHint, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(
                        value = instructions, onValueChange = { instructions = it.take(4000) },
                        textStyle = MaterialTheme.typography.bodyMedium,
                        placeholder = { Text("e.g. Prefer small focused files.", style = MaterialTheme.typography.bodyMedium) },
                        minLines = 3, maxLines = 8, modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${instructions.length}/4000", style = RowHint, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        TextButton(onClick = { onSaveInstructions(instructions) }, enabled = instructions.trim() != settings.customInstructions) { Text("Save", style = MaterialTheme.typography.labelLarge) }
                    }
                }
            }
        }

        item { Section("Capabilities") }
        item {
            Group {
                ToggleRow("File read & write", "Off makes the agent chat-only.", filesEnabled) { filesEnabled = it; onSaveCapabilities(it, zipEnabled) }
                Divider()
                ToggleRow("ZIP export", "Lets the agent package the project.", zipEnabled) { zipEnabled = it; onSaveCapabilities(filesEnabled, it) }
            }
        }

        item { Section("Generation") }
        item {
            Group {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Temperature", style = RowTitle)
                            Text("Lower is more precise.", style = RowHint, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text("%.2f".format(temperature), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    Slider(
                        value = temperature, onValueChange = { temperature = it }, valueRange = 0f..1f,
                        onValueChangeFinished = { onSaveGeneration(temperature, maxTokens.toIntOrNull() ?: 16384) }
                    )
                    OutlinedTextField(
                        maxTokens, { maxTokens = it.filter(Char::isDigit); onSaveGeneration(temperature, it.filter(Char::isDigit).toIntOrNull() ?: 16384) },
                        textStyle = MaterialTheme.typography.bodyMedium,
                        label = { Text("Max output tokens", style = MaterialTheme.typography.labelMedium) },
                        supportingText = { Text("16384+ is best for writing larger files.", style = MaterialTheme.typography.labelSmall) },
                        singleLine = true, modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        item {
            Text(
                "ForgeMate AI 2.0 · keys and projects stay on this device",
                style = RowHint, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------

private val RowTitle = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium)
private val RowHint = TextStyle(fontSize = 11.sp, lineHeight = 15.sp)

@Composable
private fun Section(label: String) {
    Text(
        label.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp, top = 16.dp, bottom = 6.dp)
    )
}

@Composable
private fun Group(content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)), modifier = Modifier.fillMaxWidth()
    ) { Column { content() } }
}

@Composable
private fun Divider() {
    Spacer(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)))
}

/** A pill-shaped segmented control: the selected option is filled with the accent colour. */
@Composable
private fun <T> Segmented(
    options: List<Pair<String, T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    icons: List<ImageVector>? = null
) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f), modifier = modifier.fillMaxWidth()) {
        Row(Modifier.padding(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            options.forEachIndexed { i, (label, value) ->
                val on = value == selected
                Row(
                    Modifier.weight(1f).clip(RoundedCornerShape(9.dp))
                        .background(if (on) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent)
                        .clickable { onSelect(value) }.padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically
                ) {
                    if (icons != null) Icon(icons[i], null, modifier = Modifier.size(14.dp), tint = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        (if (icons != null) "  " else "") + label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(title: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = RowTitle)
            Text(description, style = RowHint, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun ProviderCard(
    provider: AiProvider,
    activeModelId: String?,
    onSelectModel: (String) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onToggleProvider: (Boolean) -> Unit,
    onToggleModel: (String, Boolean) -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var showAll by remember { mutableStateOf(false) }
    val primary = MaterialTheme.colorScheme.primary
    val isActive = activeModelId != null
    val models = if (showAll) provider.models else provider.models.take(4)

    Surface(
        shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (isActive) 1.5.dp else 1.dp, if (isActive) primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(start = 14.dp, top = 8.dp, bottom = 6.dp, end = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Default.Bolt, null, tint = if (provider.enabled) primary else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                Column(Modifier.weight(1f)) {
                    Text(provider.name, style = RowTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${provider.models.size} model${if (provider.models.size == 1) "" else "s"}" + if (!provider.ready) " · needs a key" else "",
                        style = RowHint, color = if (provider.ready) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
                    )
                }
                if (provider.ready && provider.enabled) Box(Modifier.size(7.dp).background(SuccessGreen, CircleShape))
                Switch(checked = provider.enabled, onCheckedChange = onToggleProvider)
                Box {
                    IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, "Provider actions", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp)) }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text("Edit / manage models") }, leadingIcon = { Icon(Icons.Default.DriveFileRenameOutline, null) }, onClick = { menuOpen = false; onEdit() })
                        DropdownMenuItem(text = { Text("Delete") }, leadingIcon = { Icon(Icons.Default.Delete, null) }, onClick = { menuOpen = false; confirmDelete = true })
                    }
                }
            }
            for (m in models) {
                val active = m.id == activeModelId
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = provider.enabled && m.enabled) { onSelectModel(m.id) },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        m.id, style = MaterialTheme.typography.bodySmall,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (active) primary else if (m.enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(vertical = 7.dp)
                    )
                    if (active) Text("ACTIVE", style = MaterialTheme.typography.labelSmall, color = primary)
                    Switch(checked = m.enabled, onCheckedChange = { onToggleModel(m.id, it) }, modifier = Modifier.padding(end = 4.dp))
                }
            }
            if (provider.models.size > 4) {
                TextButton(onClick = { showAll = !showAll }) { Text(if (showAll) "Show fewer" else "Show all ${provider.models.size}", style = MaterialTheme.typography.labelMedium) }
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete \"${provider.name}\"?") },
            text = { Text("The provider, its saved key and its ${provider.models.size} models will be removed from this device.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete() }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } }
        )
    }
}
