package com.medos.mobile.data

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

        return "qbank media crypto self-test OK · $checks checks"
    }
}
