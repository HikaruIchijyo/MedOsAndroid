package com.example.myapplication.crypto

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.nio.ByteBuffer
import java.util.Base64
import java.util.concurrent.CancellationException
import java.util.zip.CRC32
import java.util.zip.Inflater

enum class ContentField(val id: Int, val title: String) {
    COMMON(1, "Shared legacy password"), AMBOSS(2, "AMBOSS / legacy library password"),
    UWORLD(3, "QBank password"), V2(4, "Version 2 passphrase"), UTD(5, "UpToDate password")
}

enum class ContentNeed(val title: String, private vararg val fields: ContentField) {
    LIBRARY("library", ContentField.AMBOSS, ContentField.COMMON),
    QBANK("QBank", ContentField.UWORLD, ContentField.COMMON),
    V2("version 2", ContentField.V2), UTD("UpToDate", ContentField.UTD);

    fun select(available: Set<ContentField>): ContentField? = fields.firstOrNull(available::contains)
}

enum class ContentCode { REQUIRED, UNUSABLE, RESET, RETRY, FORMAT, ABSENT, IO, STALE }

class ContentFailure(val code: ContentCode, val need: ContentNeed? = null) :
    RuntimeException(when (code) {
        ContentCode.REQUIRED -> "Enter the ${need?.title ?: "content"} password in Content passwords, then reopen this item."
        ContentCode.UNUSABLE -> "Check the ${need?.title ?: "content"} password. If it is correct, check the installed pack."
        ContentCode.RESET -> "Content settings are unreadable. Open Content passwords to reset them."
        ContentCode.RETRY -> "Content settings are temporarily unavailable. Check settings before retrying."
        ContentCode.STALE -> "Content settings changed. Reopen this item."
        ContentCode.FORMAT -> "The installed item has an invalid format."
        ContentCode.ABSENT -> "This item is missing from the installed pack."
        ContentCode.IO -> "The local item could not be read."
    }, null, false, false) {
    val settingsAction get() = code == ContentCode.REQUIRED || code == ContentCode.UNUSABLE || code == ContentCode.RESET || code == ContentCode.RETRY
}

interface ContentAccess {
    fun <T> read(need: ContentNeed, operation: (ByteArray) -> T): T
}

internal object ContentPayload {
    const val VALUE_MAX = 4096
    const val TOTAL_MAX = 16384
    fun encode(fields: Map<ContentField, ByteArray>): ByteArray {
        require(fields.size <= ContentField.entries.size)
        require(1 + fields.values.sumOf { 3 + it.size } <= TOTAL_MAX)
        fields.values.forEach(::validate)
        val output = ByteBuffer.allocate(1 + fields.values.sumOf { 3 + it.size })
        output.put(fields.size.toByte())
        fields.forEach { (field, value) ->
            output.put(field.id.toByte()).putShort(value.size.toShort()).put(value)
        }
        return output.array()
    }

    fun decode(bytes: ByteArray): MutableMap<ContentField, ByteArray> {
        require(bytes.size in 1..TOTAL_MAX)
        val result = mutableMapOf<ContentField, ByteArray>()
        try {
            DataInputStream(bytes.inputStream()).use { stream ->
                val count = stream.readUnsignedByte()
                require(count <= ContentField.entries.size)
                repeat(count) {
                    val id = stream.readUnsignedByte()
                    val field = ContentField.entries.single { it.id == id }
                    require(field !in result)
                    val size = stream.readUnsignedShort()
                    require(size in 1..minOf(VALUE_MAX, stream.available()))
                    val value = ByteArray(size)
                    result[field] = value
                    stream.readFully(value)
                    validate(value)
                }
                require(stream.available() == 0)
            }
            return result
        } catch (e: Exception) {
            result.values.forEach { it.fill(0) }
            throw e
        }
    }

    fun validate(bytes: ByteArray) {
        require(bytes.size in 1..VALUE_MAX)
        val decoded = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes))
        if (decoded.hasArray()) decoded.array().fill('\u0000')
    }
}

internal object ContentBytes {
    const val MAX = 32 * 1024 * 1024
    private val slots = java.util.concurrent.Semaphore(2, true)
    fun <T> bounded(action: () -> T): T {
        try { slots.acquire() } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw CancellationException()
        }
        return try { action() } finally { slots.release() }
    }
    fun ciphertext(value: String): ByteArray {
        if (value.length !in 1..((MAX + 2) / 3 * 4 + 1024 * 1024)) throw ContentFailure(ContentCode.FORMAT)
        return try {
            val bytes = Base64.getDecoder().decode(value.filterNot { it in " \t\r\n" })
            if (bytes.size !in 1..MAX) throw ContentFailure(ContentCode.FORMAT)
            bytes
        } catch (_: IllegalArgumentException) {
            throw ContentFailure(ContentCode.FORMAT)
        }
    }

    fun text(bytes: ByteArray): String = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString().also {
        require(it.isNotBlank() && '\u0000' !in it)
    }

    fun inflate(bytes: ByteArray, legacyPadding: Boolean = false): ByteArray {
        val result = ByteArrayOutputStream()
        val buffer = ByteArray(16384)
        var at = 0
        fun u(i: Int) = bytes[i].toInt() and 255
        fun le(i: Int) = (0..3).fold(0L) { n, shift -> n or (u(i + shift).toLong() shl (shift * 8)) }
        do {
            val start = at
            require(bytes.size - at >= 18 && u(at) == 31 && u(at + 1) == 139 && u(at + 2) == 8)
            val flags = u(at + 3)
            require(flags and 224 == 0)
            at += 10
            if (flags and 4 != 0) { val count = u(at) or (u(at + 1) shl 8); at += 2 + count }
            for (flag in listOf(8,16)) if (flags and flag != 0) { while (u(at++) != 0) { } }
            if (flags and 2 != 0) {
                val header = CRC32().apply { update(bytes, start, at - start) }
                require((header.value and 65535L).toInt() == (u(at) or (u(at + 1) shl 8)))
                at += 2
            }
            val inflater = Inflater(true)
            val crc = CRC32()
            val size = result.size()
            try {
                inflater.setInput(bytes, at, bytes.size - at)
                while (!inflater.finished()) {
                    val count = inflater.inflate(buffer)
                    require(count > 0 || inflater.finished())
                    require(count <= MAX - result.size())
                    crc.update(buffer, 0, count)
                    result.write(buffer, 0, count)
                }
                at += inflater.totalIn
            } finally { inflater.end() }
            require(bytes.size - at >= 8 && le(at) == crc.value && le(at + 4) == (result.size() - size).toLong())
            at += 8
        } while (bytes.size - at >= 2 && u(at) == 31 && u(at + 1) == 139)
        if (at != bytes.size) {
            val remaining = bytes.size - at
            require(legacyPadding && remaining in 1..16 &&
                ((at until bytes.size).all { u(it) == remaining } || (at until bytes.size).all { u(it) == 0 }))
        }
        return result.toByteArray()
    }

    inline fun <T> checked(error: ContentCode, need: ContentNeed, job: () -> T): T = try {
        job()
    } catch (e: CancellationException) { throw e }
    catch (e: ContentFailure) { throw e }
    catch (_: Exception) { throw ContentFailure(error, need) }
}
