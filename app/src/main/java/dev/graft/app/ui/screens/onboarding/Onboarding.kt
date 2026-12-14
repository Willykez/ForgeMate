package dev.graft.app.ui.screens.onboarding

import dev.graft.app.ui.components.ModernLinearProgress
import dev.graft.app.ui.components.LiquidOutlinedButton
import dev.graft.app.ui.components.LiquidButton
import dev.graft.app.ui.components.GlassTextField
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.graft.app.App
import dev.graft.app.R
import dev.graft.app.data.GitIdentityPrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** First-run state. [visible] is also how Settings replays the tutorial. */
object Tutorial {
    val visible = MutableStateFlow(false)
    private fun prefs(c: Context) = c.getSharedPreferences("tutorial_prefs", Context.MODE_PRIVATE)
    fun init(c: Context) { visible.value = !prefs(c).getBoolean("done", false) }
    fun finish(c: Context) { prefs(c).edit().putBoolean("done", true).apply(); visible.value = false }
}

@Composable
fun SplashScreen(onDone: () -> Unit) {
    LaunchedEffect(Unit) { delay(1200); onDone() }
    Surface(Modifier.fillMaxSize()) {
        Column(verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Image(
                painter = painterResource(R.drawable.forgemate_logo),
                contentDescription = "ForgeMate",
                modifier = Modifier.size(88.dp).clip(RoundedCornerShape(20.dp)),
            )
            Spacer(Modifier.height(16.dp))
            Text("ForgeMate", style = MaterialTheme.typography.headlineLarge)
            Text("Your repositories, in your pocket")
        }
    }
}

private val titles = listOf(
    "Welcome to ForgeMate", "Who is committing?", "Connect GitHub", "Practice: edit a file",
    "Practice: commit and push", "Find your way around", "You're ready",
)
private const val SAMPLE = "# My project\n"

@Composable
fun OnboardingScreen() {
    val context = LocalContext.current
    val app = context.applicationContext as App
    val scope = rememberCoroutineScope()
    var step by rememberSaveable { mutableIntStateOf(0) }
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var user by rememberSaveable { mutableStateOf("") }
    var token by remember { mutableStateOf("") } // never written to saved state
    var credentialSaved by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var file by rememberSaveable { mutableStateOf(SAMPLE) }
    var message by rememberSaveable { mutableStateOf("") }
    var committed by rememberSaveable { mutableStateOf(false) }
    var pushed by rememberSaveable { mutableStateOf(false) }

    // The practice steps unlock Next only once the user has done the action.
    val ready = when (step) {
        3 -> file != SAMPLE
        4 -> pushed
        else -> true
    }
    BackHandler { if (step > 0) step-- else Tutorial.finish(context) }

    @Composable
    fun field(value: String, label: String, secret: Boolean = false, lines: Int = 1, onChange: (String) -> Unit) {
        GlassTextField(
            value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = lines == 1, minLines = lines,
            visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        )
    }

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().imePadding().padding(24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Step ${step + 1} of ${titles.size}", Modifier.weight(1f))
                TextButton(onClick = { Tutorial.finish(context) }) { Text("Skip tutorial") }
            }
            ModernLinearProgress(progress = { (step + 1f) / titles.size }, modifier = Modifier.fillMaxWidth())
            key(step) {
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Icon(
                        listOf(Icons.Filled.AccountTree, Icons.Filled.Person, Icons.Filled.Key, Icons.Filled.Edit,
                            Icons.Filled.CloudUpload, Icons.Filled.Explore, Icons.Filled.CheckCircle)[step],
                        null, Modifier.size(56.dp).align(Alignment.CenterHorizontally),
                    )
                    Text(titles[step], Modifier.fillMaxWidth(), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                    when (step) {
                        0 -> Text("Clone projects, edit code, commit, push and check builds from your phone. Tap Next for a short hands-on tour.")
                        1 -> {
                            Text("Git signs each commit with a name and email. Leave both empty to keep your current settings.")
                            field(name, "Name") { name = it }
                            field(email, "Email") { email = it }
                        }
                        2 -> {
                            Text("A Personal Access Token lets you push and open private repositories. Create one on GitHub under Settings, Developer settings. You can also add it later.")
                            if (credentialSaved) Text("Credential saved. Manage it in Settings, Credentials.")
                            else {
                                field(user, "GitHub username") { user = it }
                                field(token, "Personal Access Token", secret = true) { token = it }
                                LiquidButton(enabled = !saving && user.isNotBlank() && token.isNotBlank(), onClick = {
                                    saving = true
                                    error = ""
                                    scope.launch {
                                        try {
                                            app.credentialRepository.addCredential("GitHub - ${user.trim()}", user.trim(), token.trim())
                                            token = ""
                                            credentialSaved = true
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            error = "Couldn't save the credential. Try again."
                                        }
                                        saving = false
                                    }
                                }) { Text("Save credential") }
                                if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
                            }
                        }
                        3 -> {
                            Text("This is a safe practice file; nothing is saved. Add a line below. In a real repository, open Files and tap a file.")
                            field(file, "README.md", lines = 6) { file = it; committed = false; pushed = false }
                        }
                        4 -> {
                            Text("Your change:")
                            Text(file, fontFamily = FontFamily.Monospace)
                            field(message, "Commit message") { message = it }
                            LiquidButton(enabled = !committed && message.isNotBlank(), onClick = { committed = true }) { Text("1. Commit") }
                            LiquidButton(enabled = committed && !pushed, onClick = { pushed = true }) { Text("2. Push") }
                            Text(when {
                                pushed -> "Practice push complete. Nothing was sent anywhere."
                                committed -> "Committed. A commit stays on your phone until you push."
                                else -> "Write a message, then commit. Real commits are made in the Changes tab."
                            })
                        }
                        5 -> Text("Repos: add and open projects.\n\nDiscover: search GitHub and tap a card to browse it.\n\nSettings: credentials, appearance and sync.\n\nInside a repository:\nOverview: fetch, pull and push.\nFiles: edit code.\nChanges: stage and commit.\nHistory: past commits.\nTools: branches, tags, stash, Actions and Console.")
                        else -> Text("Start on Repos to add your first project, or explore Discover. Replay this tour any time from Settings.")
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (step > 0) LiquidOutlinedButton(onClick = { step-- }, Modifier.weight(1f)) { Text("Back") }
                LiquidButton(enabled = ready && !saving, modifier = Modifier.weight(1f), onClick = {
                    if (step == 1 && (name.isNotBlank() || email.isNotBlank())) {
                        GitIdentityPrefs.set(
                            context,
                            name.trim().ifBlank { GitIdentityPrefs.currentName(context) },
                            email.trim().ifBlank { GitIdentityPrefs.currentEmail(context) },
                        )
                    }
                    if (step == titles.lastIndex) Tutorial.finish(context) else step++
                }) { Text(if (step == titles.lastIndex) "Get started" else "Next") }
            }
        }
    }
}
