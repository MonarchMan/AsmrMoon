package dev.asmrmoon.data.remote.dto

class LoginRequest(val username: String, val password: String, val otp_code: String)
class LoginResult(val token: String?, val device_key: String? = null, val sso_id: String? = null)
/** 邮箱验证码区分注册和找回，注册以外的请求不发送用户名。 */
class SendCode(val email: String, val purpose: String)
class EmailAction(val email: String, val code: String, val password: String, val username: String? = null)
/** 账号资料与安全操作的站点报文，敏感字段禁止进入日志。 */
class ProfileUpdate(val username: String, val password: String, val sso_id: String)
class RemoteSession(val session_id: String?, val ua: String?, val last_active: Long?, val status: Int?)
class Eviction(val session_id: String)
class OtpSetup(val secret: String?, val qr: String?)
class OtpVerification(val code: String, val secret: String)
class Listening(val tier: Int?, val tier_name: String?, val tier_name_zh: String?,
    val played_seconds: Double?, val actual_played_seconds: Double?, val next_threshold: Long?,
    val bonus_seconds: Double?, val carryover_seconds: Double?, val thresholds: List<Long>?,
    val tiers: List<ListeningTier>?, val tier_names: List<String>?, val year_month: String?)

/** 站点动态等级表，门槛以秒为单位。 */
class ListeningTier(val level: Int, val name_zh: String?, val name_en: String?, val threshold_seconds: Long?)
