package dev.graft.app.ai.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import dev.graft.app.ai.data.AgentMode
import dev.graft.app.ai.data.core.Heuristics
import dev.graft.app.ai.ui.theme.SuccessGreen

/**
 * One rounded composer card, the pattern GitHub Copilot and Antigravity settled on: the text on top,
 * a toolbar underneath holding what shapes the answer (mode, model, thinking), then context and send.
 * The text field is a borderless BasicTextField so the card, not the field, carries the outline.
 */
@Composable
fun ChatInputBar(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    isRunning: Boolean,
    mode: AgentMode,
    onMode: (AgentMode) -> Unit,
    thinking: String,
    onThinking: (String) -> Unit,
    modelLabel: String,
    modelReady: Boolean,
    onPickModel: () -> Unit,
    contextTokens: Int,
    onMention: () -> Unit,
    modifier: Modifier = Modifier,
    topStrip: @Composable () -> Unit = {}
) {
    val canSend = !isRunning && value.text.isNotBlank()
    Column(modifier.fillMaxWidth().padding(horizontal = 10.dp).padding(bottom = 8.dp)) {
        topStrip()
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
            shadowElevation = 3.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 8.dp)) {
                Box(Modifier.fillMaxWidth().heightIn(min = 40.dp, max = 168.dp)) {
                    if (value.text.isEmpty()) {
                        Text(
                            if (isRunning) "ForgeMate is working…" else "Message ForgeMate…  @ files · / commands",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                        )
                    }
                    BasicTextField(
                        value = value,
                        onValueChange = onValueChange,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BarChip(Icons.Default.AlternateEmail, "", highlighted = false, onClick = onMention)
                        ModeChip(mode, onMode)
                        ModelPill(modelLabel, modelReady, onPickModel)
                        ThinkChip(thinking, onThinking)
                    }
                    if (contextTokens > 0) ContextRing(contextTokens)
                    SendButton(canSend, isRunning, onSend, onStop)
                }
            }
        }
    }
}

@Composable
private fun ModelPill(label: String, ready: Boolean, onClick: () -> Unit) {
    Surface(shape = RoundedCornerShape(14.dp), color = androidx.compose.ui.graphics.Color.Transparent, modifier = Modifier.clickable(onClick = onClick)) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(if (ready) SuccessGreen else MaterialTheme.colorScheme.error))
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Icon(Icons.Default.ExpandMore, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
        }
    }
}

/** A small ring that fills as the conversation grows, with the token estimate beside it. */
@Composable
private fun ContextRing(tokens: Int) {
    val frac = (tokens / 128_000f).coerceIn(0f, 1f)
    val hot = tokens > 90_000
    Row(Modifier.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        CircularProgressIndicator(
            progress = { frac.coerceAtLeast(0.04f) },
            modifier = Modifier.size(14.dp),
            strokeWidth = 2.dp,
            color = if (hot) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceVariant
        )
        Text(Heuristics.humanTokens(tokens), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SendButton(canSend: Boolean, isRunning: Boolean, onSend: () -> Unit, onStop: () -> Unit) {
    val active = canSend || isRunning
    val brush = if (active) Brush.linearGradient(listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.secondary))
    else SolidColor(MaterialTheme.colorScheme.surfaceVariant)
    Box(
        Modifier.size(36.dp).clip(CircleShape).background(brush).clickable(enabled = active) { if (isRunning) onStop() else onSend() },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            if (isRunning) Icons.Default.Stop else Icons.Default.ArrowUpward,
            contentDescription = if (isRunning) "Stop" else "Send",
            tint = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(19.dp)
        )
    }
}
