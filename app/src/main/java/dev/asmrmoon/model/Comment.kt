package dev.asmrmoon.model

class Permissions(val delete: Boolean)
class Comment(val id: Long, val author: Author?, val html: String?, val reply_count: Int,
    val created_at: String?, val can: Permissions?, val my_vote: Int, val up: Int, val down: Int)
