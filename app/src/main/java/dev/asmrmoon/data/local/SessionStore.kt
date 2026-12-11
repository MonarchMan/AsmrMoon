package dev.asmrmoon.data.local

interface SessionStore {
    val clientId: String
    fun read(): String?
    fun write(token: String?)
}
