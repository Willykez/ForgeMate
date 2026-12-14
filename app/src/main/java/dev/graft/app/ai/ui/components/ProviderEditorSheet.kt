package dev.graft.app.ai.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.graft.app.ai.data.AiProvider
import dev.graft.app.ai.data.DiscoveredModel
import dev.graft.app.ai.data.GeminiCompat
import dev.graft.app.ai.data.ModelEntry
import dev.graft.app.ai.data.ProviderPresets
import dev.graft.app.ai.ui.theme.MonoFamily
import dev.graft.app.ai.ui.theme.SuccessGreen

/**
 * Add or edit a provider: just a name, an OpenAI-compatible base URL, an API key and its models.
 * Models can be fetched from the provider's /models endpoint (tap to add the ones you want) or typed in
 * by hand when the provider doesn't list them. Presets only pre-fill the fields.
 */
@Composable
fun ProviderEditorSheet(
    editing: AiProvider?,
    presetIndex: Int?,
    discovering: Boolean,
    discovered: List<DiscoveredModel>,
    discoveryError: String?,
    latencyMs: Long? = null,
    onFetchModels: (baseUrl: String, apiKey: String) -> Unit,
    onSave: (name: String, baseUrl: String, apiKey: String, enabled: Boolean, models: List<ModelEntry>) -> Unit,
    onDismiss: () -> Unit
) {
    val preset = presetIndex?.let { ProviderPresets.all.getOrNull(it) }
    var name by remember { mutableStateOf(editing?.name ?: preset?.name.orEmpty()) }
    var baseUrl by remember { mutableStateOf(editing?.baseUrl ?: preset?.baseUrl.orEmpty()) }
    var apiKey by remember { mutableStateOf("") }
    var enabled by remember { mutableStateOf(editing?.enabled ?: true) }
    val models = remember { mutableStateListOf<ModelEntry>().also { list ->
        list.addAll(editing?.models ?: preset?.suggestedModels.orEmpty().map { ModelEntry(it) })
    } }
    var manual by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("") }

    fun addModel(id: String, label: String = "") {
        val clean = GeminiCompat.normalizeModelId(id)
        if (clean.isNotBlank() && models.none { it.id == clean }) models.add(ModelEntry(clean, label))
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(if (editing == null) "Add provider" else "Edit provider", style = MaterialTheme.typography.titleLarge)

            if (editing == null) {
                Text("Quick start", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (p in ProviderPresets.all) {
                        AssistChip(onClick = {
                            name = p.name; baseUrl = p.baseUrl
                            models.clear(); p.suggestedModels.forEach { addModel(it) }
                        }, label = { Text(p.name) })
                    }
                    AssistChip(onClick = { name = ""; baseUrl = ""; models.clear() }, label = { Text("Custom") })
                }
            }

            OutlinedTextField(name, { name = it }, label = { Text("Provider name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(
                baseUrl, { baseUrl = it }, label = { Text("API base URL") }, placeholder = { Text("https://…/v1") },
                supportingText = {
                    Text(if (baseUrl.contains("api.openai.com", ignoreCase = true))
                        "Official OpenAI endpoint · native Responses API"
                    else "OpenAI-compatible endpoint, without /chat/completions")
                },
                singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                apiKey, { apiKey = it },
                label = { Text(if (editing != null) "API key (leave blank to keep)" else "API key") },
                supportingText = { Text("Stored encrypted on this device. Local servers need none.") },
                singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth()
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Enabled", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Switch(checked = enabled, onCheckedChange = { enabled = it })
            }

            // ---- models
            Text("Models (${models.count { it.enabled }} enabled)", style = MaterialTheme.typography.titleMedium)
            if (models.isEmpty()) Text("No models yet. Fetch the list or add one by hand.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            for ((i, m) in models.withIndex()) {
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline), modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(start = 12.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(m.id, fontFamily = MonoFamily, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Switch(checked = m.enabled, onCheckedChange = { models[i] = m.copy(enabled = it) })
                        IconButton(onClick = { models.removeAt(i) }) { Icon(Icons.Default.Close, "Remove model", modifier = Modifier.size(18.dp)) }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(manual, { manual = it }, label = { Text("Add a model by id") }, singleLine = true, modifier = Modifier.weight(1f))
                Button(onClick = { addModel(manual); manual = "" }, enabled = manual.isNotBlank()) { Icon(Icons.Default.Add, "Add") }
            }

            OutlinedButton(onClick = { onFetchModels(baseUrl, apiKey) }, enabled = !discovering && baseUrl.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                if (discovering) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                else Icon(Icons.Default.CloudDownload, null, modifier = Modifier.size(18.dp))
                Text(if (discovering) "  Fetching models…" else "  Fetch available models")
            }
            discoveryError?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error) }
            if (latencyMs != null && discoveryError == null) {
                Text("✓ Connected · key accepted · ${latencyMs} ms", style = MaterialTheme.typography.labelSmall, color = dev.graft.app.ai.ui.theme.SuccessGreen)
            }
            if (discovered.isNotEmpty()) {
                OutlinedTextField(filter, { filter = it }, label = { Text("Filter ${discovered.size} models") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                val shown = discovered.filter { filter.isBlank() || it.id.contains(filter, true) || it.label.contains(filter, true) }.take(80)
                Text("Tap to add", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (d in shown) {
                        val added = models.any { it.id == d.id }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (added) MaterialTheme.colorScheme.primary.copy(alpha = 0.10f) else MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.fillMaxWidth().clickable { if (!added) addModel(d.id, d.label) }
                        ) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(d.id, fontFamily = MonoFamily, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                if (d.isFree) Text("free", style = MaterialTheme.typography.labelSmall, color = SuccessGreen)
                                Text(if (added) "added" else "+", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    if (discovered.size > shown.size) Text("Showing ${shown.size}. Use the filter to narrow.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Button(onClick = { onSave(name, baseUrl, apiKey, enabled, models.toList()) }, enabled = baseUrl.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                Text(if (editing == null) "Save provider" else "Save changes")
            }
        }
    }
}
