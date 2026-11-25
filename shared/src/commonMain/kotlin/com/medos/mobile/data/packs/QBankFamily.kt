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
 * a stored vendor/family name: the app's own PC-archive packs carry the fixed [ModuleFamily] ids,
 * while a bank a user imported from a third-party zip gets its own id.
 */
enum class QBankLane(val title: String) {
    CORE("Core Qbanks"),
    EXTERNAL("External Qbanks"),
}

/** The lane a bank belongs to, read only from the pack id it already carries. */
fun qbankLane(packId: String): QBankLane =
    if (ModuleFamily.entries.any { it.id.equals(packId.trim(), true) }) QBankLane.CORE
    else QBankLane.EXTERNAL
