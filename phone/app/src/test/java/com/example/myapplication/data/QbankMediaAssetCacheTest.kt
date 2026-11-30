package com.example.myapplication.data

import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QbankMediaAssetCacheTest {
    private val png = java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aE1EAAAAASUVORK5CYII=")

    @Test
    fun each_encrypted_request_verifies_current_source_even_if_metadata_matches() = withFixture { root ->
        val source = File(root, "source.png").apply { writeBytes(ByteArray(16)) }
        val cache = File(root, "cache")
        var decodes = 0
        val first = QbankMediaAssetCache.resolve(source, cache) { _, _ -> decodes += 1; png.copyOf() }
        val repeated = QbankMediaAssetCache.resolve(source, cache) { _, _ -> decodes += 1; png.copyOf() }
        assertTrue(first != repeated)
        assertEquals(2, decodes)

        val timestamp = source.lastModified()
        source.writeBytes(ByteArray(16) { 1 })
        assertTrue(source.setLastModified(timestamp))
        val replacement = png + byteArrayOf(2)
        val changed = QbankMediaAssetCache.resolve(source, cache) { _, _ -> decodes += 1; replacement.copyOf() }

        assertEquals(3, decodes)
        assertArrayEquals(replacement, requireNotNull(changed).readBytes())
    }

    @Test
    fun failed_decoder_does_not_leave_a_served_file_or_partial_output() = withFixture { root ->
        val source = File(root, "source.png").apply { writeBytes(ByteArray(16)) }
        val cache = File(root, "cache")

        assertNull(QbankMediaAssetCache.resolve(source, cache) { _, _ -> error("corrupt") })
        assertTrue(cache.listFiles().isNullOrEmpty())
    }

    @Test
    fun quota_refuses_a_new_asset_without_evicting_an_active_file() = withFixture { root ->
        val source = File(root, "source.png").apply { writeBytes(ByteArray(16)) }
        val cache = File(root, "cache").apply { mkdirs() }
        repeat(260) { File(cache, "old-$it.png").writeBytes(png) }

        val failure = runCatching { QbankMediaAssetCache.resolve(source, cache) { _, _ -> png.copyOf() } }.exceptionOrNull()
        assertTrue(failure is com.example.myapplication.crypto.ContentFailure)
        assertEquals(260, cache.listFiles().orEmpty().size)
    }

    @Test
    fun oversized_ciphertext_is_rejected_before_allocating_or_decoding() = withFixture { root ->
        val source = File(root, "large.mp4")
        RandomAccessFile(source, "rw").use { it.setLength(32L * 1024 * 1024 + 1) }
        var decodes = 0

        assertNull(QbankMediaAssetCache.resolve(source, File(root, "cache")) { _, _ -> decodes += 1; png.copyOf() })
        assertEquals(0, decodes)
    }

    @Test fun audio_sync_prefix_is_not_a_png_or_a_complete_audio_frame() = withFixture { root ->
        val opaque = ByteArray(16).apply { this[0] = -1; this[1] = -32 }
        for (ext in listOf("png","mp3")) {
            val source = File(root, "sample.$ext").apply { writeBytes(opaque) }
            assertNull(QbankMediaAssetCache.resolve(source, File(root,"cache")) { _, _ -> byteArrayOf() })
        }
        val mismatch = File(root, "sample.gif").apply { writeBytes(png) }
        assertNull(QbankMediaAssetCache.resolve(mismatch, File(root,"cache")) { _, _ -> byteArrayOf() })
    }

    @Test fun ordinary_pcm_wave_is_served_without_requesting_a_password() = withFixture { root ->
        val wave = java.nio.ByteBuffer.allocate(46).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(38).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(8000).putInt(16000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(2).putShort(0).array()
        val source = File(root,"sound.wav").apply { writeBytes(wave) }
        assertTrue(QbankMediaAssetCache.resolve(source, File(root,"cache")) { _, _ -> error("Unexpected decode") } == source)
    }

    @Test fun independently_encoded_webm_is_served_directly() = withFixture { root ->
        val source = File(root, "clip.webm").apply {
            writeBytes(java.util.Base64.getDecoder().decode("GkXfo59ChoEBQveBAULygQRC84EIQoKEd2VibUKHgQJChYECGFOAZwEAAAAAAAHpEU2bdLpNu4tTq4QVSalmU6yBoU27i1OrhBZUrmtTrIHYTbuMU6uEElTDZ1OsggElTbuMU6uEHFO7a1OsggHT7AEAAAAAAABZAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAVSalmsirXsYMPQkBNgI1MYXZmNjIuMTIuMTAwV0GNTGF2ZjYyLjEyLjEwMESJiEBEAAAAAAAAFlSua8iuAQAAAAAAAD/XgQFzxYgdM7Ku16JNHZyBACK1nIN1bmSIgQCGhVZfVlA4g4EBI+ODhAJiWgDgkLCBELqBEJqBAlWwhFW5gQESVMNn/HNzoGPAgGfImkWjh0VOQ09ERVJEh41MYXZmNjIuMTIuMTAwc3PWY8CLY8WIHTOyrteiTR1nyKFFo4dFTkNPREVSRIeUTGF2YzYyLjI4LjEwMCBsaWJ2cHhnyKFFo4hEVVJBVElPTkSHkzAwOjAwOjAwLjA0MDAwMDAwMAAfQ7Z1qOeBAKOjgQAAgBACAJ0BKhAAEAAARwiFhYiFhIgCAgAMDWAA/v+rUIAcU7trkbuPs4EAt4r3gQHxggGm8IED"))
        }
        assertEquals(source, QbankMediaAssetCache.resolve(source, File(root, "cache")) { _, _ -> error("Unexpected decode") })
    }

    private fun withFixture(test: (File) -> Unit) {
        val root = Files.createTempDirectory("qbank-media-cache").toFile()
        try {
            test(root)
        } finally {
            root.deleteRecursively()
        }
    }
}
