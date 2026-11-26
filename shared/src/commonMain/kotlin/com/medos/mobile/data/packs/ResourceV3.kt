package com.medos.mobile.data.packs

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** MedOS v3 resource manifest (`manifest.json`, schema medos.resource.v3). */
@Serializable
data class ResourceFileV3(
    val path: String,
    val bytes: Long = 0,
    val sha256: String = "",
    val method: String = "",
    val role: String = "file",
)

@Serializable
data class ResourceDbV3(
    val path: String,
    val role: String = "",
    val schemaKind: String = "",
    val tables: Map<String, Int> = emptyMap(),
    /**
     * Optional, path-derived naming metadata for this database (vendored token + subject token,
     * verbatim from the source path). Filled during compat normalization so a bank whose zip
     * carries a generic manifest still shows its real family/subject. Blank when the path holds no
     * usable subject token — nothing is invented. Older manifests leave these at their defaults.
     */
    val family: String = "",
    val subject: String = "",
    /** Identity of the source database artifact; defaults to this file's manifest hash. */
    val sourceSha: String = "",
    /** This database's own display title, never its ZIP or install folder. */
    val sourceTitle: String = "",
)

@Serializable
data class ResourceSourceV3(
    val archive: String = "",
    val sourcePaths: List<String> = emptyList(),
    val builtAt: String = "",
    val builder: String = "",
)

@Serializable
data class ResourceHealthV3(
    val warnings: List<ResourceWarningV3> = emptyList(),
)

@Serializable
data class ResourceWarningV3(
    val kind: String = "",
    val path: String = "",
    val reason: String = "",
    val payload: String = "",
)

@Serializable
data class ResourceManifestV3(
    val schema: String = "",
    val schemaVersion: Int = 0,
    val id: String = "",
    val type: String = "",
    val title: String = "",
    val vendor: String = "",
    /** Optional path-derived family (vendor/content family); blank when the source has no such token. */
    val family: String = "",
    /** Optional path-derived subject/subcategory; blank when the source has no such token. */
    val subject: String = "",
    val version: String = "",
    val description: String = "",
    val publisher: String = "",
    val license: String = "",
    val icon: String = "",
    val capabilities: List<String> = emptyList(),
    val files: List<ResourceFileV3> = emptyList(),
    val dbs: List<ResourceDbV3> = emptyList(),
    val source: ResourceSourceV3 = ResourceSourceV3(),
    val installBytes: Long = 0,
    val health: ResourceHealthV3 = ResourceHealthV3(),
    /** `first_party` for a published module, `imported` for anything the user supplied. */
    val origin: String = "",
    /** Readable install folder; the stable [id] never depends on it. */
    val folderName: String = "",
) {
    val databasePaths: List<String>
        get() = files.filter { it.role == "db" || it.path.endsWith(".db") || it.path.endsWith(".sqlite") || it.path.endsWith(".sqlite3") }
            .map { it.path.removePrefix("files/") }

    fun toPackManifest(): PackManifest {
        val shaByPath = files.associate { it.path.removePrefix("files/") to it.sha256 }
        return PackManifest(
        schemaVersion = 2, // compatibility view for legacy code paths
        id = id,
        title = title.ifBlank { id },
        summary = description,
        source = vendor.ifBlank { source.builder },
        licence = license,
        version = version,
        generated = source.builtAt,
        installBytes = installBytes,
        entries = files.map { f ->
            PackEntryInfo(
                path = f.path.removePrefix("files/"),
                bytes = f.bytes,
                sha256 = f.sha256,
                method = f.method,
            )
        },
        tables = dbs.associate { db ->
            db.path.removePrefix("files/") to db.tables.map { (name, rows) -> PackTableInfo(name, rows.toLong()) }
        },
        type = type,
        vendor = vendor,
        family = family,
        subject = subject,
        origin = origin,
        folderName = folderName,
        dbMeta = dbs.associate { db ->
            val rel = db.path.removePrefix("files/")
            val own = listOf(db.family, db.subject).filter { it.isNotBlank() }.joinToString(" ")
            val sourceTitle = db.sourceTitle.ifBlank { own }.ifBlank { title }.ifBlank { displaySourceTitle(rel) }
            rel to PackContentMeta(
                family = db.family, subject = db.subject,
                sourceSha = db.sourceSha.ifBlank { shaByPath[rel].orEmpty() },
                sourceTitle = sourceTitle,
            )
        },
        capabilities = capabilities,
        healthWarnings = health.warnings.map { w ->
            listOfNotNull(w.kind.takeIf { it.isNotBlank() }, w.reason.takeIf { it.isNotBlank() }, w.path.takeIf { it.isNotBlank() }?.let { "path=$it" })
                .joinToString(": ")
        },
        )
    }
}

object ResourceV3Json {
    val format = Json { ignoreUnknownKeys = true; isLenient = true }
    const val SCHEMA = "medos.resource.v3"
    const val SCHEMA_VERSION = 3
}
