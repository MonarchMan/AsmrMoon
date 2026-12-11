package dev.asmrmoon.data.remote.dto

class LoginRequest(val username: String, val password: String, val otp_code: String)
class LoginResult(val token: String?)
class Listening(val tier: Int?, val tier_name: String?, val tier_name_zh: String?,
    val played_seconds: Double?, val actual_played_seconds: Double?, val next_threshold: Long?)
