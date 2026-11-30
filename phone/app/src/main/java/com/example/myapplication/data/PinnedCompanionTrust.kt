package com.example.myapplication.data

import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Date
import javax.net.ssl.X509TrustManager

/** A local peer's public key is delivered by the desktop pairing code, out of band.
 * This trust manager is scoped to one connection, never installed globally.
 */
class PinnedCompanionTrust(
    expectedPublicKeySha256: String,
    private val now: () -> Date = { Date() },
) : X509TrustManager {
    private val expected: ByteArray

    init {
        require(expectedPublicKeySha256.matches(Regex("[0-9a-f]{64}"))) { "Invalid paired server key" }
        expected = expectedPublicKeySha256.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val certificate = chain?.firstOrNull() ?: throw CertificateException("The paired server supplied no certificate")
        if (authType.isNullOrBlank()) throw CertificateException("Missing server authentication type")
        certificate.checkValidity(now())
        val actual = MessageDigest.getInstance("SHA-256").digest(certificate.publicKey.encoded)
        if (!MessageDigest.isEqual(expected, actual)) {
            throw CertificateException("The server key changed. Check the desktop before pairing again.")
        }
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?): Unit =
        throw CertificateException("Companion client certificates are not supported")

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}
