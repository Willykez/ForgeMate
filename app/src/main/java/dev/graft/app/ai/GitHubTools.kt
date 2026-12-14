package dev.graft.app.ai

import dev.graft.app.data.github.GitHubApi
import dev.graft.app.data.github.GitHubResult
import org.json.JSONArray
import org.json.JSONObject

/**
 * The GitHub side of the agent: pull requests, builds and releases, through the GitHub API with the
 * saved credential. The model never sees the token. Anything that changes GitHub needs approved=true,
 * which the model may only set after the user agreed through ask_user.
 */
object GitHubTools {
    class Ctx(val full: String, val token: String) { var defaultBranch: String? = null }
    class Spec(val name: String, val description: String, val params: List<Triple<String, String, Boolean>>, val mutating: Boolean)

    @Volatile var ctx: Ctx? = null

    val specs = listOf(
        Spec("list_pull_requests", "List pull requests.", listOf(Triple("state", "open, closed or all (default open)", false)), false),
        Spec("get_pull_request", "Details and changed files of one pull request.", listOf(Triple("number", "Pull request number", true)), false),
        Spec("create_pull_request", "Open a pull request from a branch.", listOf(
            Triple("title", "Title", true), Triple("head", "Branch that has the changes", true),
            Triple("base", "Branch to merge into (default: the default branch)", false), Triple("body", "Description in Markdown", false)), true),
        Spec("merge_pull_request", "Merge a pull request.", listOf(Triple("number", "Pull request number", true), Triple("method", "merge, squash or rebase", false)), true),
        Spec("list_workflow_runs", "Recent GitHub Actions runs and their status.", listOf(Triple("branch", "Only this branch", false)), false),
        Spec("rerun_failed_jobs", "Re-run only the failed jobs of a run (default: the latest failed run).", listOf(Triple("run_id", "Run id", false)), true),
        Spec("run_workflow", "Start a workflow that allows manual runs (workflow_dispatch).", listOf(
            Triple("workflow", "Workflow file name, for example build.yml", true), Triple("ref", "Branch or tag (default: the default branch)", false)), true),
        Spec("list_releases", "The latest releases.", emptyList(), false),
        Spec("generate_release_notes", "Draft release notes from the commits since the previous release.", listOf(
            Triple("tag", "The new tag name", true), Triple("previous_tag", "Previous tag (default: automatic)", false)), false),
        Spec("create_release", "Create a GitHub release for a tag. The tag is created if it doesn't exist.", listOf(
            Triple("tag", "Tag name", true), Triple("name", "Release title", false), Triple("body", "Release notes in Markdown", false),
            Triple("target", "Branch or commit for a new tag", false), Triple("draft", "true to save as a draft", false), Triple("prerelease", "true for a pre-release", false)), true),
    )
    val names = specs.map { it.name }.toSet()
    private val mutating = specs.filter { it.mutating }.map { it.name }.toSet()

    private suspend fun call(c: Ctx, method: String, path: String, body: JSONObject? = null): Pair<Boolean, String> =
        when (val r = GitHubApi.http("https://api.github.com/repos/${c.full}$path", method, c.token, body?.toString())) {
            is GitHubResult.Success -> true to r.data
            is GitHubResult.Error -> false to "GitHub said: ${r.message}"
        }

    private suspend fun defaultBranch(c: Ctx): String =
        c.defaultBranch ?: call(c, "GET", "").let { (ok, d) -> if (ok) runCatching { JSONObject(d).getString("default_branch") }.getOrNull() else null }
            .also { c.defaultBranch = it } ?: "main"

    private fun lines(data: String, each: (JSONObject) -> String): String =
        runCatching { JSONArray(data).let { a -> (0 until a.length()).joinToString("\n") { each(a.getJSONObject(it)) } } }.getOrElse { "Couldn't read GitHub's answer" }.ifBlank { "(none)" }

    suspend fun run(name: String, a: JSONObject): String {
        val c = ctx ?: return "Error: this repository isn't on GitHub, or no credential is set for it"
        if (name in mutating && !a.optString("approved").equals("true", true))
            return "Error: \"$name\" changes things on GitHub. Ask the user with ask_user, and only after they agree call it again with approved=true."
        return try {
            when (name) {
                "list_pull_requests" -> call(c, "GET", "/pulls?state=${a.optString("state", "open")}&per_page=20").let { (ok, d) ->
                    if (!ok) d else lines(d) { "#${it.getInt("number")} ${it.getString("title")}  (${it.getJSONObject("head").getString("ref")} → ${it.getJSONObject("base").getString("ref")}, ${it.getString("state")})" }
                }
                "get_pull_request" -> {
                    val n = a.getInt("number")
                    val (ok, d) = call(c, "GET", "/pulls/$n"); if (!ok) return d
                    val pr = JSONObject(d)
                    val files = call(c, "GET", "/pulls/$n/files?per_page=40").let { (o, f) -> if (o) lines(f) { "${it.getString("filename")} +${it.getInt("additions")} -${it.getInt("deletions")}" } else f }
                    "#$n ${pr.getString("title")} (${pr.getString("state")}, mergeable=${pr.opt("mergeable")})\n${pr.optString("body").take(600)}\n\nChanged files:\n$files"
                }
                "create_pull_request" -> call(c, "POST", "/pulls", JSONObject().put("title", a.getString("title")).put("head", a.getString("head"))
                    .put("base", a.optString("base").ifBlank { defaultBranch(c) }).put("body", a.optString("body"))).let { (ok, d) ->
                    if (ok) JSONObject(d).let { "Opened #${it.getInt("number")}: ${it.getString("html_url")}" } else d
                }
                "merge_pull_request" -> call(c, "PUT", "/pulls/${a.getInt("number")}/merge", JSONObject().put("merge_method", a.optString("method", "merge"))).let { (ok, d) ->
                    if (ok) "Merged: " + runCatching { JSONObject(d).getString("message") }.getOrDefault("done") else d
                }
                "list_workflow_runs" -> call(c, "GET", "/actions/runs?per_page=10" + a.optString("branch").takeIf { it.isNotBlank() }.let { if (it == null) "" else "&branch=$it" }).let { (ok, d) ->
                    if (!ok) d else runCatching { JSONObject(d).getJSONArray("workflow_runs") }.map { arr ->
                        (0 until arr.length()).joinToString("\n") { arr.getJSONObject(it).let { r -> "${r.getLong("id")}  ${r.optString("conclusion").ifBlank { r.getString("status") }}  ${r.getString("head_branch")}  ${r.optString("display_title").take(60)}" } }
                    }.getOrDefault("Couldn't read GitHub's answer")
                }
                "rerun_failed_jobs" -> {
                    val id = a.optString("run_id").toLongOrNull() ?: call(c, "GET", "/actions/runs?status=failure&per_page=1").let { (ok, d) ->
                        if (ok) runCatching { JSONObject(d).getJSONArray("workflow_runs").getJSONObject(0).getLong("id") }.getOrNull() else null
                    } ?: return "No failed run found"
                    call(c, "POST", "/actions/runs/$id/rerun-failed-jobs").let { (ok, d) -> if (ok) "Re-running the failed jobs of run $id. Check progress with list_workflow_runs." else d }
                }
                "run_workflow" -> call(c, "POST", "/actions/workflows/${a.getString("workflow")}/dispatches", JSONObject().put("ref", a.optString("ref").ifBlank { defaultBranch(c) }))
                    .let { (ok, d) -> if (ok) "Workflow started. Check progress with list_workflow_runs." else d }
                "list_releases" -> call(c, "GET", "/releases?per_page=8").let { (ok, d) ->
                    if (!ok) d else lines(d) { "${it.getString("tag_name")}  ${it.optString("name")}  ${it.optString("published_at").take(10)}" + (if (it.optBoolean("draft")) "  draft" else "") + (if (it.optBoolean("prerelease")) "  pre-release" else "") }
                }
                "generate_release_notes" -> call(c, "POST", "/releases/generate-notes", JSONObject().put("tag_name", a.getString("tag")).apply {
                    a.optString("previous_tag").takeIf { it.isNotBlank() }?.let { put("previous_tag_name", it) }
                }).let { (ok, d) -> if (ok) JSONObject(d).let { "# ${it.optString("name")}\n\n${it.optString("body")}" } else d }
                "create_release" -> call(c, "POST", "/releases", JSONObject().put("tag_name", a.getString("tag")).put("name", a.optString("name").ifBlank { a.getString("tag") })
                    .put("body", a.optString("body")).put("draft", a.optString("draft").equals("true", true)).put("prerelease", a.optString("prerelease").equals("true", true))
                    .apply { a.optString("target").takeIf { it.isNotBlank() }?.let { put("target_commitish", it) } }).let { (ok, d) ->
                    if (ok) "Created release: " + JSONObject(d).getString("html_url") else d
                }
                else -> "Unknown tool"
            }
        } catch (e: Exception) { "Error: ${e.message}" }
    }
}
