package com.medos.mobile.data.packs

import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/** The secret could not open an encrypted entry. Never carries the secret itself in its message. */
class BadArchiveSecret : IOException("The password or archive keys did not unlock this archive")

/**
 * Traditional PKZIP (ZipCrypto) decryption for a raw PC-data archive.
 *
 * The build machine's `tools/prepare_packs.py` holds the recovered internal keys of the universal
 * archive, while an ordinary encrypted zip is opened with a password. Both end in the same three
 * 32-bit keys, so the app accepts either form and never has to ship a secret:
 *
 *   - a password string, from which the standard ZipCrypto key schedule derives the keys;
 *   - the three internal keys as eight-hex-digit words (`k0 k1 k2`), for the universal archive.
 *
 * Only the central directory is read up front; each database is decrypted and inflated as a stream
 * while it is converted, so a 40 GB archive never has to be unpacked or copied in full.
 */
object ZipCrypto {

    /** The three 32-bit ZipCrypto keys, in the order used by `tools/zipdec/ZipDec.java`. */
    data class Keys(val k0: Int, val k1: Int, val k2: Int)

    /** One central-directory record. Sizes include the 12-byte encryption header, as PKZIP defines. */
    data class Entry(
        val name: String,
        val method: Int,
        val flags: Int,
        val crc: Long,
        val compressedSize: Long,
        val uncompressedSize: Long,
        val localOffset: Long,
        val dosTime: Int,
    )

    private val CRC = IntArray(256) { i ->
        var c = i
        repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 }
        c
    }

    private fun crc(state: Int, byte: Int): Int = CRC[(state xor byte) and 0xff] xor (state ushr 8)

    /** Derive the keys from a user's password, exactly as PKZIP's key schedule does. */
    fun fromPassword(password: String): Keys {
        var k0 = 0x12345678
        var k1 = 0x23456789
        var k2 = 0x34567890
        for (byte in password.toByteArray(Charsets.UTF_8)) {
            k0 = crc(k0, byte.toInt() and 0xff)
            k1 = (k1 + (k0 and 0xff)) * 134775813 + 1
            k2 = crc(k2, k1 ushr 24)
        }
        return Keys(k0, k1, k2)
    }

    /**
     * Three hex words are the universal archive's internal keys; anything else is a password.
     * The input is consumed in memory only — no caller logs or stores it.
     */
    fun parseSecret(secret: String): Keys {
        val text = secret.trim()
        require(text.isNotEmpty()) { "Enter the archive password or its three keys" }
        val hex = Regex("[0-9a-fA-F]{8}")
        val parts = text.split(Regex("[\\s,]+"))
            .filter { it.isNotEmpty() }
            .map { it.removePrefix("0x").removePrefix("0X") }
        if (parts.size == 3 && parts.all(hex::matches)) {
            return Keys(parts[0].toLong(16).toInt(), parts[1].toLong(16).toInt(), parts[2].toLong(16).toInt())
        }
        return fromPassword(text)
    }

    /** True when any entry is encrypted. Reads only the central directory, not the 40 GB payload. */
    fun hasEncryptedEntry(path: String): Boolean =
        directory(path, { it.flags and 1 != 0 }, stopOnFirst = true).isNotEmpty()

    /** The entries whose names [accept], read from the central directory without touching payloads. */
    fun entries(path: String, accept: (String) -> Boolean): List<Entry> =
        directory(path, { accept(it.name) })

    /**
     * One open file handle for a whole import. The central directory is read once up front; a
     * session then seeks that single handle to each local header. Opening a fresh file for every
     * media entry costs tens of thousands of syscalls on a 20 GB archive, which is why the old
     * importer spent minutes before writing a single useful byte.
     */
    class Session(path: String) : java.io.Closeable {
        private val raf = RandomAccessFile(path, "r")

        /** A decrypted, inflated, CRC-checked stream for one entry. Closing it keeps the session open. */
        fun open(entry: Entry, keys: Keys): InputStream {
            raf.seek(entry.localOffset)
            val head = ByteArray(30)
            raf.readFully(head)
            if (u32(head, 0) != 0x04034b50L) throw IOException("Bad local header in ${entry.name}")
            val dataStart = entry.localOffset + 30 + u16(head, 26) + u16(head, 28)
            val raw = BoundedFileInput(raf, dataStart, entry.compressedSize, closeRaf = false)
            val input = if (entry.flags and 1 != 0) {
                DecryptingInput(raw, keys).also { it.checkHeader(entry.crc, entry.flags, entry.dosTime) }
            } else raw
            return when (entry.method) {
                0 -> StoredCheckedInput(input, entry.uncompressedSize, entry.crc)
                8 -> InflatingCheckedInput(input, entry.crc)
                else -> throw IOException("Unsupported compression method ${entry.method} in ${entry.name}")
            }
        }

        override fun close() {
            raf.close()
        }
    }

    /** Open one entry as a decrypted, inflated, CRC-checked stream. The caller must close it. */
    fun open(path: String, entry: Entry, keys: Keys): InputStream {
        val raf = RandomAccessFile(path, "r")
        return try {
            raf.seek(entry.localOffset)
            val head = ByteArray(30)
            raf.readFully(head)
            if (u32(head, 0) != 0x04034b50L) throw IOException("Bad local header in $path")
            val dataStart = entry.localOffset + 30 + u16(head, 26) + u16(head, 28)
            val raw = BoundedFileInput(raf, dataStart, entry.compressedSize)
            val input = if (entry.flags and 1 != 0) {
                DecryptingInput(raw, keys).also { it.checkHeader(entry.crc, entry.flags, entry.dosTime) }
            } else raw
            when (entry.method) {
                0 -> StoredCheckedInput(input, entry.uncompressedSize, entry.crc)
                8 -> InflatingCheckedInput(input, entry.crc)
                else -> throw IOException("Unsupported compression method ${entry.method} in ${entry.name}")
            }
        } catch (t: Throwable) {
            runCatching { raf.close() }
            throw t
        }
    }

    // ───────────── central directory (classic and ZIP64) ─────────────

    private fun directory(path: String, keep: (Entry) -> Boolean, stopOnFirst: Boolean = false): List<Entry> {
        RandomAccessFile(path, "r").use { raf ->
            val (count, cdOffset) = locateDirectory(raf)
            raf.seek(cdOffset)
            val head = ByteArray(46)
            val out = ArrayList<Entry>()
            repeat(count) { _ ->
                raf.readFully(head)
                if (u32(head, 0) != 0x02014b50L) throw IOException("Bad central directory in $path")
                val flags = u16(head, 8)
                val method = u16(head, 10)
                val time = u16(head, 12)
                var crc = u32(head, 16)
                var compressed = u32(head, 20)
                var uncompressed = u32(head, 24)
                val nameLen = u16(head, 28)
                val extraLen = u16(head, 30)
                val commentLen = u16(head, 32)
                var local = u32(head, 42)
                val name = ByteArray(nameLen).also { raf.readFully(it) }
                val extra = ByteArray(extraLen).also { raf.readFully(it) }
                raf.seek(raf.filePointer + commentLen)

                if (compressed == 0xffffffffL || uncompressed == 0xffffffffL || local == 0xffffffffL) {
                    val wide = zip64Sizes(extra, compressed, uncompressed, local)
                    compressed = wide[0]
                    uncompressed = wide[1]
                    local = wide[2]
                }
                val entry = Entry(
                    name.toString(Charsets.UTF_8), method, flags, crc,
                    compressed, uncompressed, local, time,
                )
                if (keep(entry)) {
                    out += entry
                    if (stopOnFirst) return out
                }
            }
            return out
        }
    }

    /** Returns (entry count, central-directory offset), following the ZIP64 locator when present. */
    private fun locateDirectory(raf: RandomAccessFile): Pair<Int, Long> {
        val length = raf.length()
        if (length < 22) throw IOException("Not a zip archive (too small)")
        val search = minOf(length, 65_557L + 20)
        raf.seek(length - search)
        val tail = ByteArray(search.toInt()).also(raf::readFully)

        var i = tail.size - 22
        while (i >= 0 && u32(tail, i) != 0x06054b50L) i--
        if (i < 0) throw IOException("Not a zip archive (no end-of-directory record)")

        var count = u16(tail, i + 10)
        var cdSize = u32(tail, i + 12)
        var cdOffset = u32(tail, i + 16)
        val locator = i - 20
        if (count == 0xffff || cdSize == 0xffffffffL || cdOffset == 0xffffffffL) {
            if (locator < 0 || u32(tail, locator) != 0x07064b50L) {
                throw IOException("ZIP64 archive without a locator")
            }
            raf.seek(u64(tail, locator + 8))
            val z64 = ByteArray(56).also(raf::readFully)
            if (u32(z64, 0) != 0x06064b50L) throw IOException("Bad ZIP64 end-of-directory record")
            count = u64(z64, 32).toInt()
            cdSize = u64(z64, 40)
            cdOffset = u64(z64, 48)
        }
        if (cdOffset < 0 || cdOffset >= length) throw IOException("Bad central-directory offset")
        return count to cdOffset
    }

    /** ZIP64 extra field 0x0001 holds only the values that overflowed, in a fixed order. */
    private fun zip64Sizes(extra: ByteArray, compressed: Long, uncompressed: Long, local: Long): LongArray {
        var cs = compressed
        var us = uncompressed
        var off = local
        var p = 0
        while (p + 4 <= extra.size) {
            val id = u16(extra, p)
            val size = u16(extra, p + 2)
            p += 4
            if (id == 1) {
                var q = p
                if (us == 0xffffffffL && q + 8 <= p + size) { us = u64(extra, q); q += 8 }
                if (cs == 0xffffffffL && q + 8 <= p + size) { cs = u64(extra, q); q += 8 }
                if (off == 0xffffffffL && q + 8 <= p + size) off = u64(extra, q)
                break
            }
            p += size
        }
        return longArrayOf(cs, us, off)
    }

    private fun u16(b: ByteArray, o: Int) = (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8)
    private fun u32(b: ByteArray, o: Int) =
        (u16(b, o).toLong()) or (u16(b, o + 2).toLong() shl 16)
    private fun u64(b: ByteArray, o: Int) = u32(b, o) or (u32(b, o + 4) shl 32)

    // ───────────── entry streams ─────────────

    /** Clamp a remaining byte count before narrowing it to an `arraycopy` length. */
    internal fun clampedReadLength(left: Long): Int = minOf(left, Int.MAX_VALUE.toLong()).toInt()

    /** Exactly [length] bytes starting at [start], with buffered reads and one open file handle. */
    private class BoundedFileInput(
        private val raf: RandomAccessFile, start: Long, private var left: Long,
        private val closeRaf: Boolean = true,
    ) : InputStream() {
        private var pos = start
        private val buffer = ByteArray(32 * 1024)
        private var bp = 0
        private var bl = 0

        private fun fill(): Boolean {
            if (left <= 0) return false
            raf.seek(pos)
            bl = raf.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
            if (bl <= 0) return false
            pos += bl
            bp = 0
            return true
        }

        override fun read(): Int {
            if (bp >= bl && !fill()) return -1
            left--
            return buffer[bp++].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (bp >= bl && !fill()) return -1
            val n = minOf(len, bl - bp, clampedReadLength(left))
            System.arraycopy(buffer, bp, b, off, n)
            bp += n
            left -= n
            return n
        }

        override fun close() {
            if (closeRaf) raf.close()
        }
    }

    /** Decrypts bytes in place as they are read; the same key state spans the header and payload. */
    private class DecryptingInput(private val source: InputStream, keys: Keys) : InputStream() {
        private var k0 = keys.k0
        private var k1 = keys.k1
        private var k2 = keys.k2

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = source.read(b, off, len)
            if (n <= 0) return n
            for (i in off until off + n) {
                val t = (k2 or 2) and 0xffff
                val plain = (b[i].toInt() xor (((t * (t xor 1)) ushr 8) and 0xff)) and 0xff
                k0 = CRC[(k0 xor plain) and 0xff] xor (k0 ushr 8)
                k1 = (k1 + (k0 and 0xff)) * 134775813 + 1
                k2 = CRC[(k2 xor (k1 ushr 24)) and 0xff] xor (k2 ushr 8)
                b[i] = plain.toByte()
            }
            return n
        }

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
        }

        /** The 12th header byte is the password check: the CRC's high byte, or the DOS time's. */
        fun checkHeader(crc: Long, flags: Int, time: Int) {
            val header = ByteArray(12)
            var got = 0
            while (got < header.size) {
                val n = read(header, got, header.size - got)
                if (n < 0) throw BadArchiveSecret()
                got += n
            }
            val expected = if (flags and 8 != 0) (time ushr 8) and 0xff else (crc ushr 24).toInt() and 0xff
            if ((header[11].toInt() and 0xff) != expected) throw BadArchiveSecret()
        }

        override fun close() = source.close()
    }

    private class StoredCheckedInput(
        private val source: InputStream, private val expectedSize: Long, private val expectedCrc: Long,
    ) : InputStream() {
        private val crc = CRC32()
        private var size = 0L
        private var checked = false
        private val one = ByteArray(1)

        override fun read(): Int = if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = source.read(b, off, len)
            if (n > 0) {
                crc.update(b, off, n)
                size += n
                return n
            }
            if (!checked) {
                checked = true
                if (size != expectedSize || crc.value != expectedCrc) corrupt()
            }
            return -1
        }

        override fun close() = source.close()
    }

    private class InflatingCheckedInput(private val source: InputStream, private val expectedCrc: Long) : InputStream() {
        private val inflater = Inflater(true)
        private val compressed = ByteArray(16 * 1024)
        private val crc = CRC32()
        private var checked = false
        private val one = ByteArray(1)

        override fun read(): Int = if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (true) {
                if (inflater.needsInput()) {
                    val n = source.read(compressed, 0, compressed.size)
                    if (n < 0) break
                    if (n > 0) inflater.setInput(compressed, 0, n)
                }
                val got = try {
                    inflater.inflate(b, off, len)
                } catch (e: DataFormatException) {
                    throw IOException("Corrupt compressed data — check the password or the file", e)
                }
                if (got > 0) {
                    crc.update(b, off, got)
                    return got
                }
                if (inflater.finished()) break
                if (inflater.needsDictionary()) throw IOException("Unsupported compression in this archive")
                if (!inflater.needsInput()) break
            }
            if (!checked) {
                checked = true
                if (crc.value != expectedCrc) corrupt()
            }
            return -1
        }

        override fun close() {
            inflater.end()
            source.close()
        }
    }

    private fun corrupt(): Nothing =
        throw IOException("An entry failed its integrity check — the password may be wrong or the file is damaged")
}
