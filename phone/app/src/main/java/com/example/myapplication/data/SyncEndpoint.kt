package com.example.myapplication.data

import java.net.URI

/** A laptop backend endpoint, without credentials, content paths or query parameters. */
fun normalizeSyncEndpoint(raw: String): String? = runCatching {
    val clean = raw.trim().takeIf { it.isNotEmpty() } ?: return null
    val uri = URI(if (clean.contains("://")) clean else "http://$clean")
    if (uri.scheme !in setOf("http", "https") || uri.userInfo != null || uri.query != null ||
        uri.fragment != null || uri.path !in listOf(null, "", "/")) return null
    val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
    val port = if (uri.port == -1) 8002 else uri.port
    if (port !in 1..65535) return null
    "${uri.scheme}://$host:$port"
}.getOrNull()
