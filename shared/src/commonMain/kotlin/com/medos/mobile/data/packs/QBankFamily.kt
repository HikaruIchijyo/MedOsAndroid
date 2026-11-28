package com.medos.mobile.data.packs

import com.medos.mobile.data.QuizBank

/**
 * Pure, testable helpers for the first level of the Q-Bank picker (family → bank → subject).
 * No Compose, no disk I/O, no state writes. A brand-new family comes entirely from the installed
 * pack's own metadata/path; the hardcoded alias list below exists ONLY to keep the six shipped
 * vendor labels byte-for-byte unchanged.
 */

/** Canonical titles for the families the app already ships. New words never need an entry here. */
private fun shippedVendorTitle(text: String): String? = when {
    "amboss" in text -> "AMBOSS"
    "uworld" in text -> "UWorld"
    "nbme" in text -> "NBME"
    "mehlman" in text -> "Mehlman"
    "boardvitals" in text -> "BoardVitals"
    "mksap" in text -> "MKSAP"
    else -> null
}

/**
 * Data-first family title. A shipped vendor alias wins first so "Uworld" never replaces the legacy
 * "UWorld". Then the DB's own metadata family, then a family derived from the source path — both are
 * specific to this database. Only when neither yields a family do we fall back to the (generic)
 * pack-level family, then the pack's known id, then a neutral label; nothing is invented. This lets a
 * brand-new family arrive purely from its path even when its pack carries a generic family label.
 */
fun familyTitle(familyMeta: String, dbMetaFamily: String, path: String, packId: String): String {
    val evidence = "$path $dbMetaFamily $familyMeta".lowercase()
    shippedVendorTitle(evidence)?.let { return it }
    if (dbMetaFamily.isNotBlank()) return dbMetaFamily.trim()
    ModuleFamily.subjectTokens(path)?.let { return it.first }
    if (familyMeta.isNotBlank()) return familyMeta.trim()
    ModuleFamily.entries.firstOrNull { it.id.equals(packId, true) }?.let { return it.title }
    return ModuleFamily.OTHER.title
}

/** First picker level: every non-blank family, deduplicated and sorted. Pure and free of side effects. */
fun qbankFamilies(banks: List<QuizBank>): List<String> =
    banks.map { it.family }.filter { it.isNotBlank() }.distinct().sorted()

/**
 * The two lanes at the top of the Q-Bank picker. Assignment is by pack origin, never by rewriting
 * a stored vendor/family name: a bank from our own PC-data archive carries a known [ModuleFamily]
 * id (or an official `qbank-*` id), while a bank the user imported gets its own pack id. Nothing is
 * forced into either lane — a lane simply lists the real banks whose packs belong to it.
 */
enum class QBankLane(val title: String) {
    CORE("Core Qbanks"),
    EXTERNAL("External Qbanks"),
}

/**
 * The lane a bank belongs to, read only from the pack id it already carries.
 *
 * Core is our PC data: the fixed family packs plus the official independent qbank packs. The
 * generic "Medical Databases" catch-all (`medos-data`) and every other/third-party pack — e.g. an
 * "Example Medical Database" the user imported — stay in External, so the two sections never mix.
 */
fun qbankLane(packId: String): QBankLane {
    val id = packId.trim()
    val core = ModuleFamily.entries.any { it != ModuleFamily.OTHER && it.id.equals(id, true) } ||
        id.startsWith("qbank-", true) || id.contains("-qbank", true)
    return if (core) QBankLane.CORE else QBankLane.EXTERNAL
}

/**
 * Lane for a real bank, read only from its recorded origin. A known family id or vendor name says
 * nothing about where the data came from: an imported NBME archive may reuse `medos-qbanks`. The
 * pack-id rule remains only for callers that have no bank (legacy snapshots).
 */
fun qbankLane(bank: QuizBank): QBankLane =
    if (bank.origin.equals("first_party", true)) QBankLane.CORE else QBankLane.EXTERNAL

/** Display-safe source label: never a path, install-folder prefix or archive name. */
fun displaySourceTitle(raw: String): String {
    val name = raw.trim().substringAfterLast('/').substringAfterLast('\\')
    val stem = listOf(".sqlite3", ".sqlite", ".db", ".zip")
        .firstOrNull { name.endsWith(it, true) }
        ?.let { name.dropLast(it.length) } ?: name
    val unprefixed = when {
        stem.startsWith("medos-", true) -> stem.drop(6)
        stem.startsWith("incoming-", true) -> stem.drop(9)
        else -> stem
    }
    return unprefixed.trim().ifBlank { "Medical Database" }
}

/**
 * One display row of the Q-Bank picker: a lane header, an External source header, an optional Step
 * header, or a family with its real banks. Pure so grouping can be checked without Compose.
 */
data class QBankGroup(
    val key: String,
    val lane: QBankLane? = null,
    val laneTitle: String = "",
    val sourceId: String = "",
    val sourceTitle: String = "",
    val step: String = "",
    val family: String = "",
    val banks: List<QuizBank> = emptyList(),
)

/**
 * The banks a family row actually owns. A family row carries the same lane and source scope its key
 * encodes, so a Core "NBME" tap can never show an imported "NBME" bank (or vice versa). Core has no
 * source layer — all of its banks share the PC-data scope — while External is scoped to the source
 * database id. Pure, so the picker's filter can be tested without Compose.
 */
fun banksForGroup(banks: List<QuizBank>, group: QBankGroup): List<QuizBank> {
    if (group.family.isBlank()) return emptyList()
    return banks.filter { bank ->
        if (bank.family != group.family) return@filter false
        when (group.lane) {
            QBankLane.CORE -> Unit // sourceId is deliberately not part of the Core scope
            QBankLane.EXTERNAL, null ->
                if (group.sourceId.isNotBlank() && bank.sourceId.trim() != group.sourceId.trim()) {
                    return@filter false
                }
        }
        if (group.lane != null && qbankLane(bank) != group.lane) return@filter false
        true
    }
}

/**
 * Group banks for the picker. Core (our original PC data) goes straight to vendor families;
 * External is keyed by the source database id, never by the install folder or pack id, so several
 * packs from one source show as one group with their vendors beneath it. Step headers appear only
 * where the source's own text carries a Step token; no stored label is rewritten.
 */
fun qbankGroups(banks: List<QuizBank>, onlyFamilies: Set<String>? = null): List<QBankGroup> {
    fun stepOf(text: String): String? = when {
        text.contains("step 1", true) -> "Step 1"
        text.contains("step 2", true) -> "Step 2 CK"
        text.contains("step 3", true) -> "Step 3"
        else -> null
    }
    val byLane = linkedMapOf<QBankLane, LinkedHashMap<String, LinkedHashMap<String, MutableList<QuizBank>>>>()
    banks.forEach { bank ->
        val family = bank.family
        if (family.isBlank() || (onlyFamilies != null && family !in onlyFamilies)) return@forEach
        val lane = qbankLane(bank)
        // Never group by the install folder or pack id: only the source DB identity joins packs.
        val source = if (lane == QBankLane.CORE) "" else bank.sourceId.trim()
        byLane.getOrPut(lane) { linkedMapOf() }
            .getOrPut(source) { linkedMapOf() }
            .getOrPut(family) { ArrayList() } += bank
    }
    val out = ArrayList<QBankGroup>()
    QBankLane.entries.forEach { lane ->
        val sources = byLane[lane].orEmpty()
        if (sources.isEmpty()) return@forEach
        out += QBankGroup(key = "lane:${lane.name}", lane = lane, laneTitle = lane.title)
        sources.forEach { (sourceId, families) ->
            val label = displaySourceTitle(families.values.firstOrNull()?.firstOrNull()?.sourceTitle.orEmpty())
            if (lane == QBankLane.EXTERNAL) {
                out += QBankGroup(
                    key = "source:${lane.name}:$sourceId", sourceId = sourceId,
                    sourceTitle = label,
                )
            }
            // The family row must carry the whole scope its key encodes. Without lane/sourceId a
            // picked family falls back to the first bank with that name, merging Core and External.
            val prefix = if (sourceId.isBlank()) lane.name else "$lane.name:$sourceId"
            val steps = linkedMapOf<String, MutableList<Pair<String, List<QuizBank>>>>()
            val plain = ArrayList<Pair<String, List<QuizBank>>>()
            families.forEach { (family, inFamily) ->
                val step = stepOf(family) ?: inFamily.firstOrNull()?.name?.let(::stepOf)
                val entry = family to inFamily
                if (step == null) plain += entry else steps.getOrPut(step) { ArrayList() }.add(entry)
            }
            steps.forEach { (step, entries) ->
                out += QBankGroup(key = "step:$prefix:$step", step = step)
                entries.forEach { (family, inFamily) ->
                    out += QBankGroup(
                        key = "family:$prefix:$family", lane = lane, sourceId = sourceId,
                        family = family, banks = inFamily,
                    )
                }
            }
            plain.forEach { (family, inFamily) ->
                out += QBankGroup(
                    key = "family:$prefix:$family", lane = lane, sourceId = sourceId,
                    family = family, banks = inFamily,
                )
            }
        }
    }
    return out
}
