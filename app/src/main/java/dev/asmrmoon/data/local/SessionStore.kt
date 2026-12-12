package dev.asmrmoon.data.local

interface SessionStore {
    val clientId: String
    fun read(): String?
    fun write(token: String?)
    /** 旧版凭据缺少设备摘要时仍可恢复，禁止猜测本机身份。 */
    fun begin(token: String, deviceDigest: String?) = write(token)
    fun deviceDigest(): String? = null
}
