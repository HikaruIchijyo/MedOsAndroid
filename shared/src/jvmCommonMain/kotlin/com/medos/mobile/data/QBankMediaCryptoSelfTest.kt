package com.medos.mobile.data

import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Pure crypto checks for vendor media-E files. Synthetic bytes only — no device, no pack, no
 * decrypted question content. Every assertion is structural: magic, padding, fail-closed behaviour.
 */
object QBankMediaCryptoSelfTest {

    fun run(): String {
        var checks = 0
        fun expect(label: String, ok: Boolean, detail: String = "") {
            checks++
            check(ok) { "$label${if (detail.isEmpty()) "" else " — $detail"}" }
        }

        val jpeg = byteArrayOf(
            0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xe0.toByte(),
            0x00, 0x10,
            0x4a, 0x46, 0x49, 0x46, // JFIF
            0x00, 0x01,
        ) + ByteArray(37) { (it * 7).toByte() }

        val sealed = QBankCrypto.encryptMediaForTest(jpeg, "L10015.jpg")
            ?: error("media encryption returned null")
        expect("ciphertext is block-aligned", sealed.size % 16 == 0 && sealed.size > jpeg.size)
        val plain = QBankCrypto.decryptMedia(sealed, "L10015.jpg")
            ?: error("media decryption returned null")
        expect("jpeg magic round-trips",
            plain[0] == 0xff.toByte() && plain[1] == 0xd8.toByte() &&
                plain[2] == 0xff.toByte() && plain[3] == 0xe0.toByte())
        expect("JFIF marker survives", String(plain, 6, 4, Charsets.US_ASCII) == "JFIF")
        expect("PKCS7 padding stripped", plain.size == jpeg.size && plain.contentEquals(jpeg))

        val aligned = QBankCrypto.encryptMediaForTest(jpeg.copyOf(32), "L10015.jpg")
            ?: error("block-aligned encryption returned null")
        expect("full padding block stripped",
            QBankCrypto.decryptMedia(aligned, "L10015.jpg")?.size == 32)

        val png = byteArrayOf(
            0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a,
            0x00, 0x00, 0x00, 0x0d, 0x49, 0x48, 0x44, 0x52,
        ) + ByteArray(20) { it.toByte() }
        val pngSealed = QBankCrypto.encryptMediaForTest(png, "L10067.png")
            ?: error("png encryption returned null")
        expect("png magic round-trips", QBankCrypto.decryptMedia(pngSealed, "L10067.png")?.contentEquals(png) == true)

        val mp4 = byteArrayOf(
            0x00, 0x00, 0x00, 0x18, 0x66, 0x74, 0x79, 0x70, // ftyp
            0x6d, 0x70, 0x34, 0x32,
        ) + ByteArray(24) { it.toByte() }
        val mp4Sealed = QBankCrypto.encryptMediaForTest(mp4, "117936.mp4")
            ?: error("mp4 encryption returned null")
        expect("mp4 ftyp brand round-trips", QBankCrypto.decryptMedia(mp4Sealed, "117936.mp4")?.contentEquals(mp4) == true)

        val mp3Id3 = byteArrayOf(0x49, 0x44, 0x33, 0x04, 0x00, 0x00) + ByteArray(26) { it.toByte() }
        val mp3Id3Sealed = QBankCrypto.encryptMediaForTest(mp3Id3, "audio.mp3")
            ?: error("mp3 id3 encryption returned null")
        expect("mp3 id3 round-trips", QBankCrypto.decryptMedia(mp3Id3Sealed, "audio.mp3")?.contentEquals(mp3Id3) == true)

        val ogg = byteArrayOf(0x4f, 0x67, 0x67, 0x53, 0x00, 0x02) + ByteArray(26) { it.toByte() }
        val oggSealed = QBankCrypto.encryptMediaForTest(ogg, "audio.ogg")
            ?: error("ogg encryption returned null")
        expect("ogg round-trips", QBankCrypto.decryptMedia(oggSealed, "audio.ogg")?.contentEquals(ogg) == true)

        val webm = byteArrayOf(0x1a, 0x45, 0xdf.toByte(), 0xa3.toByte()) + ByteArray(28) { it.toByte() }
        val webmSealed = QBankCrypto.encryptMediaForTest(webm, "clip.webm")
            ?: error("webm encryption returned null")
        expect("webm ebml round-trips", QBankCrypto.decryptMedia(webmSealed, "clip.webm")?.contentEquals(webm) == true)

        expect("wrong filename fails closed", QBankCrypto.decryptMedia(sealed, "L10067.png") == null)
        val corrupt = sealed.copyOf().also { it[2] = (it[2].toInt() xor 0xff).toByte() }
        expect("corrupt ciphertext fails closed", QBankCrypto.decryptMedia(corrupt, "L10015.jpg") == null)
        expect("truncated ciphertext fails closed",
            QBankCrypto.decryptMedia(sealed.copyOf(sealed.size - 1), "L10015.jpg") == null)

        // A gzip member inside a valid image must stay byte-for-byte: no inflate on the media path.
        val gzJpeg = jpeg + byteArrayOf(0x1f.toByte(), 0x8b.toByte(), 0x08.toByte(), 0x00.toByte()) +
            ByteArray(32) { it.toByte() }
        val gzSealed = QBankCrypto.encryptMediaForTest(gzJpeg, "L10015.jpg")
            ?: error("gzip-payload encryption returned null")
        val gzPlain = QBankCrypto.decryptMedia(gzSealed, "L10015.jpg")
            ?: error("gzip-payload decryption returned null")
        expect("gzip bytes are not inflated",
            gzPlain.contentEquals(gzJpeg) && gzPlain[jpeg.size] == 0x1f.toByte())
        expect("oversized input rejected",
            QBankCrypto.decryptMedia(ByteArray(QBankCrypto.MAX_MEDIA_BYTES + 1), "L10015.jpg") == null)

        val gif = byteArrayOf(0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 0x01, 0x00) + ByteArray(24) { it.toByte() }
        val gifSealed = QBankCrypto.encryptMediaForTest(gif, "figure.gif")
            ?: error("gif encryption returned null")
        expect("gif magic round-trips", QBankCrypto.decryptMedia(gifSealed, "figure.gif")?.contentEquals(gif) == true)

        val svg = "  <?xml version=\"1.0\"?><svg xmlns=\"http://www.w3.org/2000/svg\"></svg>"
            .toByteArray(Charsets.UTF_8)
        val svgSealed = QBankCrypto.encryptMediaForTest(svg, "figure.svg")
            ?: error("svg encryption returned null")
        expect("leading-whitespace xml/svg round-trips",
            QBankCrypto.decryptMedia(svgSealed, "figure.svg")?.contentEquals(svg) == true)

        val zeroPrefixed = byteArrayOf(
            0x00, 0x00, 0x00, 0x18, 0x66, 0x74, 0x79, 0x70, // size + ftyp
            0x71, 0x74, 0x20, 0x00,
        ) + ByteArray(20) { it.toByte() }
        val zeroSealed = QBankCrypto.encryptMediaForTest(zeroPrefixed, "clip.mov")
            ?: error("zero-prefixed container encryption returned null")
        expect("zero-prefixed container round-trips",
            QBankCrypto.decryptMedia(zeroSealed, "clip.mov")?.contentEquals(zeroPrefixed) == true)

        // Short filenames are real in vendor media folders. Compare against an independently built
        // key: the reference pads the salt with spaces before PBKDF2.
        val shortName = "a.jpg"
        val shortSealed = QBankCrypto.encryptMediaForTest(jpeg, shortName)
            ?: error("short-name encryption returned null")
        expect("short filename round-trips",
            QBankCrypto.decryptMedia(shortSealed, shortName)?.contentEquals(jpeg) == true)
        val expectedShortKey = PBEKeySpec(
            "hs;d,hghdk[;ak".toCharArray(),
            shortName.padEnd(8, ' ').toByteArray(Charsets.UTF_8),
            19, 128,
        ).let { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(it).encoded }
        expect("short filename pads salt like the reference",
            QBankCrypto.mediaKeyForTest(shortName).contentEquals(expectedShortKey))

        return "qbank media crypto self-test OK · $checks checks"
    }
}
