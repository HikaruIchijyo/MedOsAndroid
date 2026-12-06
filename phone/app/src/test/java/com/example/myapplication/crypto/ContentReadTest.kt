package com.example.myapplication.crypto

import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContentReadTest {
    @Test fun short_sync_word_does_not_bypass_the_media_credential_boundary() {
        val opaque = ByteArray(16).apply { this[0] = -1; this[1] = -32 }
        val missing = object : ContentAccess {
            override fun <T> read(need: ContentNeed, operation: (ByteArray) -> T): T = throw ContentFailure(ContentCode.REQUIRED, need)
        }
        for (name in listOf("item.png", "item.mp3")) {
            val error = runCatching { UWorldCrypto.decryptMedia(name, opaque, missing) }.exceptionOrNull()
            assertEquals(ContentCode.REQUIRED, (error as? ContentFailure)?.code)
        }
    }

    @Test fun overrides_resolve_by_need_without_trying_another_value() {
        val fields = ContentField.entries.toSet()
        assertEquals(ContentField.AMBOSS, ContentNeed.LIBRARY.select(fields))
        assertEquals(ContentField.UWORLD, ContentNeed.QBANK.select(fields))
        assertEquals(ContentField.COMMON, ContentNeed.QBANK.select(setOf(ContentField.COMMON)))
        assertEquals(ContentField.COMMON, ContentNeed.LIBRARY.select(setOf(ContentField.COMMON)))
        assertEquals(null, ContentNeed.UTD.select(setOf(ContentField.COMMON)))
        assertEquals(null, ContentNeed.V2.select(setOf(ContentField.COMMON)))
    }

    @Test fun exact_utf8_store_payload_roundtrips_and_rejects_bad_framing() {
        val bytes = (" " + UUID.randomUUID() + " 雪 ").toByteArray()
        val fields = mapOf(ContentField.UTD to bytes)
        val payload = ContentPayload.encode(fields)
        assertTrue(ContentPayload.decode(payload)[ContentField.UTD]!!.contentEquals(bytes))
        for (bad in listOf(payload + 0, payload.copyOf(payload.size - 1), byteArrayOf(2, 1, 0, 1, 65, 1, 0, 1, 66))) {
            assertTrue(runCatching { ContentPayload.decode(bad) }.isFailure)
        }
        assertTrue(runCatching { ContentPayload.encode(mapOf(ContentField.UTD to ByteArray(4097))) }.isFailure)
        assertTrue(runCatching { ContentPayload.encode(mapOf(ContentField.UTD to byteArrayOf(-1))) }.isFailure)
    }

    @Test fun failing_or_malformed_encrypted_cells_never_become_a_blank_document() {
        val noKeys = object : ContentAccess {
            override fun <T> read(need: ContentNeed, operation: (ByteArray) -> T): T =
                throw ContentFailure(ContentCode.REQUIRED, need)
        }
        assertEquals("<p>plain</p>", UWorldCrypto.decryptLibraryDoc(7, "<p>plain</p>", noKeys))
        fun reason(block: () -> Unit) = (runCatching(block).exceptionOrNull() as? ContentFailure)?.code
        assertEquals(ContentCode.FORMAT, reason { UWorldCrypto.decryptHtml(7, "v2:@@", noKeys) })
        assertEquals(ContentCode.REQUIRED, reason {
            AmbossCrypto.decryptDoc(7, java.util.Base64.getEncoder().encodeToString(ByteArray(16)), noKeys)
        })
    }

    @Test fun independent_version_two_tag_identity_and_compression_are_checked() {
        val password = UUID.randomUUID().toString().toByteArray()
        val access = fixed(ContentNeed.V2, password)
        for (compress in listOf(false, true)) {
            val sample = "<p>sample paragraph</p>"
            val body = if (compress) gzip(sample.toByteArray()) else sample.toByteArray()
            val key = java.security.MessageDigest.getInstance("SHA-256").digest(password)
            val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, javax.crypto.spec.SecretKeySpec(key, "AES"))
            cipher.updateAAD("42|128".toByteArray())
            val framed = byteArrayOf(2, if (compress) 1 else 0) + cipher.iv + cipher.doFinal(body)
            fun cell() = "v2:" + java.util.Base64.getEncoder().encodeToString(framed)
            assertTrue(UWorldCrypto.decryptHtml(42, cell(), access) == sample)
            assertTrue(UWorldCrypto.decryptLibraryDoc(42, cell(), access) == sample)
            assertEquals(ContentCode.UNUSABLE, reason { UWorldCrypto.decryptHtml(43, cell(), access) })
            framed[framed.lastIndex] = (framed.last().toInt() xor 2).toByte()
            assertEquals(ContentCode.UNUSABLE, reason { UWorldCrypto.decryptHtml(42, cell(), access) })
            framed[0] = 3
            assertEquals(ContentCode.FORMAT, reason { UWorldCrypto.decryptHtml(42, cell(), access) })
        }
    }

    @Test fun independent_legacy_cells_require_their_own_family_and_complete_gzip() {
        val password = UUID.randomUUID().toString().toByteArray()
        val plain = "<p>sample paragraph</p>"
        val gz = gzip(plain.toByteArray())
        fun encrypted(data: ByteArray): String {
            val spec = javax.crypto.spec.PBEKeySpec(password.toString(Charsets.UTF_8).toCharArray(), "42      ".toByteArray(), 19, 128)
            val key = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded
            val cipher = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, javax.crypto.spec.SecretKeySpec(key, "AES"),
                javax.crypto.spec.IvParameterSpec(byteArrayOf(
        0x11, 0x73, 0x69, 0x66, 0x67, 0x68, 0x6f, 0x6b,
        0x6c, 0x7a, 0x78, 0x77, 0x76, 0x62, 0x6e, 0x6d
    )))
            return java.util.Base64.getEncoder().encodeToString(cipher.doFinal(data))
        }
        val cell = encrypted(gz)
        assertTrue(AmbossCrypto.decryptDoc(42, cell, fixed(ContentNeed.LIBRARY, password)) == plain)
        assertTrue(UWorldCrypto.decryptLibraryDoc(42, cell, fixed(ContentNeed.LIBRARY, password)) == plain)
        assertTrue(UWorldCrypto.decryptHtml(42, cell, fixed(ContentNeed.QBANK, password)) == plain)
        assertTrue(UtdCrypto.decryptText("42", cell, fixed(ContentNeed.UTD, password)) == plain)
        assertEquals(ContentCode.UNUSABLE, reason { UWorldCrypto.decryptHtml(42, cell, fixed(ContentNeed.QBANK, UUID.randomUUID().toString().toByteArray())) })
        gz[gz.lastIndex - 5] = (gz[gz.lastIndex - 5].toInt() xor 1).toByte()
        assertEquals(ContentCode.UNUSABLE, reason { AmbossCrypto.decryptDoc(42, encrypted(gz), fixed(ContentNeed.LIBRARY, password)) })
    }

    @Test fun plaintext_qbank_answer_falls_back_without_credentials() {
        assertEquals("Prostatic cancer", UWorldCrypto.decryptHtml(11, "Prostatic cancer", noCredentials()))
        assertEquals("Prostatic cancer", UWorldCrypto.decryptLibraryDoc(11, "Prostatic cancer", noCredentials()))
    }

    @Test fun plaintext_answer_escapes_markup_quotes_and_newlines() {
        assertEquals(
            "A &amp; B &lt;C&gt;<br>&quot;D&quot; &#39;E&#39;",
            UWorldCrypto.decryptHtml(11, "A & B <C>\n\"D\" 'E'", noCredentials()),
        )
    }

    @Test fun non_base64_garbage_falls_back_but_short_base64_without_block_alignment_does_too() {
        assertEquals("%%%% &amp; more", UWorldCrypto.decryptHtml(11, "%%%% & more", noCredentials()))
        assertEquals("ABCD", UWorldCrypto.decryptHtml(11, "ABCD", noCredentials()))
    }

    @Test fun plausible_legacy_ciphertext_still_requires_its_own_credentials() {
        val cell = java.util.Base64.getEncoder().encodeToString(ByteArray(16) { (it + 1).toByte() })

        assertEquals(ContentCode.REQUIRED, reason { UWorldCrypto.decryptHtml(11, cell, noCredentials()) })
    }

    @Test fun prose_that_would_be_block_aligned_base64_stays_text_without_credentials() {
        val prose = List(16) { "AAAA" }.joinToString(" ")

        assertEquals(prose, UWorldCrypto.decryptHtml(11, prose, noCredentials()))
        assertEquals(prose, UWorldCrypto.decryptLibraryDoc(11, prose, noCredentials()))
    }

    @Test fun plausible_legacy_ciphertext_with_a_key_never_returns_raw_base64() {
        val password = UUID.randomUUID().toString().toByteArray()
        val cell = java.util.Base64.getEncoder().encodeToString(ByteArray(16) { (it + 7).toByte() })

        assertEquals(ContentCode.UNUSABLE, reason { UWorldCrypto.decryptHtml(42, cell, fixed(ContentNeed.QBANK, password)) })
    }

    private fun reason(run: () -> Unit) = (runCatching(run).exceptionOrNull() as? ContentFailure)?.code
    private fun noCredentials() = object : ContentAccess {
        override fun <T> read(need: ContentNeed, operation: (ByteArray) -> T): T =
            throw ContentFailure(ContentCode.REQUIRED, need)
    }
    private fun fixed(expected: ContentNeed, password: ByteArray) = object : ContentAccess {
        override fun <T> read(need: ContentNeed, operation: (ByteArray) -> T): T {
            assertEquals(expected, need)
            return operation(password)
        }
    }
    private fun gzip(value: ByteArray): ByteArray = java.io.ByteArrayOutputStream().use { out ->
        java.util.zip.GZIPOutputStream(out).use { it.write(value) }
        out.toByteArray()
    }
}
