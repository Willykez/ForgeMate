package dev.graft.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * A one-line status in the page flow, so it never covers buttons. Ordinary messages clear
 * themselves quickly; errors stay until tapped.
 */
@Composable
fun QuietNotice(message: String?, isError: Boolean, onDismiss: () -> Unit) {
    if (message == null) return
    LaunchedEffect(message, isError) { if (!isError) { delay(1800); onDismiss() } }
    Text(
        if (isError) "$message  (tap to dismiss)" else message,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onDismiss).padding(horizontal = 16.dp, vertical = 6.dp),
        style = MaterialTheme.typography.labelMedium,
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = if (isError) 4 else 1,
        overflow = TextOverflow.Ellipsis,
    )
}
