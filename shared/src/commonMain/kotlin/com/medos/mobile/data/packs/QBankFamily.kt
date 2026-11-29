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

/**
 * One shared ordering for every Q-Bank picker level: case-insensitive, with the original string as
 * a deterministic tie-break. Sorting only arranges rows; it never rewrites a displayed name.
 */
internal val alphaOrder: Comparator<String> = compareBy<String>({ it.lowercase() }, { it })

/** Banks in displayed-name order, with the stable bank id as tie-break. Pure. */
fun sortedBanks(banks: List<QuizBank>): List<QuizBank> = banks.sortedWith { a, b ->
    val byName = alphaOrder.compare(a.name, b.name)
    if (byName != 0) byName else a.id.compareTo(b.id)
}

/** First picker level: every non-blank family, deduplicated and alphabetically sorted. Pure. */
fun qbankFamilies(banks: List<QuizBank>): List<String> =
    banks.map { it.family }.filter { it.isNotBlank() }.distinct().sortedWith(alphaOrder)

/** Strip only a known database/archive extension; never rewrite the rest of a stored name. */
private fun artifactStem(raw: String): String? {
    val name = raw.trim().substringAfterLast('/').substringAfterLast('\\')
    return listOf(".sqlite3", ".sqlite", ".db", ".zip")
        .firstOrNull { name.endsWith(it, true) }
        ?.let { name.dropLast(it.length).trim() }
}

/** Labels that name the container, not a bank a person would look for. */
private val GENERIC_BANK_TITLES = setOf(
    "question bank", "question banks", "medical database", "medical databases",
    "database", "databases", "qbank", "qbanks", "other",
)

/** Install prefixes added by the importer; a prefixed stem still needs the readable-title fallback. */
private val INSTALL_PREFIXES = listOf("medos-", "incoming-", "qbanks-")

/** Display-safe source label: never a path, install-folder prefix or archive name. */
fun displaySourceTitle(raw: String): String {
    val stem = artifactStem(raw) ?: raw.trim().substringAfterLast('/').substringAfterLast('\\').trim()
    val unprefixed = when {
        stem.startsWith("medos-", true) -> stem.drop(6)
        stem.startsWith("incoming-", true) -> stem.drop(9)
        else -> stem
    }
    return unprefixed.trim().ifBlank { "Medical Database" }
}

/**
 * UI label for one bank. A raw database/archive filename is an artifact, not a useful title: prefer
 * a specific family/folder label already carried by the bank, otherwise drop only the extension.
 * The stored [QuizBank.name] and every identity field stay verbatim — this is display-only.
 */
fun displayBankTitle(bank: QuizBank): String {
    val raw = bank.name.trim()
    val stem = artifactStem(raw) ?: return raw
    // A bare artifact such as "NBME 1.db" is already a title a person chose: return its stem before
    // consulting family/source metadata. Prefixed or generic stems keep the readable-title fallback.
    val lower = stem.lowercase()
    if (INSTALL_PREFIXES.none { lower.startsWith(it) } && lower !in GENERIC_BANK_TITLES) return stem
    // The source/folder label names the database a person can recognise; the family is a coarser
    // fallback. Both are already carried by the bank, so neither is invented from the file name.
    val specific = listOf(bank.sourceTitle.let(::displaySourceTitle), bank.family)
        .map { it.trim() }
        .filter { it.isNotBlank() && it.lowercase() !in GENERIC_BANK_TITLES }
        .maxByOrNull { it.length }
    return specific ?: displaySourceTitle(raw)
}

/**
 * The source scope of a bank: its own source id, then its source title, then its pack id. Never the
 * install-folder name, vendor name, path token or origin. Two packs from one source share a scope;
 * distinct packs with no source metadata never merge.
 */
fun sourceScope(bank: QuizBank): String {
    val id = bank.sourceId.trim()
    if (id.isNotBlank()) return id
    val title = bank.sourceTitle.trim()
    if (title.isNotBlank()) return displaySourceTitle(title)
    return bank.packId.trim()
}

/** The source label used only to qualify an ambiguous title, never to rewrite a bank name. */
fun sourceQualifier(bank: QuizBank): String {
    val fromTitle = bank.sourceTitle.takeIf { it.isNotBlank() }?.let(::displaySourceTitle).orEmpty()
    if (fromTitle.isNotBlank()) return fromTitle
    val id = bank.sourceId.trim()
    if (id.isNotBlank()) return id
    return bank.packId.trim()
}

/** Add a source qualifier only when a title is duplicated across sources. Pure. */
fun qualifiedTitle(title: String, qualifier: String, ambiguous: Boolean): String =
    if (ambiguous && qualifier.isNotBlank()) "$title ($qualifier)" else title

/** Titles that appear under more than one source scope; the title itself is never changed. */
private fun ambiguousTitles(banks: List<QuizBank>, titleOf: (QuizBank) -> String): Set<String> {
    val scopes = HashMap<String, MutableSet<String>>()
    banks.forEach { bank ->
        val title = titleOf(bank)
        if (title.isNotBlank()) scopes.getOrPut(title) { HashSet() }.add(sourceScope(bank))
    }
    return scopes.filterValues { it.size > 1 }.keys
}

/** Bank labels for the picker: display names stay plain unless the same name exists in two sources. */
fun qualifiedBankTitles(banks: List<QuizBank>): Map<Int, String> {
    val ambiguous = ambiguousTitles(banks, ::displayBankTitle)
    return banks.associate { bank ->
        val title = displayBankTitle(bank)
        val qualifier = sourceQualifier(bank)
        // The qualifier is disambiguation, not a stamp: never append it twice when the source
        // label is already part of the title we are showing.
        val distinct = qualifier.isBlank() || !title.contains(qualifier, true)
        bank.id to qualifiedTitle(title, qualifier, title in ambiguous && distinct)
    }
}

/**
 * Whether a pull-to-refresh indicator should show: before the first load, during a Modules scan, or
 * while this screen's reload is in flight. Pure; the composable only paints the result.
 */
fun refreshing(loaded: Boolean, scanning: Boolean, inFlight: Boolean): Boolean =
    !loaded || scanning || inFlight

/**
 * Whether a pull may start a refresh. A second pull while loading/scanning/in-flight is ignored, so
 * one gesture never stacks two reloads. Pure.
 */
fun canStartRefresh(loaded: Boolean, scanning: Boolean, inFlight: Boolean): Boolean =
    loaded && !scanning && !inFlight

/**
 * One display row of the Q-Bank picker: a family shared by every installed bank that names it. Pure
 * so grouping can be checked without Compose.
 */
data class QBankGroup(
    val key: String,
    val family: String,
    val banks: List<QuizBank> = emptyList(),
    /** The family label as it came from the pack; source qualification belongs on bank titles. */
    val displayTitle: String = "",
)

/**
 * The banks a family row owns: every bank whose family matches, regardless of source, in display
 * order. Pure, so the second-level filter can be tested without Compose.
 */
fun banksForGroup(banks: List<QuizBank>, group: QBankGroup): List<QuizBank> {
    if (group.family.isBlank()) return emptyList()
    return sortedBanks(banks.filter { it.family == group.family })
}

/**
 * Build one card per family across all installed packs. Every bank in that family — from any source —
 * belongs to the card; duplicate bank names gain a source suffix only in the second-level titles via
 * [qualifiedBankTitles]. Cards and banks are alphabetically ordered; no stored label is rewritten.
 */
fun qbankGroups(banks: List<QuizBank>, onlyFamilies: Set<String>? = null): List<QBankGroup> {
    val eligible = banks.filter { bank ->
        bank.family.isNotBlank() && (onlyFamilies == null || bank.family in onlyFamilies)
    }
    return eligible.groupBy { it.family }
        .map { (family, inFamily) ->
            QBankGroup(
                key = "family:$family",
                family = family,
                banks = sortedBanks(inFamily),
                displayTitle = family,
            )
        }
        .sortedWith { a, b ->
            val byTitle = alphaOrder.compare(a.displayTitle, b.displayTitle)
            if (byTitle != 0) byTitle else alphaOrder.compare(a.family, b.family)
        }
}

/** Tappable family rows only: every row is a family with at least one real bank. Pure. */
fun visibleFamilyRows(groups: List<QBankGroup>): List<QBankGroup> =
    groups.filter { it.family.isNotBlank() && it.banks.isNotEmpty() }

/**
 * Resolve a remembered first-level selection against live rows. Accepts a canonical family name,
 * its `family:<family>` key, and the legacy `family:<scope>:<family>` key; a family that is no
 * longer installed resolves to null so the picker falls back to the family list. Pure.
 */
fun resolveFamilyGroup(groups: List<QBankGroup>, keyOrFamily: String?): QBankGroup? {
    val raw = keyOrFamily?.trim().orEmpty()
    if (raw.isBlank()) return null
    val rows = visibleFamilyRows(groups)
    rows.firstOrNull { it.family == raw || it.key == raw }?.let { return it }
    val token = raw.removePrefix("family:")
    rows.firstOrNull { it.family == token }?.let { return it }
    return rows.firstOrNull { token.endsWith(":${it.family}") }
}
