package dev.asmrmoon.data.remote

import dev.asmrmoon.data.remote.dto.*
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 站点明确要求密码时引导输入，普通的 403 不应询问密码。 */
internal class PasswordRequired : IOException()

/** 只给本站资源请求补齐密码。凭据不进入队列、缓存、Intent 或媒体请求。 */
internal class DirectoryAccess(private val site: AsmrMoonApi) : AsmrMoonApi by site {
    private val keys = mutableMapOf<String, String>()
    private val active = MutableStateFlow<Set<String>>(emptySet())
    val unlocked = active.asStateFlow()
    @Volatile private var generation = 0L

    /** 1、先让服务器验证目标路径。切换身份后，旧请求的结果一律作废。 */
    suspend fun unlock(path: String, password: String) {
        require(valid(path) && password.isNotEmpty())
        val epoch = generation
        val response = site.get(FileRequest(path, password))
        if (response.code == 403 || response.data?.locked?.reason == "password") throw PasswordRequired()
        if (response.checked().locked != null) throw SiteError(403)
        synchronized(this) {
            if (generation != epoch) throw SiteError(401)
            keys[path] = password
            active.value = keys.keys.toSet()
        }
    }

    /** 2、按完整路径段匹配最近的父目录，避免 /a 的密码发给 /ab 或全站搜索。 */
    private fun valid(path: String) = path.startsWith('/') && '\\' !in path &&
        path.split('/').none { it == ".." || it == "." }
    @Synchronized private fun match(path: String) = if (!valid(path)) null else
        keys.keys.filter { path == it || path.startsWith(it.trimEnd('/') + "/") }.maxByOrNull { it.length }

    @Synchronized private fun key(path: String) = keys[match(path)].orEmpty()
    fun protected(path: String) = match(path) != null

    /** 3、密码已更改时撤销旧密钥。保留网络错误与普通权限错误的语义。 */
    private fun <T> ResponseBody<T>.checkPassword(path: String, password: String): ResponseBody<T> {
        if (code != 200 && (message.orEmpty().contains("password", true) || message.orEmpty().contains("密码"))) {
            synchronized(this@DirectoryAccess) {
                match(path)?.let { if (keys[it] == password) keys.remove(it) }
                active.value = keys.keys.toSet()
            }
            throw PasswordRequired()
        }
        return this
    }

    override suspend fun get(body: FileRequest) = body.password.ifEmpty { key(body.path) }.let {
        site.get(body.copy(password = it)).checkPassword(body.path, it)
    }
    override suspend fun list(body: ListRequest) = body.password.ifEmpty { key(body.path) }.let {
        site.list(body.copy(password = it)).checkPassword(body.path, it)
    }
    override suspend fun search(body: SearchRequest) = body.password.ifEmpty { key(body.parent) }.let {
        site.search(body.copy(password = it)).checkPassword(body.parent, it)
    }
    override suspend fun pageTicket(body: FileRequest) = site.pageTicket(body.copy(password = key(body.path)))
    override suspend fun add(body: AddFavorite) = site.add(body.copy(password = key(body.path)))

    /** 登录身份边界也适用于游客临时输入的目录密码。 */
    @Synchronized fun clear() {
        generation++
        keys.clear()
        active.value = emptySet()
    }
}
