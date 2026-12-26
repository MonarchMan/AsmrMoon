package dev.asmrmoon.data.remote

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import dev.asmrmoon.data.remote.dto.CommentPage
import dev.asmrmoon.data.remote.dto.PageRights
import dev.asmrmoon.data.remote.dto.PostComment
import dev.asmrmoon.data.remote.dto.Report
import dev.asmrmoon.data.remote.dto.ThreadContext
import dev.asmrmoon.data.remote.dto.Vote
import retrofit2.http.*

interface ChatApi {
    @GET("page")
    suspend fun page(@Header("Authorization") auth: String): ResponseBody<PageRights>
    @GET("comments?limit=20")
    suspend fun comments(@Header("Authorization") auth: String, @Query("sort") sort: String,
        @Query("cursor") cursor: String?): ResponseBody<CommentPage>
    @GET("comments/{id}/replies?limit=10&depth=1&sort=hot")
    suspend fun replies(@Header("Authorization") auth: String, @Path("id") id: Long,
        @Query("cursor") cursor: String?): ResponseBody<CommentPage>
    @GET("comments/{id}/context")
    suspend fun context(@Header("Authorization") auth: String, @Path("id") id: Long): ResponseBody<ThreadContext>
    @GET("users/{uuid}/card")
    suspend fun card(@Header("Authorization") auth: String, @Path("uuid") uuid: String): ResponseBody<JsonObject>
    @GET("emoticons")
    suspend fun emoji(): ResponseBody<JsonObject>
    @GET("users/search")
    suspend fun mentions(@Header("Authorization") auth: String, @Query("q") text: String): ResponseBody<JsonObject>
    @Multipart
    @POST("images")
    suspend fun image(@Header("Authorization") auth: String, @Part file: okhttp3.MultipartBody.Part): ResponseBody<JsonObject>
    /** 站点可能只确认成功，也可能直接返回评论或将其放在 data.comment 中。 */
    @POST("comments")
    suspend fun publish(@Header("Authorization") auth: String, @Body body: PostComment): ResponseBody<JsonElement>
    @PUT("comments/{id}/vote")
    suspend fun vote(@Header("Authorization") auth: String, @Path("id") id: Long, @Body vote: Vote): ResponseBody<Any>
    @DELETE("comments/{id}")
    suspend fun delete(@Header("Authorization") auth: String, @Path("id") id: Long): ResponseBody<Any>
    @POST("comments/{id}/report")
    suspend fun report(@Header("Authorization") auth: String, @Path("id") id: Long, @Body report: Report): ResponseBody<Any>
    @GET("me")
    suspend fun me(@Header("Authorization") auth: String): ResponseBody<JsonObject>
    @GET("me/comments?limit=20")
    suspend fun mine(@Header("Authorization") auth: String, @Query("cursor") cursor: String?,
        @Query("q") query: String? = null): ResponseBody<JsonObject>
    @DELETE("me/comments/{id}")
    suspend fun deleteMine(@Header("Authorization") auth: String, @Path("id") id: Long): ResponseBody<JsonObject>
    @PUT("me/settings")
    suspend fun saveSettings(@Header("Authorization") auth: String, @Body body: JsonObject): ResponseBody<JsonObject>
    @PUT("blocks/{uuid}")
    suspend fun block(@Header("Authorization") auth: String, @Path("uuid") uuid: String): ResponseBody<Any>
    @DELETE("blocks/{uuid}")
    suspend fun unblock(@Header("Authorization") auth: String, @Path("uuid") uuid: String): ResponseBody<Any>
    @GET("recent_comments?limit=20")
    suspend fun recent(@Header("Authorization") auth: String, @Query("cursor") cursor: String?): ResponseBody<JsonObject>
    @GET("notifications?limit=20")
    suspend fun notifications(@Header("Authorization") auth: String, @Query("cursor") cursor: String?,
        @Query("unread") unread: Int? = null): ResponseBody<JsonObject>
    @POST("notifications/read")
    suspend fun markRead(@Header("Authorization") auth: String, @Body body: JsonObject): ResponseBody<JsonObject>
    @GET("notifications/unread_count")
    suspend fun unread(@Header("Authorization") auth: String): ResponseBody<JsonObject>
    @GET("blocks")
    suspend fun blocks(@Header("Authorization") auth: String): ResponseBody<JsonObject>
}
