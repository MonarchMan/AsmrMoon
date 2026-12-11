package dev.asmrmoon.util

fun childPath(parent: String, name: String) =
    "/" + listOf(parent.trim('/'), name.trim('/')).filter { it.isNotEmpty() }.joinToString("/")
