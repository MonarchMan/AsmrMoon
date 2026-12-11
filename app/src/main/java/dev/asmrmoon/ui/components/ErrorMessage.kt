package dev.asmrmoon.ui.components

import dev.asmrmoon.data.remote.SiteError
import java.io.IOException
import retrofit2.HttpException

internal fun describe(e: Exception): String = when (e) {
    is SiteError -> when (e.status) {
        429 -> "请求过于频繁，请稍后再试"
        401, 403 -> "当前账号无权访问，请检查登录状态或会员权限"
        else -> "站点返回错误（${e.status}）"
    }
    is java.net.SocketTimeoutException -> "站点响应超时，请重试"
    is HttpException -> when (e.code()) {
        401 -> "凭证已过期，请刷新或重新登录（HTTP 401）"
        403 -> "服务拒绝了此请求（HTTP 403）"
        429 -> "请求过于频繁，请稍后再试"
        else -> "请求失败（HTTP ${e.code()}）"
    }
    is IOException -> "无法读取资源，请检查网络或站点访问权限"
    else -> "资源解析失败，请稍后重试"
}
