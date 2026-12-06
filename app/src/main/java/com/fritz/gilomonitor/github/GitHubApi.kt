package com.fritz.gilomonitor.github

import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import retrofit2.Retrofit
import retrofit2.Response
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.HTTP
import retrofit2.http.Path
import retrofit2.http.POST
import retrofit2.http.PATCH
import retrofit2.http.PUT
import retrofit2.http.Query
import retrofit2.http.Streaming
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import java.util.concurrent.TimeUnit

data class RepoResponse(
    val full_name: String,
    val `private`: Boolean,
    val default_branch: String,
    val html_url: String?,
    val owner: GitHubUser? = null
)
data class UserRepositoryInfo(
    val full_name: String,
    val `private`: Boolean,
    val owner: GitHubUser? = null
)
data class UpdateRepositoryRequest(val `private`: Boolean)
data class RunsResponse(val total_count: Int, val workflow_runs: List<WorkflowRun> = emptyList())
data class WorkflowRun(
    val id: Long, val name: String?, val display_title: String?, val run_number: Int?,
    val run_attempt: Int?, val event: String?, val actor: GitHubActor?,
    val head_branch: String?, val head_sha: String?, val status: String?,
    val conclusion: String?, val html_url: String?, val run_started_at: String?,
    val created_at: String?, val updated_at: String?, val head_commit: HeadCommit?,
    val workflow_id: Long? = null
)
data class GitHubActor(val login: String?)
data class HeadCommit(val id: String?, val message: String?)
data class BranchInfo(val name: String, val commit: BranchCommit?)
data class BranchCommit(val sha: String?)
data class CommitInfo(val sha: String, val commit: CommitBody?)
data class CommitBody(val message: String?, val author: CommitAuthor?)
data class CommitAuthor(val name: String?, val date: String?)
data class JobsResponse(val total_count: Int, val jobs: List<WorkflowJob> = emptyList())
data class WorkflowJob(
    val id: Long, val name: String?, val status: String?, val conclusion: String?,
    val started_at: String?, val completed_at: String?, val html_url: String?,
    val steps: List<WorkflowStep> = emptyList()
)
data class WorkflowStep(val name: String?, val status: String?, val conclusion: String?, val number: Int?)
data class ArtifactsResponse(val total_count: Int, val artifacts: List<WorkflowArtifact> = emptyList())
data class WorkflowInfo(val id: Long, val name: String, val path: String, val state: String, val html_url: String?)
data class WorkflowFileResponse(val content: String, val encoding: String?, val sha: String? = null)
data class RepositoryFileResponse(val content: String?, val encoding: String?, val size: Long, val download_url: String?)
data class RepositoryFileWriteRequest(val message: String, val content: String, val branch: String, val sha: String? = null)
data class RepositoryFileResponse(val content: String?, val encoding: String?, val size: Long, val download_url: String?, val sha: String? = null)
data class RepositoryFileWriteRequest(val message: String, val content: String, val branch: String, val sha: String? = null)
data class RepositoryFileDeleteRequest(val message: String, val sha: String, val branch: String)
data class CreateGitRefRequest(val ref: String, val sha: String)
data class GitRefObject(val sha: String?)
data class GitRefResponse(val ref: String?, val `object`: GitRefObject?)
data class CreatePullRequestRequest(val title: String, val head: String, val base: String, val body: String = "")
data class MergePullRequestRequest(
    val commit_title: String? = null,
    val commit_message: String? = null,
    val merge_method: String = "merge"
)
data class MergePullRequestResponse(val merged: Boolean, val message: String?, val sha: String? = null)
data class BranchMergeRequest(val base: String, val head: String, val commit_message: String? = null)
data class BranchMergeResponse(val sha: String? = null, val html_url: String? = null, val commit: CommitBody? = null)
data class UpdatePullRequestBranchRequest(val expected_head_sha: String? = null)
data class UpdatePullRequestBranchResponse(val message: String? = null, val url: String? = null)
data class CommitDetail(
    val sha: String,
    val html_url: String? = null,
    val commit: CommitBody? = null,
    val files: List<CompareFile> = emptyList()
)
data class WorkflowsResponse(val total_count: Int, val workflows: List<WorkflowInfo> = emptyList())
data class WorkflowDispatchRequest(val ref: String, val inputs: Map<String, String> = emptyMap())
data class GitHubContent(
    val name: String, val path: String, val type: String, val size: Long = 0,
    val html_url: String?, val download_url: String?, val git_url: String?
)
data class GitHubUser(val login: String?, val avatar_url: String? = null)
data class CreateIssueRequest(val title: String, val body: String = "")
data class CreatedIssueResponse(val number: Int, val title: String, val html_url: String?)
data class ContributorInfo(val login: String, val contributions: Int, val avatar_url: String?, val html_url: String?)
data class IssueInfo(
    val number: Int, val title: String, val state: String, val html_url: String?,
    val user: GitHubUser?, val comments: Int = 0, val created_at: String?, val updated_at: String?,
    val body: String? = null, val pull_request: Map<String, Any?>? = null
)
data class IssueCommentInfo(val id: Long, val body: String?, val user: GitHubUser?, val created_at: String?)
data class PullRequestReviewInfo(val id: Long, val state: String?, val body: String?, val user: GitHubUser?, val submitted_at: String?)
data class PullRequestFileInfo(val filename: String, val status: String?, val additions: Int, val deletions: Int, val patch: String?)
data class PullRequestInfo(
    val number: Int, val title: String, val state: String, val draft: Boolean = false,
    val html_url: String?, val user: GitHubUser?, val head: PullRef?, val base: PullRef?,
    val created_at: String?, val updated_at: String?
)
data class PullRef(val ref: String?)
data class PullRequestDetail(
    val number: Int, val title: String, val body: String?, val state: String,
    val draft: Boolean = false, val mergeable: Boolean? = null,
    val mergeable_state: String?, val additions: Int = 0, val deletions: Int = 0,
    val changed_files: Int = 0, val commits: Int = 0, val comments: Int = 0,
    val review_comments: Int = 0, val html_url: String?
)
data class ReleaseInfo(
    val id: Long, val tag_name: String, val name: String?, val draft: Boolean,
    val prerelease: Boolean, val html_url: String?, val published_at: String?,
    val assets: List<ReleaseAsset> = emptyList()
)
data class ReleaseAsset(val name: String, val size: Long, val download_count: Int, val browser_download_url: String?)
data class CompareResponse(
    val status: String?,
    val ahead_by: Int = 0,
    val behind_by: Int = 0,
    val total_commits: Int = 0,
    val html_url: String? = null,
    val commits: List<CommitInfo> = emptyList(),
    val files: List<CompareFile> = emptyList()
)
data class CompareFile(
    val filename: String,
    val status: String?,
    val additions: Int = 0,
    val deletions: Int = 0,
    val changes: Int = 0,
    val patch: String? = null,
    val previous_filename: String? = null
)
data class CheckRunsResponse(val total_count: Int, val check_runs: List<CheckRunInfo> = emptyList())
data class CheckRunInfo(
    val id: Long, val name: String, val status: String, val conclusion: String?,
    val html_url: String?, val started_at: String?, val completed_at: String?
)

data class WorkflowArtifact(
    val id: Long, val name: String, val size_in_bytes: Long, val expired: Boolean,
    val created_at: String?, val expires_at: String?, val archive_download_url: String?
)

interface GitHubApi {
    @GET("user")
    suspend fun authenticatedUser(): Response<ResponseBody>
    @GET("user/repos")
    suspend fun userRepositories(
        @Query("per_page") perPage: Int = 100,
        @Query("page") page: Int = 1,
        @Query("sort") sort: String = "updated"
    ): List<UserRepositoryInfo>
    @GET("repos/{owner}/{repo}")
    suspend fun repository(@Path("owner") owner: String, @Path("repo") repo: String): RepoResponse
    @PATCH("repos/{owner}/{repo}")
    suspend fun updateRepository(
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Body request: UpdateRepositoryRequest
    ): Response<RepoResponse>
    @GET("repos/{owner}/{repo}/branches")
    suspend fun branches(@Path("owner") owner: String, @Path("repo") repo: String,
        @Query("per_page") perPage: Int = 100, @Query("page") page: Int = 1): List<BranchInfo>
    @GET("repos/{owner}/{repo}/branches/{branch}")
    suspend fun branchDetail(
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Path(value = "branch", encoded = true) branch: String
    ): BranchInfo
    @GET("repos/{owner}/{repo}/commits")
    suspend fun commits(@Path("owner") owner: String, @Path("repo") repo: String,
        @Query("sha") branch: String? = null, @Query("per_page") perPage: Int = 10,
        @Query("page") page: Int = 1): List<CommitInfo>
    @GET("repos/{owner}/{repo}/commits/{ref}")
    suspend fun commitDetail(
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Path(value = "ref", encoded = true) ref: String
    ): CommitDetail
    @GET("repos/{owner}/{repo}/actions/workflows")
    suspend fun workflows(@Path("owner") owner: String, @Path("repo") repo: String,
        @Query("per_page") perPage: Int = 100): WorkflowsResponse
    @POST("repos/{owner}/{repo}/actions/workflows/{workflow_id}/dispatches")
    suspend fun dispatchWorkflow(@Path("owner") owner: String, @Path("repo") repo: String,
        @Path("workflow_id") workflowId: Long, @Body request: WorkflowDispatchRequest): Response<Unit>
    @GET("repos/{owner}/{repo}/actions/runs")
    suspend fun runs(@Path("owner") owner: String, @Path("repo") repo: String,
        @Query("per_page") perPage: Int = 10, @Query("page") page: Int = 1,
        @Query("branch") branch: String? = null): RunsResponse

    @POST("repos/{owner}/{repo}/actions/runs/{run_id}/cancel")
    suspend fun cancelRun(@Path("owner") owner: String, @Path("repo") repo: String,
        @Path("run_id") runId: Long): Response<Unit>
    @POST("repos/{owner}/{repo}/actions/runs/{run_id}/rerun")
    suspend fun rerunRun(@Path("owner") owner: String, @Path("repo") repo: String,
        @Path("run_id") runId: Long): Response<Unit>
    @POST("repos/{owner}/{repo}/actions/runs/{run_id}/rerun-failed-jobs")
    suspend fun rerunFailedJobs(@Path("owner") owner: String, @Path("repo") repo: String,
        @Path("run_id") runId: Long): Response<Unit>
    @Streaming
    @GET("repos/{owner}/{repo}/actions/jobs/{job_id}/logs")
    suspend fun jobLogs(@Path("owner") owner: String, @Path("repo") repo: String,
        @Path("job_id") jobId: Long): ResponseBody

    @GET("repos/{owner}/{repo}/actions/runs/{run_id}/jobs")
    suspend fun jobs(@Path("owner") owner: String, @Path("repo") repo: String,
        @Path("run_id") runId: Long, @Query("per_page") perPage: Int = 100): JobsResponse

    @GET("repos/{owner}/{repo}/contents")
    suspend fun rootContents(@Path("owner") owner: String, @Path("repo") repo: String,
        @Query("ref") ref: String? = null): List<GitHubContent>
    @GET("repos/{owner}/{repo}/contents/{path}")
    suspend fun fileContent(@Path("owner") owner: String, @Path("repo") repo: String,
        @Path(value = "path", encoded = true) path: String, @Query("ref") ref: String? = null): RepositoryFileResponse
    @GET("repos/{owner}/{repo}/contents/{path}")
    suspend fun workflowFile(@Path("owner") owner: String, @Path("repo") repo: String,
        @Path(value = "path", encoded = true) path: String, @Query("ref") ref: String? = null): WorkflowFileResponse
    @PUT("repos/{owner}/{repo}/contents/{path}")
    suspend fun createOrUpdateFile(@Path("owner") owner: String, @Path("repo") repo: String,
        @Path(value = "path", encoded = true) path: String, @Body request: RepositoryFileWriteRequest): Response<ResponseBody>
    @HTTP(method = "DELETE", path = "repos/{owner}/{repo}/contents/{path}", hasBody = true)
    suspend fun deleteFile(@Path("owner") owner: String, @Path("repo") repo: String,
        @Path(value = "path", encoded = true) path: String, @Body request: RepositoryFileDeleteRequest): Response<ResponseBody>
    @GET("repos/{owner}/{repo}/git/ref/heads/{branch}")
    suspend fun branchRef(@Path("owner") owner: String, @Path("repo") repo: String,
        @Path(value = "branch", encoded = true) branch: String): GitRefResponse
    @POST("repos/{owner}/{repo}/git/refs")
    suspend fun createGitRef(@Path("owner") owner: String, @Path("repo") repo: String,
        @Body request: CreateGitRefRequest): Response<GitRefResponse>
    @DELETE("repos/{owner}/{repo}/git/refs/heads/{branch}")
    suspend fun deleteBranch(@Path("owner") owner: String, @Path("repo") repo: String,
        @Path(value = "branch", encoded = true) branch: String): Response<Unit>
    @POST("repos/{owner}/{repo}/forks")
    suspend fun forkRepository(@Path("owner") owner: String, @Path("repo") repo: String): Response<RepoResponse>
    @POST("repos/{owner}/{repo}/pulls")
    suspend fun createPullRequest(@Path("owner") owner: String, @Path("repo") repo: String,
        @Body request: CreatePullRequestRequest): PullRequestInfo
    @PATCH("repos/{owner}/{repo}/pulls/{pull_number}")
    suspend fun updatePullRequest(@Path("owner") owner: String, @Path("repo") repo: String,
        @Path("pull_number") number: Int, @Body fields: Map<String, String>): PullRequestDetail
    @PUT("repos/{owner}/{repo}/pulls/{pull_number}/merge")
    suspend fun mergePullRequest(@Path("owner") owner: String, @Path("repo") repo: String,
        @Path("pull_number") number: Int, @Body request: MergePullRequestRequest): Response<MergePullRequestResponse>
    @PUT("repos/{owner}/{repo}/pulls/{pull_number}/update-branch")
    suspend fun updatePullRequestBranch(@Path("owner") owner: String, @Path("repo") repo: String,
        @Path("pull_number") number: Int, @Body request: UpdatePullRequestBranchRequest = UpdatePullRequestBranchRequest()): Response<UpdatePullRequestBranchResponse>
    @POST("repos/{owner}/{repo}/merges")
    suspend fun mergeBranches(@Path("owner") owner: String, @Path("repo") repo: String,
        @Body request: BranchMergeRequest): Response<BranchMergeResponse>

    @GET("repos/{owner}/{repo}/contents/{path}")
    suspend fun directoryContents(@Path("owner") owner: String, @Path("repo") repo: String,
        @Path(value = "path", encoded = true) path: String, @Query("ref") ref: String? = null): List<GitHubContent>
    @GET("repos/{owner}/{repo}/languages")
    suspend fun languages(@Path("owner") owner: String, @Path("repo") repo: String): Map<String, Long>
    @GET("repos/{owner}/{repo}/contributors")
    suspend fun contributors(@Path("owner") owner: String, @Path("repo") repo: String,
        @Query("per_page") perPage: Int = 10, @Query("page") page: Int = 1): List<ContributorInfo>
    @POST("repos/{owner}/{repo}/issues")
    suspend fun createIssue(@Path("owner") owner: String, @Path("repo") repo: String,
        @Body request: CreateIssueRequest): CreatedIssueResponse

    @PATCH("repos/{owner}/{repo}/issues/{issue_number}")
    suspend fun updateIssue(@Path("owner") owner: String, @Path("repo") repo: String,
        @Path("issue_number") number: Int, @Body fields: Map<String, String>): IssueInfo
    @GET("repos/{owner}/{repo}/issues/{issue_number}/comments")
    suspend fun issueComments(@Path("owner") owner: String, @Path("repo") repo: String,
        @Path("issue_number") number: Int, @Query("per_page") perPage: Int = 30): List<IssueCommentInfo>
    @POST("repos/{owner}/{repo}/issues/{issue_number}/comments")
    suspend fun createIssueComment(@Path("owner") owner: String, @Path("repo") repo: String,
        @Path("issue_number") number: Int, @Body request: Map<String, String>): IssueCommentInfo
    @GET("repos/{owner}/{repo}/issues")
    suspend fun issues(@Path("owner") owner: String, @Path("repo") repo: String,
        @Query("state") state: String = "all", @Query("per_page") perPage: Int = 30,
        @Query("page") page: Int = 1): List<IssueInfo>
    @GET("repos/{owner}/{repo}/pulls/{pull_number}/reviews")
    suspend fun pullRequestReviews(@Path("owner") owner: String, @Path("repo") repo: String,
        @Path("pull_number") number: Int, @Query("per_page") perPage: Int = 30): List<PullRequestReviewInfo>
    @GET("repos/{owner}/{repo}/pulls/{pull_number}/files")
    suspend fun pullRequestFiles(@Path("owner") owner: String, @Path("repo") repo: String,
        @Path("pull_number") number: Int, @Query("per_page") perPage: Int = 30): List<PullRequestFileInfo>
    @GET("repos/{owner}/{repo}/pulls/{pull_number}")
    suspend fun pullRequestDetail(@Path("owner") owner: String, @Path("repo") repo: String,
        @Path("pull_number") number: Int): PullRequestDetail

    @GET("repos/{owner}/{repo}/pulls")
    suspend fun pullRequests(@Path("owner") owner: String, @Path("repo") repo: String,
        @Query("state") state: String = "all", @Query("per_page") perPage: Int = 30,
        @Query("page") page: Int = 1): List<PullRequestInfo>
    @GET("repos/{owner}/{repo}/releases")
    suspend fun releases(@Path("owner") owner: String, @Path("repo") repo: String,
        @Query("per_page") perPage: Int = 20, @Query("page") page: Int = 1): List<ReleaseInfo>
    @GET("repos/{owner}/{repo}/commits/{ref}/check-runs")
    suspend fun checkRuns(@Path("owner") owner: String, @Path("repo") repo: String,
        @Path("ref") ref: String, @Query("per_page") perPage: Int = 100): CheckRunsResponse
    @GET("repos/{owner}/{repo}/compare/{base}...{head}")
    suspend fun compareBranches(@Path("owner") owner: String, @Path("repo") repo: String,
        @Path(value = "base", encoded = true) base: String,
        @Path(value = "head", encoded = true) head: String): CompareResponse

    @GET("repos/{owner}/{repo}/actions/runs/{run_id}/artifacts")
    suspend fun artifacts(@Path("owner") owner: String, @Path("repo") repo: String,
        @Path("run_id") runId: Long, @Query("per_page") perPage: Int = 100): ArtifactsResponse
}

object GitHubApiFactory {
    @Volatile private var cachedToken: String? = null
    @Volatile private var cachedApi: GitHubApi? = null

    @Synchronized
    fun clearCache() {
        cachedToken = null
        cachedApi = null
    }

    @Synchronized
    fun create(token: String? = null): GitHubApi {
        val normalizedToken = token?.takeIf { it.isNotBlank() }
        if (cachedApi != null && cachedToken == normalizedToken) return cachedApi!!
        val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS).addInterceptor { chain ->
                val request = chain.request().newBuilder()
                    .header("Accept", "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .header("User-Agent", "GitMon-Android")
                    .apply { normalizedToken?.let { header("Authorization", "Bearer $it") } }
                    .build()
                chain.proceed(request)
            }.build()
        val moshi = Moshi.Builder().add(KotlinJsonAdapterFactory()).build()
        val api = Retrofit.Builder().baseUrl("https://api.github.com/").client(client)
            .addConverterFactory(MoshiConverterFactory.create(moshi)).build().create(GitHubApi::class.java)
        cachedToken = normalizedToken
        cachedApi = api
        return api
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
