package dev.graft.app.data.github

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** What GitHub says about a token: who it belongs to, what it may do, when it ends. */
data class TokenHealth(
    val login: String? = null,
    val classic: Boolean = true,
    val scopes: List<String> = emptyList(),
    val expires: String? = null,
    val rateRemaining: Int? = null,
    val rateLimit: Int? = null,
    val error: String? = null,
)

object TokenHealthChecker {
    suspend fun check(token: String): TokenHealth = withContext(Dispatchers.IO) {
        try {
            val conn = (URL("https://api.github.com/user").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 15_000
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            }
            try {
                val code = conn.responseCode
                if (code == 401) return@withContext TokenHealth(error = "GitHub rejected this token. It has expired or been revoked.")
                if (code !in 200..299) return@withContext TokenHealth(error = "GitHub answered with error $code.")
                val scopesHeader = conn.getHeaderField("X-OAuth-Scopes")
                val login = runCatching { JSONObject(conn.inputStream.bufferedReader().readText()).optString("login") }.getOrNull()
                TokenHealth(
                    login = login?.takeIf { it.isNotEmpty() },
                    classic = scopesHeader != null, // fine-grained tokens send no scope list
                    scopes = scopesHeader?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList(),
                    expires = conn.getHeaderField("github-authentication-token-expiration"),
                    rateRemaining = conn.getHeaderField("x-ratelimit-remaining")?.toIntOrNull(),
                    rateLimit = conn.getHeaderField("x-ratelimit-limit")?.toIntOrNull(),
                )
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            TokenHealth(error = "Couldn't reach GitHub: ${e.message}")
        }
    }
}

/** A plain-language summary tied to what RepoMaster needs from the token. */
fun TokenHealth.describe(): String = buildString {
    if (error != null) { append(error); return@buildString }
    appendLine("Signed in as ${login ?: "unknown"}")
    if (classic) {
        appendLine("Permissions: ${if (scopes.isEmpty()) "none" else scopes.joinToString(", ")}")
        appendLine(if ("repo" in scopes) "✓ Repositories, push and Inbox" else "✗ Missing repo: private repositories, push and Inbox won't work")
        appendLine(if ("workflow" in scopes) "✓ Workflows and cloud commands" else "✗ Missing workflow: workflow files can't be changed")
        appendLine(if ("delete_repo" in scopes) "✓ Deleting repositories" else "– No delete_repo: repositories can't be deleted from the app")
    } else {
        appendLine("Fine-grained token: permissions are set per repository on GitHub.")
    }
    appendLine(expires?.let { "Expires: $it" } ?: "No expiry date reported")
    if (rateRemaining != null && rateLimit != null) append("API requests left this hour: $rateRemaining of $rateLimit")
}.trimEnd()
