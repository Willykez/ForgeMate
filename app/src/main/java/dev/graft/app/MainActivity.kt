package dev.graft.app

import dev.graft.app.ui.components.SheetBlur
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.blur
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Box
import dev.graft.app.ui.screens.importzip.ImportZipHost
import dev.graft.app.ui.screens.importzip.IncomingFile
import dev.graft.app.ui.screens.clone.IncomingLink
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import dev.graft.app.data.AppearancePrefs
import dev.graft.app.ui.navigation.GraftApp
import dev.graft.app.ui.screens.onboarding.OnboardingScreen
import dev.graft.app.ui.screens.onboarding.SplashScreen
import dev.graft.app.ui.screens.onboarding.Tutorial
import dev.graft.app.ui.components.CrashDialogHost
import dev.graft.app.ui.components.CrashReporter
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import dev.graft.app.ui.theme.AccentPalettes
import dev.graft.app.ui.theme.GraftTheme

class MainActivity : ComponentActivity() {
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        IncomingLink.handle(intent)
        IncomingFile.handle(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        CrashReporter.install(this)
        dev.graft.app.ui.components.GlassStyle.load(this)
        val lastCrash = CrashReporter.take(this)
        Tutorial.init(this)
        if (savedInstanceState == null) { IncomingLink.handle(intent); IncomingFile.handle(intent) }

        setContent {
            val themeMode by AppearancePrefs.themeMode.collectAsState()
            val dynamicColor by AppearancePrefs.dynamicColor.collectAsState()
            val accent by AppearancePrefs.accent.collectAsState()

            val darkTheme = when (themeMode) {
                AppearancePrefs.ThemeMode.SYSTEM -> isSystemInDarkTheme()
                AppearancePrefs.ThemeMode.LIGHT -> false
                AppearancePrefs.ThemeMode.DARK -> true
            }
            val palette = remember(accent) { AccentPalettes.resolve(accent.presetId, accent.customHex) }

            GraftTheme(darkTheme = darkTheme, palette = palette, dynamicColor = dynamicColor) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    CrashDialogHost(lastCrash)
                    var splash by rememberSaveable { mutableStateOf(true) }
                    val tutorial by Tutorial.visible.collectAsState()
                    if (splash) {
                        SplashScreen(onDone = { splash = false })
                    } else {
                        // Blur the whole app, every screen and the bottom bar, while a glass sheet is open.
                        val sheetBlur by animateDpAsState(if (SheetBlur.openSheets > 0) 20.dp else 0.dp, label = "sheetBlur")
                        Box(Modifier.fillMaxSize().then(if (sheetBlur > 0.dp) Modifier.blur(sheetBlur) else Modifier)) { GraftApp() }
                        ImportZipHost()
                        dev.graft.app.ai.AiOverlayHost()
                        if (tutorial) OnboardingScreen() // overlay keeps navigation state underneath
                    }
                }
            }
        }
    }
}
