package dev.asmrmoon.model

/** 不接收密码字段。站点修改资料要求原样保留第三方绑定。 */
class Account(val username: String?, val disabled: Boolean, val avatar: String?, val avatar_large: String?,
    val email: String? = null, val otp: Boolean = false, val sso_id: String? = null)
