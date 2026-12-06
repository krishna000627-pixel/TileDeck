package com.krishna.tiledeck.island

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

data class GitHubBuildState(
    val repo: String,
    val status: String,      // "success", "failure", "in_progress", "queued", "info"
    val headline: String,    // e.g. "Build #42 Passed"
    val detail: String,      // commit message or workflow name
    val htmlUrl: String,
    val timestampMs: Long = System.currentTimeMillis()
)

object GitHubMonitor {
    private val executor = Executors.newSingleThreadExecutor()
    @Volatile var lastState: GitHubBuildState? = null

    fun fetchLatestNow(context: Context, onComplete: ((GitHubBuildState) -> Unit)? = null) {
        val cfg = DynamicIslandPrefs.load(context)
        val repo = cfg.githubRepo.trim().removePrefix("https://github.com/").trim('/')
        if (!repo.contains("/")) {
            val err = GitHubBuildState(repo, "info", "Set owner/repo", "Example: krishna000627-pixel/TileDeck", "https://github.com")
            lastState = err
            onComplete?.invoke(err)
            return
        }

        executor.execute {
            val result = runCatching {
                val url = URL("https://api.github.com/repos/$repo/actions/runs?per_page=1")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "TileDeck-Island")
                    if (cfg.githubToken.isNotBlank()) {
                        setRequestProperty("Authorization", "Bearer ${cfg.githubToken}")
                    }
                }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                conn.disconnect()

                if (code !in 200..299) {
                    return@runCatching GitHubBuildState(
                        repo = repo,
                        status = "failure",
                        headline = "GitHub HTTP $code",
                        detail = if (code == 401 || code == 403) "Check GitHub Token in Perms" else "Check repo name",
                        htmlUrl = "https://github.com/$repo/actions"
                    )
                }

                val json = JSONObject(body)
                val runs = json.optJSONArray("workflow_runs")
                if (runs != null && runs.length() > 0) {
                    val run = runs.getJSONObject(0)
                    val runNum = run.optInt("run_number", 0)
                    val wfStatus = run.optString("status", "completed")
                    val conclusion = run.optString("conclusion", "")
                    val title = run.optString("display_title", run.optString("name", "Workflow"))
                    val html = run.optString("html_url", "https://github.com/$repo/actions")

                    val (normStatus, headline) = when {
                        wfStatus != "completed" -> "in_progress" to "Build #$runNum Running"
                        conclusion == "success" -> "success" to "Build #$runNum Passed"
                        conclusion == "failure" -> "failure" to "Build #$runNum Failed"
                        else -> "info" to "Build #$runNum ($conclusion)"
                    }
                    GitHubBuildState(repo, normStatus, headline, title, html)
                } else {
                    GitHubBuildState(repo, "info", "No Actions runs", "Push to $repo to trigger CI", "https://github.com/$repo")
                }
            }.getOrElse { e ->
                GitHubBuildState(repo, "failure", "Network Error", e.message ?: "Unable to reach GitHub", "https://github.com/$repo")
            }

            lastState = result
            DynamicIslandController.onGitHubUpdate(result)
            onComplete?.invoke(result)
        }
    }
}
