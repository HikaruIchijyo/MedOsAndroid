package com.example.myapplication.crypto

import com.example.myapplication.data.QbankMediaAssetCache
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object UWorldCrypto {
    fun decryptHtml(qid: Int, payload: String?, access: ContentAccess): String =
        document(qid, payload, ContentNeed.QBANK, access)

    fun decryptLibraryDoc(docId: Int, payload: String?, access: ContentAccess): String =
        document(docId, payload, ContentNeed.LIBRARY, access)

    private fun document(id: Int, payload: String?, need: ContentNeed, access: ContentAccess): String {
        val value = payload?.trim().orEmpty()
        if (value.isEmpty()) throw ContentFailure(ContentCode.ABSENT)
        if (value.startsWith("<")) return value
        if (!value.startsWith("v2:")) return readLegacyOrPlainText(id, value, need, access)
        return ContentBytes.bounded { readV2(id, value, access) }
    }

    /**
     * Cells that are neither HTML nor `v2:` are either the legacy encrypted format or plaintext
     * written by a pack. Prose is decided before the credential prompt, so a plaintext pack stays
     * readable without a content password; everything that could be ciphertext keeps its own
     * REQUIRED/UNUSABLE/FORMAT errors.
     */
    private fun readLegacyOrPlainText(id: Int, value: String, need: ContentNeed, access: ContentAccess): String {
        if (!couldBeLegacyCiphertext(value)) return escapePlainText(value)
        return try {
            AmbossCrypto.readText(id.toString(), value, need, access)
        } catch (failure: ContentFailure) {
            if (failure.code == ContentCode.FORMAT) escapePlainText(value) else throw failure
        }
    }

    /**
     * Legacy ciphertext is one unbroken base64 run whose bytes fill whole AES blocks. A space or
     * tab is a word break in prose and never appears in base64, so any whitespace inside the value
     * (other than `\r`/`\n` line wrapping) proves it is text.
     */
    internal fun couldBeLegacyCiphertext(value: String): Boolean {
        if (value.any { it == ' ' || it == '\t' }) return false
        val compact = value.filterNot { it in "\r\n" }
        if (compact.isEmpty() || compact.length % 4 != 0) return false
        if (!compact.all { it.isLetterOrDigit() || it == '+' || it == '/' || it == '=' }) return false
        val decodedSize = try {
            java.util.Base64.getDecoder().decode(compact).size
        } catch (_: IllegalArgumentException) {
            return false
        }
        return decodedSize > 0 && decodedSize % 16 == 0
    }

    private fun escapePlainText(value: String): String = buildString(value.length + 16) {
        value.forEach { ch ->
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                '\n' -> append("<br>")
                '\r' -> Unit
                else -> append(ch)
            }
        }
    }

    private fun readV2(id: Int, value: String, access: ContentAccess): String {
        val bytes = ContentBytes.ciphertext(value.substring(3))
        if (bytes.size < 31 || bytes[0].toInt() != 2 || bytes[1].toInt() !in 0..1) throw ContentFailure(ContentCode.FORMAT)
        return access.read(ContentNeed.V2) { password ->
            val clear = ContentBytes.checked(ContentCode.UNUSABLE, ContentNeed.V2) {
                val key = MessageDigest.getInstance("SHA-256").digest(password)
                try {
                    Cipher.getInstance("AES/GCM/NoPadding").run {
                        init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, bytes, 2, 12))
                        updateAAD("$id|128".toByteArray(Charsets.UTF_8))
                        doFinal(bytes, 14, bytes.size - 14)
                    }
                } finally { key.fill(0) }
            }
            try {
                ContentBytes.checked(ContentCode.FORMAT, ContentNeed.V2) {
                    if (bytes[1].toInt() == 0) ContentBytes.text(clear) else {
                        val body = ContentBytes.inflate(clear)
                        try { ContentBytes.text(body) } finally { body.fill(0) }
                    }
                }
            } finally { clear.fill(0) }
        }
    }

    fun decryptMedia(fileName: String, data: ByteArray, access: ContentAccess): ByteArray {
        if (QbankMediaAssetCache.recognizedHeader(fileName.substringAfterLast('.'), data)) return data
        return ContentBytes.bounded { AmbossCrypto.readCbc(fileName, data, ContentNeed.QBANK, access) { clear ->
            require(QbankMediaAssetCache.recognizedHeader(fileName.substringAfterLast('.'), clear))
            val pad = clear.last().toInt() and 255
            val valid = pad in 1..16 && (clear.size-pad until clear.size).all { clear[it].toInt() == pad }
            clear.copyOf(if (valid) clear.size - pad else clear.size)
        } }
    }
}
