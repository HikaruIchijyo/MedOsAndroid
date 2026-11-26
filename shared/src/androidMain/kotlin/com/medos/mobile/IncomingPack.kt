package com.medos.mobile

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.medos.mobile.data.Diagnostics
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Outcome of staging one pack that another app handed us. Exactly one of the two is non-null. */
data class StagedPack(val path: String?, val error: String?)

/** Guards against two replayed intents staging (and therefore importing) the same file twice. */
private val stagingIncoming = AtomicBoolean(false)

/**
 * Copy one content Uri from an Open-with/Share-to intent into app-private cache.
 *
 * The caller extracts and clears the single Uri from the Intent *synchronously* before calling
 * here, so a rotation/replayed intent cannot stage it twice. This helper takes the Uri, not the
 * Intent, for exactly that reason; the extra atomic guard also drops a duplicate delivered in the
 * same frame. ClipData/SEND_MULTIPLE are ignored deliberately — one tap imports one file.
 *
 * Why copy at all: the read grant a chat app gives us with a `content://` Uri is temporary and tied
 * to this Activity. The import runs later, on a background coroutine, so the bytes must be ours by
 * then. App-private cache needs no storage permission and is invisible to the folder scanner, so a
 * staged file can never be mistaken for a pack waiting in `/sdcard/MedOs`.
 */
fun stageIncomingPack(context: Context, uri: Uri, onResult: (StagedPack) -> Unit) {
    if (!stagingIncoming.compareAndSet(false, true)) return
    applicationScope().launch {
        val result = runCatching { copyIncoming(context, uri) }
            // Exception messages can carry paths/query text: report the class only.
            .getOrElse { StagedPack(null, "Could not open the shared file (${Diagnostics.exceptionClass(it)})") }
        stagingIncoming.set(false)
        onResult(result)
    }
}

private fun copyIncoming(context: Context, uri: Uri): StagedPack {
    val name = safeZipName(queryName(context, uri)) ?: return StagedPack(null, "The shared file has no usable .zip name")
    val declared = querySize(context, uri)
    if (declared != null && declared > MAX_BYTES) return StagedPack(null, "That pack is larger than 4 GB and cannot be staged here")

    val dir = File(context.cacheDir, "incoming").apply { mkdirs() }
    // A previous share left behind if the app was killed mid-import is never worth keeping.
    val cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000
    dir.listFiles()?.filter { it.isFile && it.lastModified() < cutoff }?.forEach { it.delete() }
    val out = File(dir, "incoming-${UUID.randomUUID()}-$name")

    try {
        val input = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
            ?: if (uri.scheme == "file" && uri.path != null) File(uri.path!!).inputStream()
            else return StagedPack(null, "The shared file could not be read. Try Save to Files, then open it from MedOs.")
        val header = ByteArray(4)
        var headerLength = 0
        var total = 0L
        val buffer = ByteArray(64 * 1024)
        input.use { stream ->
            FileOutputStream(out).use { file ->
                while (true) {
                    val n = stream.read(buffer)
                    if (n < 0) break
                    if (headerLength < 4) {
                        val take = minOf(4 - headerLength, n)
                        System.arraycopy(buffer, 0, header, headerLength, take)
                        headerLength += take
                    }
                    total += n
                    if (total > MAX_BYTES) return StagedPack(null, "That pack is larger than 4 GB and cannot be staged here")
                    file.write(buffer, 0, n)
                }
            }
        }
        if (headerLength < 4 || !header.contentEquals(byteArrayOf(0x50, 0x4B, 0x03, 0x04)) &&
            !header.contentEquals(byteArrayOf(0x50, 0x4B, 0x05, 0x06)) &&
            !header.contentEquals(byteArrayOf(0x50, 0x4B, 0x07, 0x08))
        ) {
            out.delete()
            return StagedPack(null, "The shared file is not a zip archive")
        }
        return StagedPack(out.absolutePath, null)
    } catch (t: Throwable) {
        out.delete()
        return StagedPack(null, "Could not copy the shared file (${Diagnostics.exceptionClass(t)})")
    }
}

private const val MAX_BYTES = 4L * 1024 * 1024 * 1024

/** Never trust a display name as a path: keep the file's name only, and only safe characters. */
private fun safeZipName(raw: String?): String? {
    val base = File(raw.orEmpty().replace('\\', '/')).name
    val cleaned = base.replace(Regex("[^A-Za-z0-9._-]"), "_").trimStart('.').take(100)
    if (cleaned.isBlank()) return null
    return if (cleaned.endsWith(".zip", true)) cleaned else "$cleaned.zip"
}

private fun queryName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
}.getOrNull()?.ifBlank { uri.lastPathSegment }

private fun querySize(context: Context, uri: Uri): Long? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
        ?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
}.getOrNull()
