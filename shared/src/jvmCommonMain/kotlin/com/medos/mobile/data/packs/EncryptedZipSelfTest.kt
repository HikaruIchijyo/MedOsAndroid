package com.medos.mobile.data.packs

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.Deflater
import kotlin.io.path.createTempDirectory

/**
 * Runnable check of the encrypted-archive import path (`--encrypted-zip-selftest` on desktop).
 *
 * It writes a small ZipCrypto archive with a throwaway test password, reads it back through
 * [ZipCrypto], checks that a wrong password is rejected, then imports an encrypted zip containing a
 * real SQLite database through [DeviceConverter]. No app data or real archive keys are involved.
 */
object EncryptedZipSelfTest {

    private class Fixture(val name: String, val bytes: ByteArray, val method: Int) {
        constructor(name: String, text: String, method: Int) : this(name, text.toByteArray(Charsets.UTF_8), method)
    }

    private val crcTable = IntArray(256) { i ->
        var c = i
        repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 }
        c
    }

    private fun crc(state: Int, byte: Int) = crcTable[(state xor byte) and 0xff] xor (state ushr 8)

    /** Encrypt one entry with the same key schedule ZipCrypto uses to decrypt it. */
    private fun encrypt(plain: ByteArray, crc32: Long, keys: ZipCrypto.Keys): ByteArray {
        var k0 = keys.k0
        var k1 = keys.k1
        var k2 = keys.k2
        val out = ByteArray(12 + plain.size)
        val bytes = ByteArray(plain.size + 12) { i ->
            when {
                i < 11 -> 0.toByte()
                i == 11 -> ((crc32 ushr 24) and 0xff).toInt().toByte()
                else -> plain[i - 12]
            }
        }
        for (i in bytes.indices) {
            val t = (k2 or 2) and 0xffff
            val plainByte = bytes[i].toInt() and 0xff
            out[i] = (plainByte xor (((t * (t xor 1)) ushr 8) and 0xff)).toByte()
            k0 = crc(k0, plainByte)
            k1 = (k1 + (k0 and 0xff)) * 134775813 + 1
            k2 = crc(k2, k1 ushr 24)
        }
        return out
    }

    private fun deflate(data: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        deflater.setInput(data)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            if (n > 0) out.write(buf, 0, n)
        }
        deflater.end()
        return out.toByteArray()
    }

    private fun u16(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xff); out.write((v ushr 8) and 0xff)
    }

    private fun u32(out: ByteArrayOutputStream, v: Long) {
        repeat(4) { out.write(((v ushr (8 * it)) and 0xff).toInt()) }
    }

    /** A conventional (non-ZIP64) encrypted zip: local headers, payloads, central directory, EOCD. */
    private fun writeZip(file: File, password: String, fixtures: List<Fixture>) {
        val keys = ZipCrypto.fromPassword(password)
        val out = ByteArrayOutputStream()
        val offsets = ArrayList<Long>()
        val sizes = ArrayList<Long>()
        fixtures.forEach { f ->
            offsets += out.size().toLong()
            val plain = f.bytes
            val payload = if (f.method == 8) deflate(plain) else plain
            val crc32 = CRC32().apply { update(plain) }.value
            val encrypted = encrypt(payload, crc32, keys)
            sizes += encrypted.size.toLong()
            u32(out, 0x04034b50); u16(out, 20); u16(out, 1); u16(out, f.method)
            u16(out, 0); u16(out, 0); u32(out, crc32)
            u32(out, encrypted.size.toLong()); u32(out, plain.size.toLong())
            u16(out, f.name.toByteArray(Charsets.UTF_8).size); u16(out, 0)
            out.write(f.name.toByteArray(Charsets.UTF_8)); out.write(encrypted)
        }
        val cdStart = out.size().toLong()
        fixtures.forEachIndexed { i, f ->
            val plain = f.bytes
            val crc32 = CRC32().apply { update(plain) }.value
            u32(out, 0x02014b50); u16(out, 20); u16(out, 20); u16(out, 1)
            u16(out, f.method); u16(out, 0); u16(out, 0); u32(out, crc32)
            u32(out, sizes[i]); u32(out, plain.size.toLong())
            u16(out, f.name.toByteArray(Charsets.UTF_8).size)
            u16(out, 0); u16(out, 0); u16(out, 0); u16(out, 0)
            u32(out, 0); u32(out, offsets[i])
            out.write(f.name.toByteArray(Charsets.UTF_8))
        }
        val cdSize = out.size().toLong() - cdStart
        u32(out, 0x06054b50); u16(out, 0); u16(out, 0)
        u16(out, fixtures.size); u16(out, fixtures.size)
        u32(out, cdSize); u32(out, cdStart); u16(out, 0)
        file.writeBytes(out.toByteArray())
    }

    fun run(): String {
        val scratch = kotlin.io.path.createTempDirectory("medos-encrypted-selftest").toFile()
        try {
            val password = "test-password-not-a-secret"
            val fixtures = listOf(
                Fixture("stored.txt", "a stored line", 0),
                Fixture("deflated.txt", "a deflated line\n".repeat(200), 8),
            )
            val zip = File(scratch, "encrypted.zip")
            writeZip(zip, password, fixtures)
            val keys = ZipCrypto.fromPassword(password)

            check(ZipCrypto.hasEncryptedEntry(zip.path)) { "encryption flag not detected" }
            val entries = ZipCrypto.entries(zip.path) { true }
            check(entries.size == fixtures.size) { "expected ${fixtures.size} entries, got ${entries.size}" }
            entries.forEach { e ->
                val expected = fixtures.first { it.name == e.name }.bytes
                val actual = ZipCrypto.open(zip.path, e, keys).use { it.readBytes() }
                check(actual.contentEquals(expected)) { "${e.name} decrypted incorrectly" }
            }
            val wrong = runCatching {
                ZipCrypto.open(zip.path, entries.first(), ZipCrypto.fromPassword("wrong")).use { it.readBytes() }
            }
            check(wrong.exceptionOrNull() is BadArchiveSecret) { "wrong password was not rejected" }

            // The three-key form used by tools/zipdec must parse to the same state.
            val hex = "%08x %08x %08x".format(keys.k0, keys.k1, keys.k2)
            check(ZipCrypto.parseSecret(hex) == keys) { "three-key form did not round-trip" }
            check(ZipCrypto.parseSecret(password) == keys) { "password form did not round-trip" }

            // A >2GB entry cannot be narrowed to a negative Int before the arraycopy clamp.
            check(ZipCrypto.clampedReadLength(Int.MAX_VALUE.toLong() + 1) == Int.MAX_VALUE) {
                "read clamp above Int.MAX_VALUE"
            }
            check(ZipCrypto.clampedReadLength(2L * Int.MAX_VALUE) == Int.MAX_VALUE) {
                "read clamp at 2x Int.MAX_VALUE"
            }
            check(ZipCrypto.clampedReadLength(4096) == 4096) { "read clamp changed a small length" }

            // End to end: an encrypted zip with one database imports into a verified pack.
            val db = File(scratch, "Reference.db")
            BundledSQLiteDriver().open(db.absolutePath).use { conn ->
                conn.prepare("CREATE TABLE notes(id INTEGER PRIMARY KEY, body TEXT)").use { it.step() }
                conn.prepare("INSERT INTO notes(body) VALUES('decrypted')").use { it.step() }
            }
            val dataZip = File(scratch, "pc-data.zip")
            writeZip(dataZip, password, listOf(Fixture("data/Reference.db", db.readBytes(), 8)))
            val packs = File(scratch, "packs")
            val outcome = DeviceConverter(JvmPackStore(packs.absolutePath)).convert(
                dataZip.absolutePath, { }, { false }, secret = password,
            )
            check(outcome.ok) { "encrypted raw-zip import failed: ${outcome.message}" }
            // "Reference.db" is classified into Library & Indexes by whole-folder grouping.
            val installed = JvmPackStore(packs.absolutePath).find(ModuleFamily.LIBRARY.id) ?: error("pack not installed")
            check(installed.manifest.entries.size == 1) { "unexpected manifest: ${installed.manifest.entries}" }
            check(installed.manifest.entries.single().path == "data/Reference.db") { "wrong file in manifest" }

            val noSecret = DeviceConverter(JvmPackStore(File(scratch, "other-packs").absolutePath)).convert(
                dataZip.absolutePath, { }, { false },
            )
            check(!noSecret.ok) { "encrypted zip imported without a password" }

            return "OK · encrypted zip self-test: stored + deflate, wrong password, key forms, read clamp, DB import"
        } finally {
            scratch.deleteRecursively()
        }
    }
}
