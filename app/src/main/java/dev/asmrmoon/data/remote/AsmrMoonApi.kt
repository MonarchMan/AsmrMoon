package dev.asmrmoon.data.remote

import dev.asmrmoon.data.remote.dto.AddFavorite
import dev.asmrmoon.data.remote.dto.Directory
import dev.asmrmoon.data.remote.dto.FavoriteAuthor
import dev.asmrmoon.data.remote.dto.FavoritePage
import dev.asmrmoon.data.remote.dto.FavoritePaths
import dev.asmrmoon.data.remote.dto.FavoriteStatus
import dev.asmrmoon.data.remote.dto.FileRequest
import dev.asmrmoon.data.remote.dto.LabelPage
import dev.asmrmoon.data.remote.dto.ListRequest
import dev.asmrmoon.data.remote.dto.Listening
import dev.asmrmoon.data.remote.dto.ListeningTier
import dev.asmrmoon.data.remote.dto.LoginRequest
import dev.asmrmoon.data.remote.dto.LoginResult
import dev.asmrmoon.data.remote.dto.ProfileUpdate
import dev.asmrmoon.data.remote.dto.SendCode
import dev.asmrmoon.data.remote.dto.EmailAction
import dev.asmrmoon.data.remote.dto.RemoteSession
import dev.asmrmoon.data.remote.dto.Eviction
import dev.asmrmoon.data.remote.dto.OtpSetup
import dev.asmrmoon.data.remote.dto.OtpVerification
import okhttp3.MultipartBody
import retrofit2.http.DELETE
import retrofit2.http.Multipart
import retrofit2.http.Part
import dev.asmrmoon.data.remote.dto.PlayUpdate
import dev.asmrmoon.data.remote.dto.RemoteFile
import dev.asmrmoon.data.remote.dto.RemoveFavorite
import dev.asmrmoon.data.remote.dto.Reorder
import dev.asmrmoon.data.remote.dto.Replay
import dev.asmrmoon.data.remote.dto.SearchRequest
import dev.asmrmoon.data.remote.dto.SiteItem
import dev.asmrmoon.data.remote.dto.StartPlay
import dev.asmrmoon.data.remote.dto.StartResult
import dev.asmrmoon.data.remote.dto.Ticket
import dev.asmrmoon.model.Account
import dev.asmrmoon.model.Artwork
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Query
import retrofit2.http.Tag

/** 仅供本地拦截器核对身份。标记不包含令牌，不作为请求头、查询参数或正文发送。 */
class IdentityCheck internal constructor(internal val generation: Long, internal var revision: Long)

interface AsmrMoonApi {
    @POST("api/moonchat/ticket")
    suspend fun pageTicket(@Body body: FileRequest): ResponseBody<Ticket>
    @POST("api/moonchat/user_ticket")
    suspend fun userTicket(@Body body: Map<String, String> = emptyMap()): ResponseBody<Ticket>
    @GET("api/me/moonchat/email_prefs")
    suspend fun emailPrefs(): ResponseBody<com.google.gson.JsonObject>
    @POST("api/me/moonchat/email_prefs")
    suspend fun saveEmail(@Body body: com.google.gson.JsonObject): ResponseBody<com.google.gson.JsonObject>

    @POST("api/public/analytics/play/start")
    suspend fun startPlay(@Body body: StartPlay): ResponseBody<StartResult>
    @POST("api/public/analytics/play/heartbeat")
    suspend fun heartbeat(@Body body: PlayUpdate): ResponseBody<Any>
    @POST("api/public/analytics/play/end")
    suspend fun endPlay(@Body body: PlayUpdate): ResponseBody<Any>
    @POST("api/public/analytics/play/replay")
    suspend fun replay(@Body body: Replay): ResponseBody<Any>

    @GET("api/public/settings")
    suspend fun settings(): ResponseBody<Artwork>

    @GET("api/me/listening")
    suspend fun listening(): ResponseBody<Listening>

    @GET("api/public/analytics/tier-names")
    suspend fun tiers(): ResponseBody<List<ListeningTier>>

    @GET("api/label/list")
    suspend fun labels(): ResponseBody<LabelPage>
    @GET("api/label_file_binding/get_file_by_label")
    suspend fun tagged(@Query("label_id") id: Long): ResponseBody<List<SiteItem>>
    @GET("api/favorite/authors")
    suspend fun authors(): ResponseBody<List<FavoriteAuthor>>
    @POST("api/favorite/reorder")
    suspend fun reorder(@Body body: Reorder): ResponseBody<Any>
    @GET("api/favorite/list")
    suspend fun favorites(@Query("cursor") cursor: Long, @Query("page_size") limit: Int = 50, @Query("author") author: String? = null): ResponseBody<FavoritePage>

    @POST("api/favorite/status")
    suspend fun status(@Body body: FavoritePaths): ResponseBody<FavoriteStatus>

    @POST("api/favorite/add")
    suspend fun add(@Body body: AddFavorite): ResponseBody<Any>

    @POST("api/favorite/remove")
    suspend fun remove(@Body body: RemoveFavorite): ResponseBody<Any>

    @POST("api/auth/login/hash")
    suspend fun login(@Body body: LoginRequest): ResponseBody<LoginResult>

    @POST("api/auth/send_code")
    suspend fun sendCode(@Body body: SendCode): ResponseBody<Any>
    @POST("api/auth/register")
    suspend fun register(@Body body: EmailAction): ResponseBody<Any>
    @POST("api/auth/reset_pwd")
    suspend fun resetPassword(@Body body: EmailAction): ResponseBody<Any>
    /** 保留站点返回的 302，由系统浏览器执行 Google 授权。 */
    @GET("api/auth/sso")
    suspend fun google(@Query("method") method: String, @Query("client_id") device: String): retrofit2.Response<okhttp3.ResponseBody>
    @GET("api/auth/sso_callback")
    suspend fun googleCallback(@Query("method") method: String, @Query("state") state: String,
        @Query("code") code: String): retrofit2.Response<okhttp3.ResponseBody>

    @GET("api/me")
    suspend fun me(@Tag check: IdentityCheck? = null): ResponseBody<Account>

    @GET("api/me/sessions")
    suspend fun sessions(): ResponseBody<List<RemoteSession>>
    @POST("api/me/sessions/evict")
    suspend fun evict(@Body body: Eviction): ResponseBody<Any>
    @POST("api/me/update")
    suspend fun updateProfile(@Body body: ProfileUpdate): ResponseBody<Any>
    @Multipart
    @POST("api/me/avatar")
    suspend fun uploadAvatar(@Part file: MultipartBody.Part): ResponseBody<Any>
    @DELETE("api/me/avatar")
    suspend fun removeAvatar(): ResponseBody<Any>
    @POST("api/auth/2fa/generate")
    suspend fun generateOtp(): ResponseBody<OtpSetup>
    @POST("api/auth/2fa/verify")
    suspend fun verifyOtp(@Body body: OtpVerification): ResponseBody<Any>

    @GET("api/auth/logout")
    suspend fun logout(): ResponseBody<Any>

    @POST("api/fs/list")
    suspend fun list(@Body body: ListRequest): ResponseBody<Directory>

    @POST("api/fs/search")
    suspend fun search(@Body body: SearchRequest): ResponseBody<Directory>

    @POST("api/fs/get")
    suspend fun get(@Body body: FileRequest): ResponseBody<RemoteFile>

}
