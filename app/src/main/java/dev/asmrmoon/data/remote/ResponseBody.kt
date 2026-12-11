package dev.asmrmoon.data.remote

import java.io.IOException

data class ResponseBody<T>(val code: Int, val message: String?, val data: T?)

class SiteError(val status: Int, val detail: String? = null) : IOException("Site response $status")

internal fun <T> ResponseBody<T>.checked(): T {
    if (code != 200 || data == null) throw SiteError(code)
    return data
}
