package dev.asmrmoon.data.repository

import dev.asmrmoon.data.remote.PublicShareApi
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.data.remote.checked
import dev.asmrmoon.data.remote.dto.*
import dev.asmrmoon.domain.ShareLink
import dev.asmrmoon.domain.shareSegment
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.util.classify
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException

/** 分享条目只包含会话内的相对路径与展示信息，不得当作普通目录入库。 */
internal class SharedEntry(val name: String, val path: String, val kind: MediaType?)
internal class SharedPage(val rows: List<SharedEntry>, val next: Int?)
internal class SharedPreview(val url: String, val kind: MediaType)

/** 每条外部链接独立持有一次密码会话。没有显式预览权时不请求目录或媒体。 */
internal class PublicShareRepository(private val api: PublicShareApi, val link: ShareLink) {
    private var token: String? = null
    private var allowed = false
    private var requiresPassword = false

    /** 1、先读取匿名权限及访问限制。分享页可能消耗访问次数，由界面确认后调用。 */
    suspend fun inspect(): ShareInfo {
        clear()
        val info = api.info(link.id).checked()
        if (info.share_id != link.id || info.has_password == null) throw IOException()
        requiresPassword = info.has_password
        val exhausted = (info.access_limit ?: 0L) > 0 && info.remaining_accesses == 0L
        allowed = !exhausted && info.allow_preview == true && (requiresPassword || info.authed == true)
        return info
    }

    /** 2、只保存校验结果，不保存密码或依赖链接自带的票据。 */
    suspend fun unlock(password: String) {
        if (!allowed || !requiresPassword) throw SiteError(403)
        token = null
        token = api.authenticate(ShareAuth(link.id, password)).checked().token
            ?.takeIf { it.isNotBlank() } ?: throw SiteError(401)
    }

    private fun request(path: String, page: Int? = null): ShareRequest {
        if (!allowed) throw SiteError(403)
        if (requiresPassword && token == null) throw SiteError(401)
        if (path != "/" && (!path.startsWith('/') || !path.drop(1).split('/').all(::shareSegment))) throw IOException()
        return ShareRequest(link.id, path, token, page)
    }

    /** 3、目录链接也可能直接指向目录中的一个文件。校验本站返回的相对路径。 */
    private suspend fun item(path: String): ShareItem =
        api.get(request(path)).checked().item?.takeIf { it.path == path && it.is_dir != null } ?: throw IOException()

    private fun entry(item: ShareItem): SharedEntry? {
        val name = item.name?.takeIf(::shareSegment) ?: return null
        return SharedEntry(name, item.path ?: return null, classify(name, item.is_dir ?: return null))
    }

    suspend fun open(): SharedEntry = entry(item(link.path)) ?: throw IOException()

    /** 4、拒绝列表中跨目录、重名或畸形的子路径。整页过滤后仍采用服务端翻页标记。 */
    suspend fun page(path: String, number: Int): SharedPage {
        val rows = api.list(request(path, number)).checked()
        val prefix = path.trimEnd('/') + "/"
        val children = rows.content.orEmpty().filterNotNull().mapNotNull(::entry)
            .filter { it.path == prefix + it.name }.distinctBy { it.path }
        return SharedPage(children, if (rows.has_more == true) number + 1 else null)
    }

    /** 5、点播时重查权限，绝不把下载地址当作预览地址。只能请求当前分享对应的原始文件。 */
    suspend fun preview(row: SharedEntry): SharedPreview {
        val file = item(row.path)
        val kind = entry(file)?.kind ?: throw SiteError(403)
        if (kind == MediaType.FOLDER || kind != row.kind || row.name != file.name) throw SiteError(403)
        val raw = file.preview_url ?: throw SiteError(403)
        val url = "https://asmrmoon.com/".toHttpUrl().resolve(raw) ?: throw IOException()
        val parts = url.pathSegments
        val suffix = if (row.path == "/") emptyList() else row.path.drop(1).split('/')
        if (!url.isHttps || url.host != "asmrmoon.com" || url.port != 443 ||
            url.username.isNotEmpty() || url.password.isNotEmpty() || url.fragment != null ||
            parts.firstOrNull() !in setOf("sp", "sd") || parts.getOrNull(1) != link.id || parts.drop(2) != suffix ||
            url.queryParameterValues("type") != listOf("preview") ||
            url.queryParameterValues("auth") != listOfNotNull(token)) throw IOException()
        return SharedPreview(url.toString(), kind)
    }

    fun clear() {
        allowed = false
        requiresPassword = false
        token = null
    }
}
