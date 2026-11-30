package com.example.myapplication.data

import org.junit.Assert.*
import org.junit.Test
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Date

class PinnedCompanionTrustTest {
    private fun certificate(name: String) = javaClass.getResourceAsStream("/companion/$name.pem").use {
        CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate
    }

    private fun pin(cert: X509Certificate) = MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded)
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    @Test fun only_the_out_of_band_server_key_is_accepted() {
        val trusted = certificate("paired")
        val manager = PinnedCompanionTrust(pin(trusted)) { Date(trusted.notBefore.time + 1000) }
        manager.checkServerTrusted(arrayOf(trusted), "RSA")
        try {
            manager.checkServerTrusted(arrayOf(certificate("different")), "RSA")
            fail("A different server key must be rejected")
        } catch (_: CertificateException) { }
    }

    @Test fun expired_and_missing_certificates_are_rejected() {
        val trusted = certificate("paired")
        val expired = PinnedCompanionTrust(pin(trusted)) { Date(trusted.notAfter.time + 1000) }
        try { expired.checkServerTrusted(arrayOf(trusted), "RSA"); fail() } catch (_: CertificateException) { }
        try { expired.checkServerTrusted(emptyArray(), "RSA"); fail() } catch (_: CertificateException) { }
    }
}
