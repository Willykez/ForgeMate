package dev.graft.app.ai

import dev.graft.app.data.github.GitHubApi
import dev.graft.app.data.github.GitHubResult
import dev.graft.app.ui.screens.actions.LogAnalysis

/**
 * What the AI may do with the open repository beyond editing files: run git commands and read the
 * errors of the latest failed GitHub build. Set by AiAgentScreen when a repository is opened.
 */
object RepoBridge {
    var git: (suspend (String) -> String)? = null
    var buildErrors: (suspend () -> String)? = null

    private fun readOnly(c: String): Boolean {
        val parts = c.split(Regex("\\s+")); val first = parts.first(); val rest = parts.drop(1)
        return when (first) {
            "status", "log", "diff", "show", "blame", "reflog", "ls-files", "describe" -> true
            "branch" -> rest.all { it in setOf("-a", "-r", "-v", "--list") }
            "tag" -> rest.isEmpty() || rest.first() in setOf("-l", "--list")
            "remote" -> rest.isEmpty() || rest == listOf("-v")
            else -> false
        }
    }

    suspend fun runGit(command: String, approved: Boolean): String {
        val c = command.trim().removePrefix("git ").trim()
        if (c.isEmpty()) return "Error: empty command"
        val words = c.split(Regex("\\s+"))
        if (words.any { it == "--force" || it == "-f" || it.startsWith("--force-with-lease") } || words.first() == "reset" && "--hard" in words)
            return "Error: force and hard-reset operations are not allowed from the AI. Ask the user to run them."
        if (!readOnly(c) && !approved)
            return "Error: \"${words.first()}\" changes the repository or the remote. Ask the user with ask_user, and only after they agree call git_command again with approved=true."
        return git?.invoke(c) ?: "Error: no repository is open"
    }

    suspend fun errorsOfLatestFailedBuild(cloneUrl: String, token: String?): String {
        val full = Regex("github\\.com[/:]([^/]+/[^/]+?)(\\.git)?$").find(cloneUrl.trim())?.groupValues?.get(1)
            ?: return "Error: this repository is not on GitHub"
        if (token == null) return "Error: no credential is set for this repository"
        val runs = (GitHubApi.listWorkflowRuns(full, token, 10) as? GitHubResult.Success)?.data ?: return "Error: couldn't list builds"
        val failed = runs.firstOrNull { it.conclusion == "failure" } ?: return "No failed build among the last 10 runs."
        val jobs = (GitHubApi.listJobsForRun(full, failed.id, token) as? GitHubResult.Success)?.data.orEmpty().filter { it.conclusion == "failure" }
        val out = StringBuilder("Latest failed build: ${failed.displayTitle} (${failed.headBranch} @ ${failed.headSha.take(7)})\n")
        for (j in jobs.take(2)) {
            val log = (GitHubApi.getJobLogs(full, j.id, token) as? GitHubResult.Success)?.data ?: continue
            val step = j.steps.firstOrNull { it.conclusion == "failure" }?.name
            out.append("\nJob ${j.name}" + (step?.let { ", failed step: $it" } ?: "") + ":\n")
            out.append(LogAnalysis.errors(LogAnalysis.lines(log)).take(40).joinToString("\n"))
        }
        return out.toString()
    }
}
