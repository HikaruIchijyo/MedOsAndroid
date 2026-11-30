package com.example.myapplication.data

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext

class CompanionInvitation private constructor(
    val serverId: String,
    val owner: String,
    val endpoint: String,
    val publicKeySha256: String,
    internal val token: String,
    val expiresAt: Double,
    val accountId: String,
) {
    override fun toString() = "CompanionInvitation(server=$serverId, token=[redacted])"

    companion object {
        fun parse(text: String, nowSeconds: Long = java.lang.System.currentTimeMillis() / 1000): CompanionInvitation {
            try {
                val raw = text.trim()
                require(raw.length <= 8192 && raw.startsWith("MEDOS-PAIR:1:"))
                val encoded = raw.removePrefix("MEDOS-PAIR:1:")
                require(encoded.matches(Regex("[A-Za-z0-9_-]+")))
                val json = JSONObject(String(Base64.getUrlDecoder().decode(encoded), Charsets.UTF_8))
                val server = json.getString("server_id")
                val owner = json.getString("owner")
                val accountId = json.getString("account_id")
                val endpoint = normalizeCompanionEndpoint(json.getString("endpoint"))
                val pin = json.getString("spki_sha256")
                val token = json.getString("token")
                val expiry = json.getDouble("expires_at")
                require(server.matches(Regex("[0-9a-f]{32}")))
                require(accountId.matches(Regex("[0-9a-f]{64}")))
                require(owner.isNotBlank() && owner.length <= 320 && owner.none { it.code < 32 })
                require(endpoint != null && pin.matches(Regex("[0-9a-f]{64}")))
                require(token.matches(Regex("[A-Za-z0-9_-]{43}")))
                require(expiry.isFinite() && expiry > nowSeconds && expiry <= nowSeconds + 360)
                return CompanionInvitation(server, owner, endpoint, pin, token, expiry, accountId)
            } catch (_: Exception) {
                throw IllegalArgumentException("The pairing code is invalid or expired. Create a new code on your desktop and check both devices’ clocks.")
            }
        }
    }
}

class CompanionRequestException(val statusCode: Int) : IOException(
    when (statusCode) {
        401 -> "This device is no longer authorized. Pair with the desktop again."
        403 -> "Use the same local network as your paired desktop."
        409 -> "This change conflicts with the desktop. Refresh before trying again."
        else -> "The desktop could not complete this request (HTTP $statusCode)."
    }
)

/** Blocking I/O: callers run this on Dispatchers.IO. TLS is pinned per request. */
object CompanionTransport {
    fun pair(invitation: CompanionInvitation, deviceName: String): CompanionProfile {
        require(deviceName.isNotBlank() && deviceName.length <= 80 && deviceName.none { it.code < 32 })
        require(invitation.expiresAt > java.lang.System.currentTimeMillis() / 1000) { "Create a new pairing code on the desktop." }
        val body = JSONObject().put("token", invitation.token).put("name", deviceName)
        val reply = request(invitation.endpoint, invitation.publicKeySha256, "/v1/pair", body)
        return validatePairReply(invitation, reply)
    }

    internal fun validatePairReply(invitation: CompanionInvitation, reply: JSONObject): CompanionProfile {
        require(reply.optString("server_id") == invitation.serverId && reply.optString("owner") == invitation.owner &&
            reply.optString("account_id") == invitation.accountId) {
            "The desktop account changed during pairing. Create a new code."
        }
        return CompanionProfile(invitation.serverId, invitation.owner, reply.getString("device_id"),
            invitation.endpoint, invitation.publicKeySha256, reply.getString("credential"), invitation.accountId)
    }

    fun status(profile: CompanionProfile): JSONObject {
        val response = request(profile.endpoint, profile.publicKeySha256, "/v1/status", profile = profile)
        require(response.optString("server_id") == profile.serverId && response.optString("owner") == profile.owner &&
            response.optString("account_id") == profile.accountId &&
            response.optString("device_id") == profile.deviceId) { "The desktop account no longer matches this connection." }
        return response
    }

    internal fun request(endpoint: String, pin: String, path: String, body: JSONObject? = null,
                         profile: CompanionProfile? = null): JSONObject {
        val base = normalizeCompanionEndpoint(endpoint) ?: throw IllegalArgumentException("A secure companion address is required")
        require(path.matches(Regex("/v1/[a-z0-9/_-]+")))
        val uri = URI(base + path)
        val trust = PinnedCompanionTrust(pin)
        val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), SecureRandom()) }
        val connection = uri.toURL().openConnection() as HttpsURLConnection
        try {
            connection.sslSocketFactory = ssl.socketFactory
            // A LAN IP may change and has no public CA name. Both checks are still required:
            // the requested address must be the paired endpoint and the key must match.
            connection.hostnameVerifier = javax.net.ssl.HostnameVerifier { hostname, session ->
                hostname.equals(uri.host, ignoreCase = true) && runCatching {
                    trust.checkServerTrusted(session.peerCertificates.map { it as X509Certificate }.toTypedArray(), "paired")
                }.isSuccess
            }
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.useCaches = false
            connection.setRequestProperty("Accept", "application/json")
            if (profile != null) connection.setRequestProperty("Authorization", "Bearer ${profile.deviceId}.${profile.credential}")
            if (body != null) {
                val bytes = body.toString().toByteArray(Charsets.UTF_8)
                require(bytes.size <= 16_384)
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            val code = connection.responseCode
            if (code !in 200..299) throw CompanionRequestException(code)
            require(connection.contentLengthLong <= 65_536) { "The desktop response is too large" }
            val output = ByteArrayOutputStream()
            val deadline = java.lang.System.nanoTime() + 30_000_000_000L
            connection.inputStream.use { input ->
                val buffer = ByteArray(4096)
                while (true) {
                    check(java.lang.System.nanoTime() < deadline) { "The desktop response timed out" }
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= 65_536) { "The desktop response is too large" }
                    output.write(buffer, 0, count)
                }
            }
            return JSONObject(output.toString("UTF-8"))
        } finally {
            connection.disconnect()
        }
    }
}
