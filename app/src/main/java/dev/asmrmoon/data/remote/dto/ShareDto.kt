package dev.asmrmoon.data.remote.dto

/** 分享的预览权由服务器判定。缺失或不明确的权限按禁止预览处理。 */
internal class ShareInfo(
    val share_id: String?, val name: String?, val has_password: Boolean?,
    val allow_preview: Boolean?, val authed: Boolean?, val access_limit: Long?,
    val remaining_accesses: Long?, val burn_after_read: Boolean?,
)

/** 请求和响应均禁止生成包含密码与令牌的字符串表示。 */
internal class ShareAuth(val share_id: String, val password: String)
internal class ShareToken(val token: String?)
internal class ShareRequest(
    val share_id: String, val path: String, val token: String?, val page: Int? = null,
    val per_page: Int? = if (page == null) null else 40,
)

internal class ShareItem(
    val name: String?, val path: String?, val is_dir: Boolean?, val preview_url: String?,
)

internal class ShareDetail(val item: ShareItem?)
internal class SharePage(val content: List<ShareItem?>?, val has_more: Boolean?)
