package com.medos.mobile.data.packs

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * Decides whether an installed pack came from a published first-party module.
 *
 * The decision is deliberately narrow: a ZIP SHA-256 or ZIP name that appears in the publisher's
 * `packs.json` / `main-modules-manifest.json`, or a canonical published id when no catalog is on
 * the device. Vendor names, licences, family ids and source metadata are never evidence — the same
 * NBME data can arrive in a user's own archive, and that archive is imported content.
 */
internal data class FirstPartyInfo(
    val title: String = "",
    val zipName: String = "",
)

private data class CatalogEntry(
    val sha: String,
    val id: String,
    val name: String,
    val title: String,
)

internal object FirstPartyCatalog {

    /** Published ids from tools/build_v3_packs.py; used only when no catalog file is available. */
    private val canonicalTitles = linkedMapOf(
        "qbank-amboss-step1" to "AMBOSS Step 1",
        "qbank-amboss-step2ck" to "AMBOSS Step 2 CK",
        "qbank-amboss-step3" to "AMBOSS Step 3",
        "qbank-amboss-abim" to "AMBOSS ABIM",
        "qbank-uworld-step1" to "UWorld Step 1",
        "qbank-uworld-step2" to "UWorld Step 2 CK",
        "qbank-uworld-step3" to "UWorld Step 3",
        "qbank-uworld-internal" to "UWorld Internal Medicine",
        "qbank-nbme" to "NBME Assessments",
        "qbank-mksap19" to "MKSAP 19",
        "qbank-mehlman-10" to "Mehlman 10",
        "qbank-mehlman-3" to "Mehlman 3",
        "qbank-mehlman-4" to "Mehlman 4",
        "qbank-mehlman-5" to "Mehlman 5",
        "qbank-mehlman-6" to "Mehlman 6",
        "qbank-mehlman-7" to "Mehlman 7",
        "qbank-mehlman-8" to "Mehlman 8",
        "qbank-boardvitals" to "BoardVitals",
        "lib-amboss" to "AMBOSS Library",
        "lib-uworld-step1" to "UWorld Step 1 Library",
        "ref-uptodate" to "UpToDate",
        "ref-uptodate-ddx" to "UpToDate DDX",
        "ref-uptodate-pathways" to "UpToDate Pathways",
        "ref-drugs" to "Drug Reference",
        "ref-sanford" to "Sanford Guide",
        "ref-lexi" to "Lexicomp Lexi",
        "ref-openfda" to "OpenFDA Labels",
        "ref-disease" to "Disease Reference",
        "ref-glossary" to "Glossary",
        "ref-concepts" to "Clinical Concepts",
        "idx-global-search" to "Global Search Index",
        "idx-firstaid" to "First Aid Index",
        "idx-book-chapters" to "Book Chapter Index",
        "idx-rxnorm" to "RxNorm",
        "tool-acls" to "ACLS Tools",
        "tool-ao" to "AO Surgery Reference",
        "tool-anatomy" to "3D Anatomy Models",
        "idx-umls-lite" to "UMLS Lite",
        "idx-umls" to "UMLS Full",
        "lib-books" to "Medical Books",
        // Published family ids. A legacy install keeps the id as its folder name and a fresh build
        // ships `<id>.zip`; matching either as an archive name identifies our own module without a
        // catalog file. The generic medos-data catch-all is deliberately excluded.
        "medos-amboss" to "AMBOSS",
        "medos-uworld" to "UWorld",
        "medos-uptodate" to "UpToDate",
        "medos-drugs" to "Drugs & Pharmacology",
        "medos-library" to "Library & Indexes",
        "medos-qbanks" to "Question Banks",
    )

    /** Mirrors the repository's blank-origin fallback: a published family id or official qbank id. */
    internal fun isPublishedId(id: String): Boolean {
        val value = id.trim()
        return ModuleFamily.entries.any { it != ModuleFamily.OTHER && it.id.equals(value, true) } ||
            value.startsWith("qbank-", true) || value.contains("-qbank", true)
    }

    /**
     * Classify an incoming ZIP. [sha] is the ZIP's own SHA-256; [id] is the manifest id when one is
     * already known. Returns null for anything the publisher's catalog does not claim.
     */
    fun classify(zip: File, sha: String, id: String, packsRoot: String?): FirstPartyInfo? =
        classifyIdentity(sha, id, zip.name, catalogFiles(zip, packsRoot))

    /** Classify an already installed folder during migration, where only its metadata survives. */
    fun classifyInstalled(sha: String, id: String, folderName: String, packsRoot: String): FirstPartyInfo? =
        classifyIdentity(sha, id, folderName, catalogFiles(null, packsRoot))

    private fun classifyIdentity(
        sha: String, @Suppress("UNUSED_PARAMETER") id: String, name: String, files: List<File>,
    ): FirstPartyInfo? {
        val entries = files.flatMap { readEntries(it) }
        val shaKey = sha.trim().lowercase()
        val nameKey = normalizedArchiveName(name)
        // Evidence is only the artifact itself: its ZIP hash, then its exact archive name. A
        // manifest id, vendor or licence can be copied into any user archive and proves nothing.
        val bySha = if (shaKey.isNotBlank()) entries.firstOrNull { it.sha.equals(shaKey, true) } else null
        if (bySha != null) return FirstPartyInfo(bySha.title, bySha.name)
        if (nameKey.isNotBlank()) {
            val byName = entries.firstOrNull { normalizedArchiveName(it.name) == nameKey }
            if (byName != null) return FirstPartyInfo(byName.title, byName.name)
            // No catalog on this device: the published archive names still identify our ZIPs.
            canonicalTitles[nameKey]?.let { return FirstPartyInfo(it, "$nameKey.zip") }
        }
        return null
    }

    /** Strip any path, case and the single `.zip` suffix; nothing else is normalised. */
    private fun normalizedArchiveName(raw: String): String =
        File(raw.trim()).name.lowercase().removeSuffix(".zip").trim()

    /** Read a readable folder name from a catalog match, a canonical title or the pack's own title. */
    fun folderTitle(info: FirstPartyInfo?, fallback: String, id: String): String =
        info?.title.orEmpty().ifBlank { fallback }.ifBlank { canonicalTitles[id.lowercase()].orEmpty() }
            .ifBlank { id }

    private fun catalogFiles(zip: File?, packsRoot: String?): List<File> {
        val dirs = LinkedHashSet<File>()
        fun addWithParents(start: File?, levels: Int) {
            var dir = start?.absoluteFile ?: return
            repeat(levels + 1) {
                dirs += dir
                dir = dir.parentFile ?: return
            }
        }
        addWithParents(zip?.parentFile, 4)
        packsRoot?.let { root ->
            val abs = File(root).absoluteFile
            addWithParents(abs, 2)
            dirs += File(abs, "modules")
            dirs += File(abs.parentFile ?: abs, "modules")
            dirs += File(abs.parentFile ?: abs, "MedOs/modules")
            dirs += File(System.getProperty("user.home", ""), "MedOs/modules")
        }
        return dirs.flatMap { dir -> listOf(File(dir, "packs.json"), File(dir, "main-modules-manifest.json")) }
            .filter { it.isFile }
            .distinctBy { it.absolutePath }
    }

    private fun readEntries(file: File): List<CatalogEntry> {
        val obj = runCatching { Json.parseToJsonElement(file.readText()) }.getOrNull() as? JsonObject
            ?: return emptyList()
        val out = ArrayList<CatalogEntry>()
        collect(obj, out)
        return out
    }

    private fun collect(element: JsonElement, out: MutableList<CatalogEntry>) {
        when (element) {
            is JsonObject -> {
                val sha = string(element, "sha256").ifBlank { string(element, "sha") }
                val id = string(element, "id")
                val name = listOf("zip", "path", "source", "file", "name")
                    .firstNotNullOfOrNull { key -> string(element, key).takeIf { it.isNotBlank() } }.orEmpty()
                val title = string(element, "title").ifBlank { string(element, "name") }
                if (sha.length >= 32 && (id.isNotBlank() || name.isNotBlank())) {
                    out += CatalogEntry(sha.lowercase(), id, name, title)
                }
                element.values.forEach { collect(it, out) }
            }
            is JsonArray -> element.forEach { collect(it, out) }
            else -> Unit
        }
    }

    private fun string(obj: JsonObject, key: String): String =
        runCatching { obj[key]?.jsonPrimitive?.content?.trim().orEmpty() }.getOrDefault("")
}
