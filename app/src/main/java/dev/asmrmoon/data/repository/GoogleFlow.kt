package dev.asmrmoon.data.repository

import com.google.gson.Gson
import dev.asmrmoon.data.remote.AsmrMoonApi
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.data.remote.dto.LoginResult
import java.util.concurrent.atomic.AtomicReference
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 站点发起的 Google 网页授权。只接受本进程主动发起、身份一致且未过期的一次回调。 */
internal class GoogleFlow(private val now: () -> Long = System::nanoTime) {
    private class Pending(val owner: String?, val method: String, val state: String, val since: Long)
    private val pending = AtomicReference<Pending?>()
    fun cancel() { pending.set(null) }

    /** 1、站点指定的授权入口、回调和方法必须全部匹配，不自动跟随跳转。 */
    suspend fun start(api: AsmrMoonApi, client: String, owner: String?): String {
        cancel()
        val method = if (owner == null) "sso_get_token" else "get_sso_id"
        val response = api.google(method, client)
        response.errorBody()?.close()
        response.body()?.close()
        val url = response.headers()["Location"]?.toHttpUrlOrNull() ?: throw SiteError(502)
        val state = url.queryParameter("state") ?: throw SiteError(502)
        if (response.code() != 302 || !url.isHttps || url.host != "accounts.google.com" ||
            url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty() ||
            url.encodedPath != "/o/oauth2/v2/auth" || url.queryParameter("response_type") != "code" ||
            url.queryParameterValues("redirect_uri") != listOf("https://asmrmoon.com/api/auth/sso_callback?method=$method") ||
            url.queryParameterValues("state").size != 1 || state.length !in 12..256) throw SiteError(502)
        pending.set(Pending(owner, method, state, now()))
        return url.toString()
    }

    /** 2、校验回调再消费 state，仅向固定站点接口提交授权结果。不加载 HTML 或执行脚本。 */
    suspend fun finish(api: AsmrMoonApi, link: String, owner: String?): LoginResult {
        val request = pending.get() ?: throw SiteError(401)
        val url = link.toHttpUrlOrNull() ?: throw SiteError(400)
        if (!url.isHttps || url.host != "asmrmoon.com" || url.port != 443 || url.username.isNotEmpty() ||
            url.password.isNotEmpty() || url.encodedPath != "/api/auth/sso_callback" || url.fragment != null ||
            url.queryParameterValues("state") != listOf(request.state) ||
            url.queryParameterValues("method") != listOf(request.method) || owner != request.owner ||
            now() - request.since !in 0L..300_000_000_000L ||
            !pending.compareAndSet(request, null)) throw SiteError(401)
        val code = url.queryParameterValues("code").singleOrNull()?.takeIf { it.length in 1..4096 } ?: throw SiteError(400)
        val response = api.googleCallback(request.method, request.state, code)
        response.errorBody()?.close()
        val html = response.body()?.use { it.string() } ?: throw SiteError(401)
        // 3、仅解码 AList 回调中的固定 JSON 消息。无法确认登录结果时不保存会话。
        val json = Regex("""window\.opener\.postMessage\(\s*(\{[^{}]{1,16384}\})\s*,""")
            .find(html)?.groupValues?.get(1) ?: throw SiteError(401)
        val result = Gson().fromJson(json, LoginResult::class.java)
        if (owner == null && result.token.isNullOrBlank() || owner != null && result.sso_id.isNullOrBlank()) throw SiteError(401)
        return result
    }
}
