package com.example.myapplication.data

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Only fixture files below a unique cache root are read or changed. */
@RunWith(AndroidJUnit4::class)
class QbankMediaAndroidTest {
    private val alias = "medos_fixture_" + java.util.UUID.randomUUID()
    private val password = java.util.UUID.randomUUID().toString()
    private lateinit var credentials: ContentCredentials
    private lateinit var fixtureContext: Context
    private lateinit var root: File
    private lateinit var context: Context
    private val png = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aE1EAAAAASUVORK5CYII=",
    )

    @Before
    fun setUp() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        root = File(base.cacheDir, "qbank-media-${java.lang.System.nanoTime()}").apply { mkdirs() }
        fixtureContext = object : ContextWrapper(base) {
            override fun getExternalFilesDir(type: String?): File = root
            override fun getFilesDir(): File = File(root, "internal").apply { mkdirs() }
            override fun getNoBackupFilesDir(): File = File(root, "no-backup").apply { mkdirs() }
            override fun getCacheDir(): File = File(root, "cache").apply { mkdirs() }
        }
        credentials = ContentCredentials(fixtureContext, alias)
        credentials.change(com.example.myapplication.crypto.ContentField.UWORLD, password.toByteArray(), credentials.refresh().revision)
        context = MediaReadContext(fixtureContext, credentials.lease())
        File(root, "data/qbank/amboss-step1/bank.db").apply {
            parentFile?.mkdirs()
            writeText("unused by media resolver")
        }
        DatabaseManager.invalidateArtifactState()
    }

    @After
    fun tearDown() {
        (context as? MediaReadContext)?.reader?.close()
        java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
        DatabaseManager.invalidateArtifactState()
        root.deleteRecursively()
    }

    @Test
    fun encrypted_primary_media_is_decoded_with_its_actual_filename() {
        asset("qbank/amboss-step1/media-E/Figure.PNG", encrypt("Figure.PNG", png))

        val resolved = DatabaseManager.resolveQbankMediaUrl(context, "amboss-step1", "figure.png")

        assertArrayEquals(png, File(Uri.parse(requireNotNull(resolved)).path!!).readBytes())
    }

    @Test
    fun replacement_shared_asset_does_not_reuse_old_decoded_bytes() {
        val source = asset("amboss/Images/figure.png", encrypt("figure.png", png))
        val first = DatabaseManager.resolveQbankMediaUrl(context, "amboss-step1", "figure.png")
        assertArrayEquals(png, File(Uri.parse(requireNotNull(first)).path!!).readBytes())
        val replacement = png + byteArrayOf(0, 1, 2, 3)
        source.writeBytes(encrypt("figure.png", replacement))
        source.setLastModified(source.lastModified() + 2_000L)

        val resolved = DatabaseManager.resolveQbankMediaUrl(context, "amboss-step1", "figure.png")

        assertArrayEquals(replacement, File(Uri.parse(requireNotNull(resolved)).path!!).readBytes())
    }

    @Test
    fun invalid_shared_media_is_unavailable_instead_of_cached_as_an_image() {
        asset("amboss/Images/figure.png", ByteArray(64) { 7 })

        val failure = runCatching { DatabaseManager.resolveQbankMediaUrl(context, "amboss-step1", "figure.png") }.exceptionOrNull()
        org.junit.Assert.assertTrue(failure is com.example.myapplication.crypto.ContentFailure)
    }

    @Test
    fun plain_shared_media_is_served_directly_without_a_duplicate_cache_copy() {
        val source = asset("amboss/Images/figure.png", png)

        val resolved = DatabaseManager.resolveQbankMediaUrl(context, "amboss-step1", "figure.png")

        assertEquals(source.canonicalPath, File(Uri.parse(requireNotNull(resolved)).path!!).canonicalPath)
    }

    @Test fun same_reader_revokes_replaced_failed_and_missing_assets_in_both_viewers() {
        val reader = (context as MediaReadContext).reader
        val source = asset("amboss/Images/figure.png", encrypt("figure.png", png))
        asset("amboss/Images/other.png", encrypt("other.png", png))
        fun url(name: String) = DatabaseManager.resolveQbankMediaUrl(context, "amboss-step1", name)
        fun allowed(url: String, expected: Boolean) {
            assertEquals(expected, com.example.myapplication.ui.allowedQbankFile(url, reader))
            assertEquals(expected, com.example.myapplication.ui.blockedQbankResponse(url, reader) == null)
        }
        val other = requireNotNull(url("other.png"))
        val first = requireNotNull(url("figure.png"))
        source.writeBytes(encrypt("figure.png", png + byteArrayOf(1)))
        val second = requireNotNull(url("figure.png"))
        allowed(first, false)
        allowed(second, true)
        source.writeBytes(ByteArray(16))
        org.junit.Assert.assertTrue(runCatching { url("figure.png") }.isFailure)
        allowed(second, false)
        source.writeBytes(encrypt("figure.png", png))
        val third = requireNotNull(url("figure.png"))
        org.junit.Assert.assertTrue(source.delete())
        assertNull(url("figure.png"))
        allowed(third, false)
        allowed(other, true)
    }

    private fun asset(relative: String, bytes: ByteArray): File = File(root, "data/$relative").apply {
        parentFile?.mkdirs()
        writeBytes(bytes)
    }

    private fun encrypt(filename: String, bytes: ByteArray): ByteArray {
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(
            PBEKeySpec(password.toCharArray(), filename.padEnd(8, ' ').toByteArray(), 19, 128),
        ).encoded
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key, "AES"),
            IvParameterSpec(byteArrayOf(0x11, 0x73, 0x69, 0x66, 0x67, 0x68, 0x6f, 0x6b,
                0x6c, 0x7a, 0x78, 0x77, 0x76, 0x62, 0x6e, 0x6d)),
        )
        return cipher.doFinal(bytes)
    }
}
