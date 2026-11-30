package com.medos.mobile.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.GZIPInputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Decryption of the encrypted HTML cells in the question banks shipped by the vendor app.
 *
 * These keys are **not secrets**: they are public constants reverse-engineered from the
 * iMedicalDoctor APK by the upstream desktop app, and that app ships them in its own source.
 * They are kept in one small file so their provenance is clear. No archive/download key and
 * no patient data is involved — this only renders question text that is already on the device.
 *
 * Two schemes exist (confirmed against real UWorld, AMBOSS and NBME databases):
 *  - legacy: PBKDF2-HMAC-SHA1(password, qid padded to 8 bytes, 19, 16) + AES-128-CBC + gzip
 *  - v2: AES-256-GCM with a fixed device-independent key, AAD = "<qid>|128", optional gzip
 *
 * `medos-plain:` cells (our own generated banks) are passed through unchanged.
 */
object QBankCrypto {

    const val PLAIN_MARKER = "medos-plain:"
    const val UNDECRYPTABLE_MARKER = "medos-undecipherable:"

    private const val CONTENT_PASSWORD = "hs;d,hghdk[;ak"
    private const val V2_SECRET = "YHYZYNVLBEKPQCGDWFNPDAAIO"
    private const val V2_PREFIX = "v2:"
    private const val MAX_HTML_BYTES = 4 * 1024 * 1024

    /** Upper bound for a single media file we are willing to hold in memory/disk cache. */
    internal const val MAX_MEDIA_BYTES = 48 * 1024 * 1024
    private const val BASE64_CHARS =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/="

    private val PAYLOAD_IV = "1173696667686f6b6c7a787776626e6d"
        .chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private val V2_KEY: ByteArray by lazy {
        MessageDigest.getInstance("SHA-256").digest(V2_SECRET.toByteArray(Charsets.UTF_8))
    }

    enum class Scheme { Plain, Legacy, V2, Failed }

    data class Result(val text: String, val scheme: Scheme)

    /** Dispatch on the cell's own marker, exactly as the desktop reader does. */
    fun decrypt(qid: Int, raw: String?): Result {
        if (raw.isNullOrEmpty()) return Result("", Scheme.Plain)
        when {
            raw.startsWith(PLAIN_MARKER) -> return Result(raw.removePrefix(PLAIN_MARKER), Scheme.Plain)
            raw.startsWith(V2_PREFIX) -> return runCatching { decryptV2(qid, raw) }
                .getOrDefault(Result(UNDECRYPTABLE_MARKER, Scheme.Failed))
            else -> {
                // Our own generated/v2 vendor banks mark plain cells. Third-party qbanks imported
                // through compat (SampleVendor, and any vendor whose DB stores readable text)
                // ship the same plain cells with NO marker. Legacy AES fails on them, so fall back
                // to the literal cell — but only when it actually looks like readable text, so a
                // genuinely corrupt encrypted cell still reports the friendly undecipherable marker
                // instead of base64 junk.
                val decoded = runCatching { decryptLegacy(qid, raw) }.getOrNull()
                if (decoded != null && decoded.scheme != Scheme.Failed) return decoded
                return if (looksLikePlainText(raw)) Result(raw, Scheme.Plain)
                else Result(UNDECRYPTABLE_MARKER, Scheme.Failed)
            }
        }
    }

    /**
     * Cheap, conservative test: base64 ciphertext can only contain [A-Za-z0-9+/=] and its length is
     * a multiple of four. Anything else (word spaces, HTML, sentence punctuation) is plain text that
     * no AES cell could ever be. A short all-letter token with no base64 padding is a word answer.
     */
    private fun looksLikePlainText(raw: String): Boolean {
        val s = raw.trim()
        if (s.any { it !in BASE64_CHARS }) return true
        if (s.length % 4 != 0) return true
        if (s.length < 16 && s.none { it == '+' || it == '/' || it == '=' } && s.any { it.isLowerCase() }) return true
        return false
    }

    private fun decryptV2(qid: Int, payload: String): Result {
        val blob = Base64.getDecoder().decode(payload.removePrefix(V2_PREFIX).trim())
        require(blob.size >= 31 && blob[0] == 2.toByte()) { "not a v2 blob" }
        val flags = blob[1].toInt() and 0xff
        val nonce = blob.copyOfRange(2, 14)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(V2_KEY, "AES"),
            GCMParameterSpec(128, nonce),
        )
        cipher.updateAAD("$qid|128".toByteArray(Charsets.UTF_8))
        var bytes = cipher.doFinal(blob, 14, blob.size - 14)
        if (flags and 1 != 0) bytes = gunzip(bytes) ?: return Result(UNDECRYPTABLE_MARKER, Scheme.Failed)
        return Result(String(bytes, Charsets.UTF_8), Scheme.V2)
    }

    private fun decryptLegacy(qid: Int, payload: String): Result {
        val salt = qid.toString().padEnd(8, ' ').toByteArray(Charsets.UTF_8)
        val spec = PBEKeySpec(CONTENT_PASSWORD.toCharArray(), salt, 19, 128)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(PAYLOAD_IV))
        var bytes = cipher.doFinal(Base64.getDecoder().decode(payload.trim()))
        bytes = stripPkcs7(bytes)
        val inflated = gunzip(bytes)
        if (inflated != null) bytes = inflated
        return Result(String(bytes, Charsets.UTF_8), Scheme.Legacy)
    }

    /** PKCS7 is present on most rows but not all; the desktop reader tolerates both. */
    private fun stripPkcs7(bytes: ByteArray): ByteArray {
        if (bytes.isEmpty()) return bytes
        val pad = bytes[bytes.size - 1].toInt() and 0xff
        if (pad in 1..16 && pad <= bytes.size) {
            var valid = true
            for (i in bytes.size - pad until bytes.size) {
                if (bytes[i].toInt() and 0xff != pad) { valid = false; break }
            }
            if (valid) return bytes.copyOf(bytes.size - pad)
        }
        return bytes
    }

    // ─── media-E files ──────────────────────────────────────────────────────────────────────────

    /**
     * Decrypt one vendor media file (image, audio or video) in place. Same public content password
     * and fixed IV as the HTML cells, but the salt is the file's own name — no gzip, ever. CBC has
     * no MAC, so a wrong key or a flipped block yields noise; the device-verified magics make that
     * fail closed.
     */
    internal fun decryptMedia(bytes: ByteArray, fileName: String): ByteArray? {
        if (bytes.isEmpty() || bytes.size > MAX_MEDIA_BYTES) return null
        if (fileName.isBlank()) return null
        return try {
            val key = mediaKey(fileName)
            val cipher = Cipher.getInstance("AES/CBC/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(PAYLOAD_IV))
            val plain = stripPkcs7(cipher.doFinal(bytes))
            if (plain.isEmpty() || !looksLikeMedia(plain)) null else plain
        } catch (e: Exception) {
            null
        }
    }

    /** Encryption counterpart used only by the self-test; never called on vendor files. */
    internal fun encryptMediaForTest(plain: ByteArray, fileName: String): ByteArray? {
        if (plain.isEmpty() || plain.size > MAX_MEDIA_BYTES - 16) return null
        if (fileName.isBlank()) return null
        return try {
            val pad = 16 - (plain.size % 16)
            val padded = plain + ByteArray(pad) { pad.toByte() }
            val cipher = Cipher.getInstance("AES/CBC/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(mediaKey(fileName), "AES"), IvParameterSpec(PAYLOAD_IV))
            cipher.doFinal(padded)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Salt is the on-disk file name, padded with spaces to eight characters — the same derivation
     * as the reference reader. Vendor libraries include short names, so an unpadded salt would
     * derive a different key and fail the post-decrypt guard.
     */
    private fun mediaKey(fileName: String): ByteArray {
        val salt = fileName.padEnd(8, ' ')
        return PBEKeySpec(CONTENT_PASSWORD.toCharArray(), salt.toByteArray(Charsets.UTF_8), 19, 128)
            .let { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(it).encoded }
    }

    /** Exposes the derivation for the self-test only, so it can be compared with an explicit key. */
    internal fun mediaKeyForTest(fileName: String): ByteArray = mediaKey(fileName)

    /**
     * Magics confirmed on-device: JPEG, PNG, GIF, SVG/XML text, ISO-BMFF (mp4/m4a/mov), plus common
     * audio/video containers. CBC has no MAC, so this is the fail-closed guard against garbage
     * plaintext. Leading whitespace is ignored for the text formats; no other transformation is
     * applied to the decrypted bytes.
     */
    internal fun looksLikeMedia(bytes: ByteArray): Boolean {
        var start = 0
        while (start < bytes.size && bytes[start].toInt() and 0xff <= 0x20) start++
        if (start < bytes.size) {
            val text = String(bytes, start, minOf(5, bytes.size - start), Charsets.US_ASCII)
            if (text.startsWith("<svg", ignoreCase = true) || text.startsWith("<?xml")) return true
        }
        if (bytes.size >= 4) {
            val b0 = bytes[0].toInt() and 0xff
            val b1 = bytes[1].toInt() and 0xff
            val b2 = bytes[2].toInt() and 0xff
            val b3 = bytes[3].toInt() and 0xff
            if (b0 == 0xff && b1 == 0xd8 && b2 == 0xff) return true // JPEG
            if (b0 == 0x89 && b1 == 0x50 && b2 == 0x4e && b3 == 0x47) return true // PNG
            if (b0 == 0x47 && b1 == 0x49 && b2 == 0x46 && b3 == 0x38) return true // GIF87a/GIF89a
            if (b0 == 0x49 && b1 == 0x44 && b2 == 0x33) return true // ID3 (mp3)
            if (b0 == 0x4f && b1 == 0x67 && b2 == 0x67 && b3 == 0x53) return true // OggS
            if (b0 == 0x1a && b1 == 0x45 && b2 == 0xdf && b3 == 0xa3) return true // EBML/webm/mkv
            if (b0 == 0x52 && b1 == 0x49 && b2 == 0x46 && b3 == 0x46) return true // RIFF (wav/webp/avi)
            if (b0 == 0x00 && b1 == 0x00 && b2 == 0x00) return true // ISO-BMFF/QuickTime size prefix
            if (b0 == 0xff && (b1 == 0xfb || b1 == 0xf3 || b1 == 0xf2 || b1 == 0xfa || b1 == 0xe3)) return true // MP3 sync
        }
        if (bytes.size >= 8) {
            val brand = String(bytes, 4, 4, Charsets.US_ASCII)
            if (brand == "ftyp") return true // mp4/m4a/mov
        }
        return false
    }

    /** Bounded inflate: a corrupt or hostile cell must not be able to exhaust device memory. */
    private fun gunzip(bytes: ByteArray): ByteArray? {
        if (bytes.size < 2 || bytes[0] != 0x1f.toByte() || bytes[1] != 0x8b.toByte()) return null
        return try {
            GZIPInputStream(ByteArrayInputStream(bytes)).use { gz ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                var total = 0
                while (true) {
                    val n = gz.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_HTML_BYTES) return null
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        } catch (e: Exception) {
            null
        }
    }
}
