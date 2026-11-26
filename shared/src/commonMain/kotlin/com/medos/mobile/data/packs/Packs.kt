package com.medos.mobile.data.packs

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The manifest written by `tools/prepare_packs.py` (schema v2), read back on the device.
 *
 * It is the pack's own record of what it contains: every file with its SHA-256, the row count of
 * every table, and where each file came from. The importer trusts nothing else.
 */
@Serializable
data class PackEntryInfo(
    val path: String,
    val bytes: Long = 0,
    val sha256: String = "",
    val method: String = "",
    /**
     * Lazy-media locator. When [zipOffset] is non-negative this file was NOT copied into the pack
     * at import time; it lives in the source ZIP at this local-header offset and is materialised on
     * first access by [PackStore.file]. The source ZIP path is recorded once on the manifest
     * ([PackManifest.sourcePath]). All fields have defaults so older desktop manifests still parse.
     */
    @SerialName("zip_offset") val zipOffset: Long = -1L,
    @SerialName("zip_compressed") val zipCompressed: Long = 0L,
    @SerialName("zip_uncompressed") val zipUncompressed: Long = 0L,
    @SerialName("zip_crc") val zipCrc: Long = 0L,
    @SerialName("zip_method") val zipMethod: Int = 0,
    @SerialName("zip_flags") val zipFlags: Int = 0,
    @SerialName("zip_name") val zipName: String = "",
) {
    /** True when this entry must be extracted from its source ZIP on first access. */
    val isLazy: Boolean get() = zipOffset >= 0 && zipFlags and 1 == 0
}

@Serializable
data class PackTableInfo(val name: String, val rows: Long? = null)

/**
 * Path-derived naming metadata for one database inside a pack, keyed by its pack-relative path in
 * [PackManifest.dbMeta]. Both tokens are copied verbatim from the source path; blank means "no usable
 * token, keep today's naming". Present with defaults so every older manifest still decodes.
 */
@Serializable
data class PackContentMeta(
    val family: String = "", val subject: String = "",
    /** Identity and display title of the source database this DB was copied from. */
    val sourceSha: String = "", val sourceTitle: String = "",
)

@Serializable
data class PackProvenance(val source: String = "", val files: Int = 0, val bytes: Long = 0)

@Serializable
data class PackManifest(
    @SerialName("schema_version") val schemaVersion: Int = 0,
    val id: String = "",
    val title: String = "",
    val summary: String = "",
    val source: String = "",
    val licence: String = "",
    val version: String = "",
    val generated: String = "",
    @SerialName("install_bytes") val installBytes: Long = 0,
    /**
     * Absolute path of the source ZIP a raw-data import came from. Media whose [PackEntryInfo] is
     * lazy is extracted from here on first access, so this archive must stay on the device. Empty
     * for ordinary packs whose files were all copied in.
     */
    @SerialName("source_path") val sourcePath: String = "",
    val entries: List<PackEntryInfo> = emptyList(),
    val tables: Map<String, List<PackTableInfo>> = emptyMap(),
    val provenance: List<PackProvenance> = emptyList(),
    /** v3/catalog metadata (optional; empty for legacy packs). */
    val type: String = "",
    val vendor: String = "",
    /** Path-derived family/subject naming metadata; blank for legacy packs and paths with no token. */
    val family: String = "",
    val subject: String = "",
    /** Where this pack came from: `first_party` or `imported`. Blank is treated as imported until migrated. */
    val origin: String = "",
    /** Install-time source folder name, kept as evidence only; never used for grouping or labels. */
    val folderName: String = "",
    /** Per-database naming metadata, keyed by the DB's pack-relative path. */
    val dbMeta: Map<String, PackContentMeta> = emptyMap(),
    val capabilities: List<String> = emptyList(),
    @SerialName("health_warnings") val healthWarnings: List<String> = emptyList(),
    @SerialName("zip_sha256") val zipSha256: String = "",
    /**
     * Identity of a raw source artifact (a manifest-less PC-data ZIP or a loose SQLite file) that
     * this pack was converted from. Recorded at import so a rescan never offers the same source
     * again as "pending". Empty for ordinary packs that came from a finished MedOS ZIP.
     */
    @SerialName("raw_source_sha256") val rawSourceSha256: String = "",
    @SerialName("raw_source_name") val rawSourceName: String = "",
    @SerialName("installed_from") val installedFrom: String = "",
    @SerialName("installed_at") val installedAt: String = "",
) {
    /** Every SQLite file in the pack, pack-relative. */
    val databasePaths: List<String>
        get() = entries.map { it.path }.filter { it.endsWith(".sqlite") || it.endsWith(".db") || it.endsWith(".sqlite3") }
}

object PackJson {
    /** Manifest files are written by our own builder, but stay lenient so a newer field never breaks an older app. */
    val format = Json { ignoreUnknownKeys = true; isLenient = true }
    const val SCHEMA_VERSION = 2
    const val MANIFEST = "manifest.json"
}

/** A pack that is installed on this device. */
data class InstalledPack(
    val manifest: PackManifest,
    val directory: String,
    val bytesOnDisk: Long,
) {
    val id: String get() = manifest.id
    val title: String get() = manifest.title.ifBlank { manifest.id }
}

/** Why an import stopped, so the UI can react (ask for a secret again) without parsing a message. */
enum class PackImportFailure { None, Encrypted, BadSecret }

/** What was actually found inside a pack after it was installed, shown in the import log. */
data class ImportReport(
    /** The installed pack's own title, never derived from the filename. */
    val bankName: String,
    /** Question banks found, with the source's own question counts. */
    val banks: List<String> = emptyList(),
    val questionCount: Int = 0,
    /** Number of image refs in a sample of questions that the pack did not ship. */
    val missingMedia: Int = 0,
    /** e.g. "2 images referenced by questions are not in this pack". */
    val warnings: List<String> = emptyList(),
) {
    val hasWarnings: Boolean get() = warnings.isNotEmpty() || missingMedia > 0
    /** One compact line for the log card. */
    val summary: String get() = listOfNotNull(
        bankName.ifBlank { null },
        if (questionCount > 0) "$questionCount questions" else null,
        if (banks.size > 1) "${banks.size} banks" else null,
    ).joinToString(" · ")
}

/** Result of importing one `.zip`. [message] is written for the user, never a stack trace. */
data class PackImportResult(
    val packId: String,
    val ok: Boolean,
    val message: String,
    val bytes: Long = 0,
    val files: Int = 0,
    val failure: PackImportFailure = PackImportFailure.None,
    /** Present after a successful install: what the repo actually sees, not what the zip claimed. */
    val report: ImportReport? = null,
)

/**
 * The installed packs on this device. Packs live in plain files under [root] (one directory per
 * pack), never inside the APK: the app ships no medical data at all.
 */
data class PackVerification(
    val checked: Int = 0,
    val present: Int = 0,
    val repaired: Int = 0,
    val missing: Int = 0,
    val wrongSize: Int = 0,
    val unrepairable: Int = 0,
) {
    /** True when nothing needs attention. */
    val healthy get() = missing == 0 && wrongSize == 0 && unrepairable == 0
}

interface PackStore {
    val root: String

    fun installed(): List<InstalledPack>

    /**
     * Immutable cached view of the installed packs, built without opening any database. Composition
     * and fingerprinting read this; stores without nested discovery simply return [installed].
     */
    fun installedSnapshot(): List<InstalledPack> = installed()

    /**
     * Later startup phase: discover databases nested under installed packs. This opens SQLite files,
     * so it is never called from composition, fingerprinting or the first paint.
     */
    fun discoverNestedOnIo() {}

    fun find(id: String): InstalledPack?

    /** Absolute path of [relPath] inside pack [id], or null when the pack or file is missing. */
    fun file(id: String, relPath: String): String?

    fun remove(id: String): Boolean

    /**
     * True for a database discovered inside another installed pack. It can be inspected but not
     * removed here: deleting it would destroy part of its owner pack. Stores without nested
     * discovery always return false.
     */
    fun isNested(id: String): Boolean = false

    /**
     * Drop whatever this store cached about the packs on disk. Called after a pack is installed or
     * removed, so the next [installed] sees the new folder instead of a stale list.
     */
    fun invalidate() {}

    /**
     * Developer repair pass: walk every manifest entry, materialise any old lazy media whose source
     * ZIP is still present, and report files that are missing or the wrong size. No-op on stores
     * that have no repair concept.
     */
    fun verifyAndRepair(): PackVerification = PackVerification()
}

/** What a file in the import folder is: a built pack archive, or a single SQLite database. */
enum class PackFileKind { Zip, Database }

/** A file waiting to be imported. */
data class PackFile(
    val path: String,
    val name: String,
    val bytes: Long,
    val kind: PackFileKind = PackFileKind.Zip,
)

/**
 * Why a file is in the waiting list. Only genuinely pending files carry a PENDING_* code;
 * rejection reasons (a rejected scratch manifest, an already-imported container, an identical DB)
 * stay out of this enum and out of the pending list.
 */
enum class PackPendingReason(val code: String) {
    NEW_PACK("PENDING_NEW_PACK"),
    NEW_DATABASE("PENDING_NEW_DATABASE"),
    VERSION_CHANGED("PENDING_VERSION_CHANGED"),
    BYTES_CHANGED("PENDING_BYTES_CHANGED"),
    UNKNOWN_ZIP("PENDING_UNKNOWN_ZIP"),
    CONTAINER_NEW("PENDING_CONTAINER_NEW"),
    UNPARSEABLE_MANIFEST("PENDING_UNPARSEABLE_MANIFEST"),
    OTHER("PENDING_OTHER"),
}

/** A waiting file plus the reason it survived the pending filters. */
data class PendingPackDetail(val file: PackFile, val reason: PackPendingReason)

/**
 * How far one import has got. Reported from the import thread, so the UI can show real progress
 * instead of a spinner that says nothing: a multi-GB pack takes minutes and silence looks frozen.
 */
data class ImportProgress(
    val fileName: String,
    /** What the importer is doing right now, in words ("copying", "verifying", "reading tables"). */
    val stage: String,
    val doneFiles: Int = 0,
    val totalFiles: Int = 0,
    val doneBytes: Long = 0,
    val totalBytes: Long = 0,
)

/**
 * Imports packs from the files the user put on the device.
 *
 * Two shapes are accepted: a built pack `.zip` (its own manifest is the contract) and a single
 * SQLite file (`.db`, `.sqlite`, `.sqlite3`), which is wrapped in a pack on the spot — the manifest
 * is generated from the file itself, so a database the user already has can be read without
 * building a pack on a computer first.
 */
interface PackInstaller {
    /** Pack files waiting in [folder], newest first. */
    fun findPacks(folder: String): List<PackFile>

    /** Files in [folder] that are new or a different version than what is installed. */
    fun pending(folder: String): List<PackFile>

    /**
     * Computed view of [pending] with a real reason code per file. Repositories that do not
     * distinguish reasons keep the identical file list and report [PackPendingReason.OTHER].
     */
    fun pendingDetailed(folder: String): List<PendingPackDetail> = pending(folder).map { PendingPackDetail(it, PackPendingReason.OTHER) }

    /**
     * Import [path], whether it is a pack zip or a bare SQLite database. [progress] is called from
     * the importing thread with real counts, so the caller can show what is happening.
     *
     * [secret] is the user's archive password (or the three internal keys) for an encrypted PC-data
     * zip. It is held in memory for this import only: never written to a log, a pack or a setting.
     */
    fun importFile(
        path: String,
        progress: (ImportProgress) -> Unit = {},
        secret: String? = null,
    ): PackImportResult

    /**
     * Install pack folders the user already extracted under [folder] — there is no zip to unpack.
     * Returns one result per folder that looked like a pack; folders without a manifest are ignored.
     * Default is a no-op on platforms without a filesystem.
     */
    fun importUncompressedFolders(
        folder: String,
        progress: (ImportProgress) -> Unit = {},
    ): List<PackImportResult> = emptyList()

    /** Append one line to the import log kept next to the packs (`/sdcard/MedOs/import.log`). */
    fun appendLog(line: String) {}

    /**
     * Send every appended line to the UI as it happens, so a long import shows its per-entry
     * errors in the Logs sheet instead of only in a file the user never opens.
     */
    fun setLogSink(sink: ((String) -> Unit)?) {}
}
