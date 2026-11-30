package com.example.myapplication.crypto

import java.nio.ByteBuffer
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

object AmbossCrypto {
    private val IV_BYTES = byteArrayOf(
        0x11, 0x73, 0x69, 0x66, 0x67, 0x68, 0x6f, 0x6b,
        0x6c, 0x7a, 0x78, 0x77, 0x76, 0x62, 0x6e, 0x6d
    )

    fun decryptDoc(docId: Int, payloadB64: String, access: ContentAccess): String =
        readText(docId.toString(), payloadB64, ContentNeed.LIBRARY, access)

    internal fun readText(id: String, encoded: String, need: ContentNeed, access: ContentAccess): String = ContentBytes.bounded {
        if (encoded.isBlank()) throw ContentFailure(ContentCode.ABSENT)
        val bytes = ContentBytes.ciphertext(encoded)
        readCbc(id, bytes, need, access) { clear ->
            val body = ContentBytes.inflate(clear, legacyPadding = true)
            try { ContentBytes.text(body) } finally { body.fill(0) }
        }
    }

    internal fun <T> readCbc(id: String, bytes: ByteArray, need: ContentNeed, access: ContentAccess, consume: (ByteArray) -> T): T {
        if (bytes.isEmpty() || bytes.size > ContentBytes.MAX || bytes.size % 16 != 0) throw ContentFailure(ContentCode.FORMAT)
        return access.read(need) { password ->
            ContentBytes.checked(ContentCode.UNUSABLE, need) {
                val decoded = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(password))
                val chars = CharArray(decoded.remaining()).also { decoded.get(it) }
                if (decoded.hasArray()) decoded.array().fill('\u0000')
                val spec = try {
                    PBEKeySpec(chars, id.padEnd(8).toByteArray(Charsets.UTF_8), 19, 128)
                } finally { chars.fill('\u0000') }
                val key = try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded }
                    finally { spec.clearPassword() }
                val clear = try {
                    Cipher.getInstance("AES/CBC/NoPadding").run {
                        init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(IV_BYTES))
                        doFinal(bytes)
                    }
                } finally { key.fill(0) }
                try { consume(clear) } finally { clear.fill(0) }
            }
        }
    }
}
