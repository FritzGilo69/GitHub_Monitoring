package com.fritz.gilomonitor.github

import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

data class RepoResponse(val full_name: String, val `private`: Boolean, val default_branch: String)
data class RunsResponse(val total_count: Int, val workflow_runs: List<WorkflowRun> = emptyList())
data class WorkflowRun(
    val id: Long, val name: String?, val head_branch: String?, val head_sha: String?,
    val status: String?, val conclusion: String?, val html_url: String?,
    val run_started_at: String?, val updated_at: String?
)
interface GitHubApi {
    @GET("repos/{owner}/{repo}")
    suspend fun repository(@Path("owner") owner: String, @Path("repo") repo: String): RepoResponse
    @GET("repos/{owner}/{repo}/actions/runs")
    suspend fun runs(@Path("owner") owner: String, @Path("repo") repo: String,
        @Query("per_page") perPage: Int = 10, @Query("page") page: Int = 1,
        @Query("branch") branch: String? = null): RunsResponse
}
object GitHubApiFactory {
    fun create(token: String? = null): GitHubApi {
        val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS).addInterceptor { chain ->
                val request = chain.request().newBuilder()
                    .header("Accept", "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .header("User-Agent", "GitMon-Android")
                    .apply { token?.takeIf { it.isNotBlank() }?.let { header("Authorization", "Bearer $it") } }
                    .build()
                chain.proceed(request)
            }.build()
        return Retrofit.Builder().baseUrl("https://api.github.com/").client(client)
            .addConverterFactory(MoshiConverterFactory.create()).build().create(GitHubApi::class.java)
    }
}

enum class BuildState { BUILDING, FAILED, CANCELLED, PASSED, NO_RECENT_BUILDS, UNKNOWN }
fun normalizeState(status: String?, conclusion: String?): BuildState {
    if (status in setOf("queued", "requested", "waiting", "pending", "in_progress")) return BuildState.BUILDING
    if (status != "completed") return BuildState.UNKNOWN
    return when (conclusion) {
        "success", "neutral", "skipped" -> BuildState.PASSED
        "failure", "timed_out", "action_required" -> BuildState.FAILED
        "cancelled" -> BuildState.CANCELLED
        else -> BuildState.UNKNOWN
    }
}
