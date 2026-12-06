package com.krishna.tiledeck.island

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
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
    val runKey: String = "", // unique id + status to prevent duplicate banner spam
    val updatedAt: String = "",
    val timestampMs: Long = System.currentTimeMillis()
)

object GitHubMonitor {
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile var lastState: GitHubBuildState? = null
    @Volatile private var lastNotifiedRunKey: String? = null

    private fun httpGet(urlStr: String, token: String): Pair<Int, String> {
        val url = URL(urlStr)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "TileDeck-Island-v23")
            if (token.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer $token")
            }
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        return code to body
    }

    /**
     * Fetches ALL repositories on the user's GitHub profile (includes private repos when PAT is set).
     * Always invokes [onComplete] on the Main Thread so Compose state updates never crash.
     */
    fun fetchProfileRepos(
        context: Context,
        onComplete: ((List<GitHubRepoItem>, String?) -> Unit)? = null
    ) {
        val cfg = DynamicIslandPrefs.load(context)
        val username = cfg.githubUsername.trim().removePrefix("@")
        val token = cfg.githubToken.trim()

        if (username.isBlank() && token.isBlank()) {
            mainHandler.post { onComplete?.invoke(emptyList(), "Set GitHub username or token in Perms") }
            return
        }

        executor.execute {
            val result = runCatching {
                val endpoint = if (token.isNotBlank()) {
                    "https://api.github.com/user/repos?sort=pushed&direction=desc&per_page=30&affiliation=owner"
                } else {
                    "https://api.github.com/users/$username/repos?sort=pushed&direction=desc&per_page=30"
                }
                val (code, body) = httpGet(endpoint, token)
                if (code !in 200..299) {
                    val hint = if (code == 401 || code == 403) "Check GitHub PAT / rate limit" else "HTTP $code for $username"
                    return@runCatching Pair(emptyList<GitHubRepoItem>(), hint)
                }
                val arr = JSONArray(body)
                val list = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val full = o.optString("full_name", "")
                        if (full.isNotBlank()) {
                            add(
                                GitHubRepoItem(
                                    fullName = full,
                                    name = o.optString("name", full.substringAfter("/")),
                                    isPrivate = o.optBoolean("private", false),
                                    defaultBranch = o.optString("default_branch", "main"),
                                    pushedAt = o.optString("pushed_at", ""),
                                    stars = o.optInt("stargazers_count", 0)
                                )
                            )
                        }
                    }
                }
                DynamicIslandPrefs.saveCachedProfileRepos(context, list)
                if (list.isNotEmpty() && cfg.githubUsername.isBlank()) {
                    DynamicIslandPrefs.setGitHubUsername(context, list.first().fullName.substringBefore("/"))
                }
                Pair(list, null as String?)
            }.getOrElse { e ->
                Pair(DynamicIslandPrefs.getCachedProfileRepos(context), e.message ?: "Network error")
            }

            mainHandler.post { onComplete?.invoke(result.first, result.second) }
        }
    }

    /**
     * Checks a single repository's latest GitHub Actions run and shows it in Dynamic Island (auto-hides after 5s).
     */
    fun checkSingleRepo(
        context: Context,
        repoFullName: String,
        onComplete: ((GitHubBuildState) -> Unit)? = null
    ) {
        val cfg = DynamicIslandPrefs.load(context)
        val cleanRepo = repoFullName.trim().removePrefix("https://github.com/").trim('/')
        executor.execute {
            val st = queryRepoRun(cleanRepo, cfg.githubToken)
            lastState = st
            lastNotifiedRunKey = st.runKey
            DynamicIslandController.onGitHubUpdate(st)
            mainHandler.post { onComplete?.invoke(st) }
        }
    }

    /**
     * Scans all monitored repos on the profile (or top 6 recently pushed repos when Watch All is enabled)
     * and surfaces the newest/active CI run in Dynamic Island.
     */
    fun fetchLatestNow(
        context: Context,
        onlyNotifyOnChange: Boolean = false,
        onComplete: ((GitHubBuildState) -> Unit)? = null
    ) {
        val cfg = DynamicIslandPrefs.load(context)
        val token = cfg.githubToken.trim()

        executor.execute {
            var cached = DynamicIslandPrefs.getCachedProfileRepos(context)
            if (cached.isEmpty() && (cfg.githubUsername.isNotBlank() || token.isNotBlank())) {
                // Hydrate profile repos first
                val endpoint = if (token.isNotBlank()) {
                    "https://api.github.com/user/repos?sort=pushed&direction=desc&per_page=20&affiliation=owner"
                } else {
                    "https://api.github.com/users/${cfg.githubUsername.trim()}/repos?sort=pushed&direction=desc&per_page=20"
                }
                runCatching {
                    val (code, body) = httpGet(endpoint, token)
                    if (code in 200..299) {
                        val arr = JSONArray(body)
                        val fetched = buildList {
                            for (i in 0 until arr.length()) {
                                val o = arr.getJSONObject(i)
                                val full = o.optString("full_name", "")
                                if (full.isNotBlank()) {
                                    add(
                                        GitHubRepoItem(
                                            fullName = full,
                                            name = o.optString("name", full.substringAfter("/")),
                                            isPrivate = o.optBoolean("private", false),
                                            defaultBranch = o.optString("default_branch", "main"),
                                            pushedAt = o.optString("pushed_at", ""),
                                            stars = o.optInt("stargazers_count", 0)
                                        )
                                    )
                                }
                            }
                        }
                        if (fetched.isNotEmpty()) {
                            DynamicIslandPrefs.saveCachedProfileRepos(context, fetched)
                            cached = fetched
                        }
                    }
                }
            }

            val targets: List<String> = when {
                !cfg.githubWatchAll && cfg.githubSelectedRepos.isNotEmpty() ->
                    cfg.githubSelectedRepos.take(8)
                cached.isNotEmpty() ->
                    cached.take(6).map { it.fullName }
                cfg.githubRepo.contains("/") ->
                    listOf(cfg.githubRepo.trim().removePrefix("https://github.com/").trim('/'))
                else -> emptyList()
            }

            if (targets.isEmpty()) {
                val err = GitHubBuildState(
                    repo = cfg.githubUsername.ifBlank { "GitHub" },
                    status = "info",
                    headline = "No Profile Repos",
                    detail = "Connect username or PAT in Perms tab",
                    htmlUrl = "https://github.com"
                )
                lastState = err
                mainHandler.post { onComplete?.invoke(err) }
                return@execute
            }

            val runs = targets.mapNotNull { repo ->
                val st = queryRepoRun(repo, token)
                if (st.status == "empty") null else st
            }

            val winner = runs.firstOrNull { it.status == "in_progress" || it.status == "queued" }
                ?: runs.maxByOrNull { it.updatedAt }
                ?: GitHubBuildState(
                    repo = targets.first(),
                    status = "info",
                    headline = "No Actions Runs",
                    detail = "Checked ${targets.size} profile repos",
                    htmlUrl = "https://github.com/${cfg.githubUsername}"
                )

            lastState = winner
            val shouldPost = !onlyNotifyOnChange || (winner.runKey.isNotBlank() && winner.runKey != lastNotifiedRunKey)
            if (shouldPost) {
                lastNotifiedRunKey = winner.runKey
                DynamicIslandController.onGitHubUpdate(winner)
            }
            mainHandler.post { onComplete?.invoke(winner) }
        }
    }

    private fun queryRepoRun(repo: String, token: String): GitHubBuildState {
        return runCatching {
            val (code, body) = httpGet("https://api.github.com/repos/$repo/actions/runs?per_page=1", token)
            if (code !in 200..299) {
                return GitHubBuildState(
                    repo = repo,
                    status = "failure",
                    headline = "GitHub HTTP $code",
                    detail = if (code == 401 || code == 403) "Check GitHub Token in Perms" else "Repo unreachable",
                    htmlUrl = "https://github.com/$repo/actions"
                )
            }
            val json = JSONObject(body)
            val runs = json.optJSONArray("workflow_runs")
            if (runs != null && runs.length() > 0) {
                val run = runs.getJSONObject(0)
                val runId = run.optLong("id", 0L)
                val runNum = run.optInt("run_number", 0)
                val wfStatus = run.optString("status", "completed")
                val conclusion = run.optString("conclusion", "")
                val updatedAt = run.optString("updated_at", "")
                val title = run.optString("display_title", run.optString("name", "Workflow"))
                val html = run.optString("html_url", "https://github.com/$repo/actions")

                val (normStatus, headline) = when {
                    wfStatus != "completed" -> "in_progress" to "Build #$runNum Running"
                    conclusion == "success" -> "success" to "Build #$runNum Passed"
                    conclusion == "failure" -> "failure" to "Build #$runNum Failed"
                    else -> "info" to "Build #$runNum ($conclusion)"
                }
                GitHubBuildState(
                    repo = repo,
                    status = normStatus,
                    headline = headline,
                    detail = title,
                    htmlUrl = html,
                    runKey = "$repo:$runId:$wfStatus:$conclusion",
                    updatedAt = updatedAt
                )
            } else {
                GitHubBuildState(repo, "empty", "No Actions runs", "No workflows yet", "https://github.com/$repo")
            }
        }.getOrElse { e ->
            GitHubBuildState(repo, "failure", "Network Error", e.message ?: "Unable to reach GitHub", "https://github.com/$repo")
        }
    }
}
