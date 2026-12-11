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
import dev.asmrmoon.data.remote.dto.LoginRequest
import dev.asmrmoon.data.remote.dto.LoginResult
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

interface AsmrMoonApi {
    @POST("api/moonchat/ticket")
    suspend fun pageTicket(@Body body: FileRequest): ResponseBody<Ticket>
    @POST("api/moonchat/user_ticket")
    suspend fun userTicket(@Body body: Map<String, String> = emptyMap()): ResponseBody<Ticket>
    @GET("api/me/moonchat/email_prefs")
    suspend fun emailPrefs(): ResponseBody<com.google.gson.JsonObject>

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

    @GET("api/me")
    suspend fun me(): ResponseBody<Account>

    @GET("api/auth/logout")
    suspend fun logout(): ResponseBody<Any>

    @POST("api/fs/list")
    suspend fun list(@Body body: ListRequest): ResponseBody<Directory>

    @POST("api/fs/search")
    suspend fun search(@Body body: SearchRequest): ResponseBody<Directory>

    @POST("api/fs/get")
    suspend fun get(@Body body: FileRequest): ResponseBody<RemoteFile>

}
