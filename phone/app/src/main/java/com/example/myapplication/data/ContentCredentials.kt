package com.example.myapplication.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.example.myapplication.crypto.*
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class ContentStatus(
    val fields: Set<ContentField> = emptySet(),
    val issue: ContentCode? = null,
    val revision: Long = 0,
)

internal class ContentCredentials(
    private val context: Context,
    private val alias: String = "medos_content_wrap_v1",
    private val beforeCommit: () -> Unit = {},
    private val afterCommit: () -> Unit = {},
) : ContentAccess {
    private val mediaRoot by lazy {
        File(context.cacheDir, "qbank-content").let { File(it, java.util.UUID.randomUUID().toString()) }
    }
    fun lease(revision: Long = status.value.revision) = QbankMediaLease(this, mediaRoot, revision)

    private val file get() = File(context.noBackupFilesDir, "medos-content/credentials.v1")
    private val fieldRevision = mutableMapOf<ContentField, Long>()
    private var lastRecoveryRevision = 0L
    private val stream = MutableStateFlow(ContentStatus())
    val status = stream.asStateFlow()
    private val aad = "com.example.myapplication/content-passwords/1".toByteArray()
    private val magic = byteArrayOf(77, 67, 80, 1)
    private val maxEnvelope = 17 * 1024
    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key(create: Boolean): SecretKey {
        val existing = store().getKey(alias, null)
        if (existing is SecretKey) return existing
        if (existing != null || !create) throw ContentFailure(ContentCode.RESET)
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        return generator.generateKey()
    }

    private fun publish(fields: Set<ContentField>, issue: ContentCode? = null, force: Boolean = false, edited: ContentField? = null) {
        val old = stream.value
        if (force || old.fields != fields || old.issue != issue) {
            val revision = old.revision + 1
            if (old.issue != issue || force && edited == null) lastRecoveryRevision = revision
            ContentField.entries.filter { it == edited || (it in old.fields) != (it in fields) }
                .forEach { fieldRevision[it] = revision }
            stream.value = ContentStatus(fields.toSet(), issue, revision)
        }
    }

    private fun unreadable(): Nothing = throw ContentFailure(ContentCode.RESET)
    private fun load(): MutableMap<ContentField, ByteArray> {
        val target = file
        val bytes = try {
            AtomicFile(target).openRead().use { input ->
                val size = input.channel.size()
                if (size !in 33L..maxEnvelope.toLong()) unreadable()
                val buf = ByteArray(size.toInt())
                java.io.DataInputStream(input).readFully(buf)
                if (input.read() != -1) unreadable()
                buf
            }
        } catch (missing: FileNotFoundException) {
            // Files.notExists is false when permission or an I/O error obscures existence.
            val noLinks = java.nio.file.LinkOption.NOFOLLOW_LINKS
            val (base, backup, staging) = siblings(target).map { it.toPath() }
            if (Files.notExists(base, noLinks) && Files.notExists(backup, noLinks)) {
                if (Files.isRegularFile(staging, noLinks)) Files.delete(staging)
                if (Files.notExists(staging, noLinks)) return mutableMapOf()
            }
            throw ContentFailure(ContentCode.RETRY)
        }
        if (!bytes.copyOfRange(0, magic.size).contentEquals(magic)) unreadable()
        val clear = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, bytes, 4, 12))
            updateAAD(aad)
            doFinal(bytes, 16, bytes.size - 16)
        }
        return try {
            try { ContentPayload.decode(clear) } catch (_: Exception) { unreadable() }
        } finally { clear.fill(0) }
    }

    private fun checkedLoad(): MutableMap<ContentField, ByteArray> {
        try { return load().also { publish(it.keys) } }
        catch (e: Exception) {
            val issue = when (e) {
                is ContentFailure -> e.code
                is AEADBadTagException, is KeyPermanentlyInvalidatedException -> ContentCode.RESET
                else -> ContentCode.RETRY
            }
            publish(emptySet(), issue)
            throw ContentFailure(issue)
        }
    }

    @Synchronized fun refresh(): ContentStatus {
        try { checkedLoad().wipe() } catch (_: ContentFailure) { }
        return stream.value
    }

    @Synchronized fun <T> current(revision: Long, action: () -> T): T {
        if (revision != stream.value.revision) throw ContentFailure(ContentCode.STALE)
        return action()
    }

    override fun <T> read(need: ContentNeed, operation: (ByteArray) -> T): T {
        val (password, revision) = synchronized(this) {
            val fields = checkedLoad()
            try {
                val field = need.select(fields.keys) ?: throw ContentFailure(ContentCode.REQUIRED, need)
                fields.getValue(field).copyOf() to stream.value.revision
            } finally { fields.wipe() }
        }
        return try {
            val result = operation(password)
            current(revision) { result }
        } finally { password.fill(0) }
    }

    @Synchronized fun change(field: ContentField, value: ByteArray?, expected: Long) {
        val fields = checkedLoad()
        try {
            if (expected !in maxOf(lastRecoveryRevision, fieldRevision[field] ?: 0L)..stream.value.revision)
                throw ContentFailure(ContentCode.STALE)
            if (value != null) ContentPayload.validate(value)
            fields.remove(field)?.fill(0)
            if (value != null) fields[field] = value.copyOf()
            val target = file
            val data = ContentPayload.encode(fields)
            val encrypted = try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, key(!target.exists()))
                cipher.updateAAD(aad)
                check(cipher.iv.size == 12)
                magic + cipher.iv + cipher.doFinal(data)
            } finally { data.fill(0) }
            val atomic = AtomicFile(target)
            val output = atomic.startWrite()
            try {
                output.write(encrypted)
                output.fd.sync()
                beforeCommit()
            } catch (e: Exception) {
                atomic.failWrite(output)
                throw e
            }
            try {
                atomic.finishWrite(output)
                afterCommit()
                val persisted = load()
                try { check(persisted.keys == fields.keys && fields.all { (k,v) -> persisted.getValue(k).contentEquals(v) }) }
                finally { persisted.wipe() }
            } catch (_: Exception) {
                publish(emptySet(), ContentCode.RETRY, true)
                throw ContentFailure(ContentCode.RETRY)
            }
            publish(fields.keys, force = true, edited = field)
        } catch (e: ContentFailure) { throw e }
        catch (_: KeyPermanentlyInvalidatedException) { publish(emptySet(), ContentCode.RESET, true); throw ContentFailure(ContentCode.RESET) }
        catch (_: Exception) { throw ContentFailure(ContentCode.RETRY) }
        finally { fields.wipe() }
    }

    @Synchronized fun reset(expected: Long) {
        current(expected) {}
        if (stream.value.issue != ContentCode.RESET) throw ContentFailure(ContentCode.STALE)
        publish(emptySet(), ContentCode.RESET, true)
        try {
            val target = file
            AtomicFile(target).delete()
            check(siblings(target).all { Files.notExists(it.toPath()) })
            store().let { it.deleteEntry(alias); check(!it.containsAlias(alias)) }
            publish(emptySet(), force = true)
        } catch (_: Exception) { throw ContentFailure(ContentCode.RETRY) }
    }

    private fun siblings(file: File) = listOf(file, File(file.path + ".bak"), File(file.path + ".new"))
    private fun MutableMap<ContentField, ByteArray>.wipe() {
        values.forEach { it.fill(0) }
        clear()
    }
}
