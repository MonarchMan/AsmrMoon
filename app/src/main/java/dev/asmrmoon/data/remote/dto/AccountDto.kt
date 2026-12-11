package dev.asmrmoon.data.remote.dto

class LoginRequest(val username: String, val password: String, val otp_code: String)
class LoginResult(val token: String?)
class Listening(val tier: Int?, val tier_name: String?, val tier_name_zh: String?,
    val played_seconds: Double?, val actual_played_seconds: Double?, val next_threshold: Long?,
    val bonus_seconds: Double?, val carryover_seconds: Double?, val thresholds: List<Long>?,
    val tiers: List<ListeningTier>?, val tier_names: List<String>?, val year_month: String?)

/** 站点动态等级表，门槛以秒为单位。 */
class ListeningTier(val level: Int, val name_zh: String?, val name_en: String?, val threshold_seconds: Long?)
