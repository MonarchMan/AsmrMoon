package dev.asmrmoon.data.remote

import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

object NetworkClient {
    fun publicClient() = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()

    fun site(client: OkHttpClient, baseUrl: String = "https://asmrmoon.com/"): AsmrMoonApi =
        Retrofit.Builder().baseUrl(baseUrl).client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build().create(AsmrMoonApi::class.java)

    fun community(client: OkHttpClient, baseUrl: String): ChatApi =
        Retrofit.Builder().baseUrl(baseUrl).client(client.newBuilder().followRedirects(false).build())
            .addConverterFactory(GsonConverterFactory.create()).build().create(ChatApi::class.java)
}
