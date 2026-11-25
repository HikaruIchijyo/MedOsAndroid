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
 * Lane for a real bank: an imported pack is External even when the converter grouped it under a
 * known family id (e.g. an imported NBME archive stored as `medos-qbanks`). The pack-id rule is only
 * the fallback for callers that have no bank-level origin.
 */
fun qbankLane(bank: QuizBank): QBankLane =
    if (bank.external) QBankLane.EXTERNAL else qbankLane(bank.packId)
