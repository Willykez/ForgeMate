package dev.graft.app.ui.screens.clone

import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * A repository link that reached the app from outside: tapped in a browser, or shared to
 * RepoMaster from another app. The Repos screen opens the Add repository sheet with it filled in.
 */
object IncomingLink {
    var url by mutableStateOf<String?>(null)
        private set

    private val repoLink = Regex("https?://(?:www\\.)?(?:github\\.com|gitlab\\.com|codeberg\\.org)/([^\\s/]+)/([^\\s/?#]+)")

    // First path parts on github.com that are pages, not account names.
    private val notAccounts = setOf(
        "settings", "notifications", "marketplace", "orgs", "topics", "explore", "features", "pricing",
        "login", "sponsors", "search", "pulls", "issues", "about", "apps", "collections", "trending",
    )

    fun handle(intent: Intent?) {
        if (intent == null) return
        val text = when (intent.action) {
            Intent.ACTION_VIEW -> if (intent.data?.scheme == "graft") null else intent.dataString
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        } ?: return
        val match = repoLink.find(text) ?: return
        if (match.groupValues[1].lowercase() in notAccounts) return
        url = "https://" + match.value.substringAfter("://").removeSuffix(".git") + ".git"
    }

    /** Hands the link over once, so it isn't offered again next time the sheet opens. */
    fun consume(): String? = url.also { url = null }
}
