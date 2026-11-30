package com.example.myapplication.data

import java.net.URI
import java.security.MessageDigest

/** Identity is selected by pairing, never by the first discovered LAN peer. */
data class CompanionProfile(
    val serverId: String,
    val owner: String,
    val deviceId: String,
    val endpoint: String,
    val publicKeySha256: String,
    val credential: String,
    val accountId: String,
) {
    init {
        require(serverId.matches(Regex("[0-9a-f]{32}"))) { "Invalid paired server identity" }
        require(deviceId.matches(Regex("[0-9a-f]{32}"))) { "Invalid paired device identity" }
        require(accountId.matches(Regex("[0-9a-f]{64}"))) { "Invalid paired account identity" }
        require(owner.isNotBlank() && owner.length <= 320 && owner.none { it.code < 32 }) { "Invalid account identity" }
        require(normalizeCompanionEndpoint(endpoint) != null) { "A secure companion address is required" }
        require(publicKeySha256.matches(Regex("[0-9a-f]{64}"))) { "Invalid paired server key" }
        require(credential.matches(Regex("[A-Za-z0-9_-]{43}"))) { "Invalid device credential" }
    }

    val namespace: String get() = companionNamespace(serverId, accountId)

    // Kotlin's generated data-class toString would otherwise print the token.
    override fun toString() = "CompanionProfile(server=$serverId, credential=[redacted])"
}

fun companionNamespace(serverId: String, accountId: String): String =
    MessageDigest.getInstance("SHA-256").digest("$serverId\u0000$accountId".toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }

fun normalizeCompanionEndpoint(raw: String): String? = runCatching {
    val uri = URI(raw.trim())
    if (uri.scheme != "https" || uri.userInfo != null || uri.query != null || uri.fragment != null ||
        uri.path !in listOf(null, "", "/") || uri.host.isNullOrBlank()) return null
    val port = if (uri.port == -1) 8043 else uri.port
    if (port !in 1..65535) return null
    URI("https", null, uri.host, port, null, null, null).toASCIIString()
}.getOrNull()
