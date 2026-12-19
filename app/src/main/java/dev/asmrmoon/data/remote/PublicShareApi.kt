package dev.asmrmoon.data.remote

import dev.asmrmoon.data.remote.dto.*
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.*

/** 匿名访问使用无账号、无 Cookie 的客户端。密码和短期票据仅提交到固定站点。 */
internal interface PublicShareApi {
    @GET("api/public/share/info")
    suspend fun info(@Query("share_id") id: String): ResponseBody<ShareInfo>
    @POST("api/public/share/auth")
    suspend fun authenticate(@Body body: ShareAuth): ResponseBody<ShareToken>
    @POST("api/public/share/get")
    suspend fun get(@Body body: ShareRequest): ResponseBody<ShareDetail>
    @POST("api/public/share/list")
    suspend fun list(@Body body: ShareRequest): ResponseBody<SharePage>

    companion object {
        fun create(http: OkHttpClient, site: String = "https://asmrmoon.com/"): PublicShareApi =
            Retrofit.Builder().baseUrl(site).client(http.newBuilder()
                .followRedirects(false).retryOnConnectionFailure(false).build())
                .addConverterFactory(GsonConverterFactory.create()).build().create(PublicShareApi::class.java)
    }
}
