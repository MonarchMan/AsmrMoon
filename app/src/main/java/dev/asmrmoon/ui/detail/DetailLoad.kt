package dev.asmrmoon.ui.detail

import dev.asmrmoon.data.remote.PasswordRequired
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.data.remote.dto.RemoteFile
import dev.asmrmoon.model.Restriction
import dev.asmrmoon.ui.components.describe
import retrofit2.HttpException

/** 一次只描述一件作品的资料请求。空简介也是成功，播放流的缓冲、失败与这里无关。 */
internal data class DetailLoad(
    val file: RemoteFile? = null,
    val restriction: Restriction? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val denied: Boolean = false,
) {
    /** 重试时保留遮罩和已读正文，只有中央按钮换成进度环。权限提示走独立入口。 */
    val retryCover get() = error != null && !denied && restriction == null

    /** 开始请求只保留可重试的错误，避免新请求仍显示已经失效的账号提示。 */
    fun begin() = copy(loading = true, error = error.takeIf { retryCover }, denied = false)

    /** 权限被撤销时去掉旧资料。普通网络故障仍可阅读此前成功加载的内容。 */
    fun failed(cause: Exception): DetailLoad {
        if (cause is PasswordRequired) return DetailLoad(restriction = Restriction("password"))
        val status = when (cause) {
            is SiteError -> cause.status
            is HttpException -> cause.code()
            else -> null
        }
        return if (status == 401 || status == 403) {
            DetailLoad(restriction = restriction, denied = true, error = describe(cause))
        } else copy(loading = false, denied = false, error = describe(cause))
    }
}
