package com.example.myapplication.data

import android.content.Context
import android.content.ContextWrapper
import com.example.myapplication.crypto.*
import com.example.myapplication.crypto.UWorldCrypto
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

internal class MediaReadContext(base: Context, val reader: QbankMediaLease) : ContextWrapper(base)

internal class QbankMediaLease(val credentials: ContentCredentials, private val root: File, val revision: Long) {
    private val directory = File(root, UUID.randomUUID().toString())
    private class Request(val name: Pair<String, String>) {
        var source: File? = null
        var served: File? = null
    }
    private val active = mutableMapOf<Pair<String, String>, Request>()
    private var disposed = false
    fun <T> current(action: () -> T): T = credentials.current(revision) {
        synchronized(this) {
            if (disposed) throw ContentFailure(ContentCode.STALE)
            action()
        }
    }
    fun resolve(bank: String, name: String, lookup: () -> File?): File? {
        val key = bank.lowercase(Locale.ROOT) to name.lowercase(Locale.ROOT)
        val request = Request(key)
        fun revoke(old: Request) {
            active.remove(old.name)
            old.served?.takeIf { it.parentFile == directory }?.delete()
        }
        fun checkCurrent() {
            if (active[key] !== request) throw ContentFailure(ContentCode.STALE)
        }
        current { active[key]?.let(::revoke); active[key] = request }
        try {
            val source = lookup()?.canonicalFile ?: return null
            current {
                checkCurrent()
                active.values.filter { it !== request && it.source == source }.forEach(::revoke)
                request.source = source
            }
            QbankMediaAssetCache.retirePriorProcesses(root)
            val result = QbankMediaAssetCache.resolve(source, directory, { filename, bytes ->
                UWorldCrypto.decryptMedia(filename, bytes, credentials)
            }, { partial, complete ->
                current {
                    checkCurrent()
                    QbankMediaAssetCache.publish(root, partial, complete).also { if (it) request.served = complete }
                }
            }) ?: throw ContentFailure(ContentCode.FORMAT)
            return current { checkCurrent(); request.served = result; result }
        } finally {
            synchronized(this) { if (request.served == null && active[key] === request) active.remove(key) }
        }
    }

    fun permits(file: File): Boolean = try {
        val canonical = file.canonicalFile
        QbankMediaAssetCache.recognizedHeader(canonical) && current { active.values.any { it.served == canonical } }
    } catch (_: Exception) { false }

    fun close() {
        synchronized(this) { disposed = true; active.clear() }
        CoroutineScope(Dispatchers.IO).launch {
            directory.listFiles()?.filter { it.isFile && it.canonicalFile.parentFile == directory.canonicalFile }
                ?.forEach { it.delete() }
            directory.delete()
        }
    }
}

internal object QbankMediaAssetCache {
    private val preparedRoots = mutableSetOf<File>()
    @Synchronized fun retirePriorProcesses(root: File) {
        if (root in preparedRoots) return
        val parent = root.parentFile ?: throw ContentFailure(ContentCode.IO)
        val uuid = Regex("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")
        for (old in parent.listFiles().orEmpty()) {
            if (old == root || !uuid.matches(old.name) || old.canonicalFile != old.absoluteFile) continue
            for (lease in old.listFiles().orEmpty()) {
                if (!uuid.matches(lease.name) || lease.canonicalFile != lease.absoluteFile) continue
                for (file in lease.listFiles().orEmpty()) {
                    if (file.isFile && file.canonicalFile == file.absoluteFile && !file.delete())
                        throw ContentFailure(ContentCode.IO)
                }
                lease.delete()
            }
            old.delete()
        }
        preparedRoots.add(root)
    }

    private const val MAX_DECODE_BYTES = 32 * 1024 * 1024
    private const val MAX_CACHE_BYTES = 64L * 1024 * 1024
    private const val MAX_CACHE_FILES = 256
    private val extensions = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "mp3", "mp4", "m4a", "m4v", "mov", "wav", "webm", "ogg")

    fun resolve(source: File, cacheDirectory: File, decode: (String, ByteArray) -> ByteArray): File? =
        resolve(source, cacheDirectory, decode) { part, complete -> publish(cacheDirectory, part, complete) }

    fun resolve(source: File, directory: File, decode: (String, ByteArray) -> ByteArray,
                publishCurrent: (File, File) -> Boolean): File? {
        if (!source.isFile || source.length() == 0L || source.extension.lowercase(Locale.ROOT) !in extensions) return null
        if (recognizedHeader(source)) return source
        if (source.length() > MAX_DECODE_BYTES) return null
        val encrypted = readBounded(source) ?: return null
        val bytes = try { decode(source.name, encrypted) }
            catch (e: ContentFailure) { throw e }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { return null }
        try {
            if (!recognizedHeader(source.extension, bytes) || bytes.size > MAX_DECODE_BYTES) return null
            if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) throw ContentFailure(ContentCode.IO)
            val complete = File(directory, UUID.randomUUID().toString() + "." + source.extension.lowercase(Locale.ROOT))
            val partial = File.createTempFile("media-", ".part", directory)
            try {
                partial.outputStream().use { it.write(bytes); it.fd.sync() }
                if (!publishCurrent(partial, complete)) throw ContentFailure(ContentCode.IO)
                return complete
            } finally { partial.delete() }
        } finally { bytes.fill(0) }
    }

    @Synchronized internal fun publish(root: File, partial: File, complete: File): Boolean {
        var bytes = 0L
        var count = 0
        root.walkTopDown().maxDepth(3).filter { it.isFile }.forEach {
            bytes += it.length()
            if (++count > MAX_CACHE_FILES || bytes > MAX_CACHE_BYTES) return false
        }
        return !complete.exists() && partial.renameTo(complete)
    }

    private fun readBounded(file: File): ByteArray? = file.inputStream().use { input ->
        val output = ByteArrayOutputStream(minOf(file.length().toInt(), 64 * 1024))
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (output.size() + count > MAX_DECODE_BYTES) return@use null
            output.write(buffer, 0, count)
        }
        output.toByteArray()
    }

    internal fun recognizedHeader(file: File): Boolean = java.io.RandomAccessFile(file, "r").use { input ->
        val size = input.length()
        val prefix = ByteArray(minOf(size, 65536L).toInt())
        input.readFully(prefix)
        if (file.extension.equals("mp3", true)) {
            val start = id3End(prefix)
            if (start >= prefix.size && start + 4L <= size) {
                input.seek(start.toLong())
                val frame = ByteArray(4)
                input.readFully(frame)
                return@use mp3Frame(frame, 0, size - start)
            }
        }
        recognizedHeader(file.extension, prefix, size)
    }

    private fun id3End(bytes: ByteArray): Int {
        if (bytes.size < 3 || !bytes.textAt(0, "ID3")) return 0
        if (bytes.size < 10 || bytes[3].toInt() !in 2..4 || (6..9).any { bytes[it] < 0 }) return -1
        val length = (6..9).fold(0) { size, i -> (size shl 7) or bytes[i].toInt() }
        return 10 + length + if (bytes[3].toInt() == 4 && bytes[5].toInt() and 16 != 0) 10 else 0
    }

    private fun mp3Frame(b: ByteArray, offset: Int, remaining: Long): Boolean {
        if (offset < 0 || offset + 4 > b.size || b.u(offset) != 255) return false
        val bits = b.u(offset + 1)
        val version = bits ushr 3 and 3
        if (bits and 224 != 224 || version == 1 || bits ushr 1 and 3 != 1) return false
        val rates = if (version == 3) intArrayOf(0,32,40,48,56,64,80,96,112,128,160,192,224,256,320)
            else intArrayOf(0,8,16,24,32,40,48,56,64,80,96,112,128,144,160)
        val settings = b.u(offset + 2)
        val bitrate = rates.getOrNull(settings ushr 4)?.takeIf { it > 0 } ?: return false
        val hz = intArrayOf(44100,48000,32000).getOrNull(settings ushr 2 and 3) ?: return false
        val scale = if (version == 3) 1 else if (version == 2) 2 else 4
        val length = (if (version == 3) 144000 else 72000) * bitrate / (hz / scale) + (settings ushr 1 and 1)
        return b.u(offset + 3) and 3 != 2 && length in 4..remaining
    }

    private fun ByteArray.u(i: Int) = this[i].toInt() and 255
    private fun ByteArray.textAt(at: Int, text: String) = at >= 0 && at + text.length <= size &&
        text.indices.all { u(at + it) == text[it].code }

    internal fun recognizedHeader(extension: String, bytes: ByteArray, size: Long = bytes.size.toLong()): Boolean {
        fun sig(vararg values: Int) = bytes.size >= values.size && values.indices.all { bytes.u(it) == values[it] }
        fun u32(at: Int, little: Boolean = false): Long =
            (0..3).fold(0L) { value, i -> (value shl 8) or bytes.u(at + if (little) 3 - i else i).toLong() }
        fun text(at: Int, value: String) = bytes.textAt(at, value)
        val ext = extension.lowercase(Locale.ROOT)
        return when (ext) {
            "png" -> bytes.size >= 33 && sig(137,80,78,71,13,10,26,10) && u32(8) == 13L && text(12,"IHDR") &&
                u32(16) in 1..Int.MAX_VALUE && u32(20) in 1..Int.MAX_VALUE && bytes.u(24) in listOf(1,2,4,8,16) &&
                bytes.u(25) in listOf(0,2,3,4,6) && bytes.u(26) == 0 && bytes.u(27) == 0 && bytes.u(28) <= 1
            "jpg", "jpeg" -> bytes.size >= 8 && sig(255,216,255) && bytes.u(3) in 192..254 &&
                (bytes.u(4) * 256 + bytes.u(5)).toLong() in 2..(size - 4)
            "gif" -> bytes.size >= 14 && (text(0,"GIF87a") || text(0,"GIF89a")) &&
                (bytes.u(6) or bytes.u(7)) != 0 && (bytes.u(8) or bytes.u(9)) != 0
            "webp" -> bytes.size >= 20 && text(0,"RIFF") && text(8,"WEBP") &&
                u32(4,true) + 8 <= size && listOf("VP8 ", "VP8L", "VP8X").any { text(12,it) } &&
                u32(16,true) in 1..(size - 20)
            "wav" -> {
                if (bytes.size < 36 || !text(0,"RIFF") || !text(8,"WAVE") || u32(4,true) + 8 > size) return false
                var at = 12
                var format = false
                while (at + 8 <= bytes.size) {
                    val length = u32(at + 4,true)
                    if (length > size - at - 8) return false
                    if (text(at,"fmt ") && length >= 16 && at + 24 <= bytes.size)
                        format = (bytes.u(at + 8) or bytes.u(at + 9)) != 0 && (bytes.u(at + 10) or bytes.u(at + 11)) != 0 && u32(at + 12,true) > 0
                    if (text(at,"data")) return format && length > 0
                    if (length > bytes.size - at - 8) break
                    at += 8 + length.toInt() + (length.toInt() and 1)
                }
                false
            }
            "mp3" -> id3End(bytes).let { mp3Frame(bytes, it, size - it) }
            "mp4", "m4v", "m4a", "mov" -> bytes.size >= 16 && text(4,"ftyp") && u32(0) in 16..size &&
                (8..11).all { bytes.u(it) in 32..126 }
            "webm" -> bytes.size >= 20 && sig(26,69,223,163) &&
                (4 until minOf(bytes.size - 6,4096)).any { bytes.u(it) == 66 && bytes.u(it+1) == 130 &&
                    bytes.u(it+2) == 132 && text(it+3,"webm") } &&
                (4 until minOf(bytes.size - 3,8192)).any { bytes.u(it) == 24 && bytes.u(it+1) == 83 && bytes.u(it+2) == 128 && bytes.u(it+3) == 103 }
            "ogg" -> bytes.size >= 28 && text(0,"OggS") && bytes.u(4) == 0 && bytes.u(5) and 2 != 0 &&
                bytes.u(26) > 0 && 27 + bytes.u(26) <= size
            "bmp" -> bytes.size >= 26 && text(0,"BM") && u32(2,true) in 26..size && u32(10,true) in 14 until size &&
                u32(14,true) in listOf(12L,40L,52L,56L,108L,124L)
            else -> false
        }
    }
}
