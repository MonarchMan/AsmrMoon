package dev.asmrmoon.model

/** 社区作者的等级来自评论响应，匿名或旧版响应可以缺少身份类型和等级。 */
class Author(
    val uuid: String?,
    val name: String?,
    val tier: Int? = null,
    val kind: String? = null,
    val pic: String? = null,
)
