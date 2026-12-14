package dev.graft.app.ui.components

import android.content.Context
import android.util.Log
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File

/** Saves the stack trace of a crash so the next launch can show it, since a phone has no log window. */
object CrashReporter {
    private fun file(c: Context) = File(c.filesDir, "last_crash.txt")

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try { file(app).writeText(Log.getStackTraceString(error).take(8000)) } catch (_: Exception) {}
            previous?.uncaughtException(thread, error)
        }
    }

    /** Returns the saved crash report once, then forgets it. */
    fun take(context: Context): String? {
        val f = file(context)
        if (!f.exists()) return null
        return try { f.readText() } catch (_: Exception) { null } finally { f.delete() }
    }
}

/** The liquid-glass bar is the newest and riskiest drawing code, so it can be switched off. */
object LiquidPrefs {
    var enabled by mutableStateOf(true)
        private set

    fun load(context: Context) { enabled = prefs(context).getBoolean("liquid", true) }
    fun set(context: Context, value: Boolean) {
        enabled = value
        prefs(context).edit().putBoolean("liquid", value).apply()
    }
    private fun prefs(c: Context) = c.getSharedPreferences("appearance_effects", Context.MODE_PRIVATE)
}

@Composable
fun CrashDialogHost(report: String?) {
    var shown by remember { mutableStateOf(report) }
    val text = shown ?: return
    val clipboard = LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = { shown = null },
        title = { Text("ForgeMate crashed last time") },
        text = {
            Text(
                text, Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                fontFamily = FontFamily.Monospace, fontSize = 10.sp,
            )
        },
        confirmButton = { TextButton(onClick = { clipboard.setText(AnnotatedString(text)) }) { Text("Copy") } },
        dismissButton = { TextButton(onClick = { shown = null }) { Text("Close") } },
    )
}
