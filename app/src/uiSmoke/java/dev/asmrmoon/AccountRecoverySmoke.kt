package dev.asmrmoon

import dev.asmrmoon.data.local.SessionStore
import dev.asmrmoon.data.repository.AccountRepository
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/** 在独立验收包内重放账号恢复与切换，仅使用内存凭据和本机响应。 */
fun verifyAccountRecovery() = runBlocking(Dispatchers.IO) {
    withTimeout(20_000) {
        val store = object : SessionStore {
            override val clientId = "recovery-fixture"
            private var value: String? = "sample"
            override fun read() = value
            override fun write(token: String?) { value = token }
        }
        val started = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val calls = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val body = when (chain.request().url.encodedPath) {
                "/api/auth/logout" -> """{"code":200}"""
                "/api/auth/login/hash" -> """{"code":200,"data":{"token":"sample"}}"""
                "/api/me" -> when (calls.incrementAndGet()) {
                    1 -> """{"code":200,"data":[]}"""
                    2 -> """{"code":200,"data":{"username":"first"}}"""
                    3 -> """{"code":503}"""
                    4 -> {
                        started.countDown()
                        if (!resume.await(10, TimeUnit.SECONDS)) throw IOException("等待切换账号超时")
                        """{"code":200,"data":{"username":"first"}}"""
                    }
                    5 -> """{"code":200,"data":{"username":"second"}}"""
                    6 -> """{"code":401}"""
                    else -> throw IOException("意外的身份查询")
                }
                else -> throw IOException("非验收接口")
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        val account = AccountRepository(client, store, "https://recovery.invalid/")
        // 1、错误结构不丢失已存凭据，重试成功后临时故障保留真实用户名。
        account.restore()
        check(account.username.value == "已保存的账号" && store.read() == "sample")
        account.restore()
        account.restore()
        check(account.username.value == "first" && store.read() == "sample")
        // 2、切换到使用相同测试令牌的新身份后，才放行旧账号的响应。
        val old = async(Dispatchers.IO) { account.restore() }
        try {
            check(started.await(10, TimeUnit.SECONDS))
            account.logout()
            account.login("second", "sample", "")
        } finally {
            resume.countDown()
        }
        old.await()
        check(account.username.value == "second" && store.read() == "sample")
        // 3、新账号明确失效才退出，退出后不再发出身份请求。
        account.restore()
        account.restore()
        check(account.username.value == null && store.read() == null && calls.get() == 6)
    }
}
