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

private fun alphaThenKey(a: String, b: String, aKey: String, bKey: String): Int {
    val byText = alphaOrder.compare(a, b)
    return if (byText != 0) byText else alphaOrder.compare(aKey, bKey)
}

/** Banks in displayed-name order, with the stable bank id as tie-break. Pure. */
fun sortedBanks(banks: List<QuizBank>): List<QuizBank> = banks.sortedWith { a, b ->
    val byName = alphaOrder.compare(a.name, b.name)
    if (byName != 0) byName else a.id.compareTo(b.id)
}

/** First picker level: every non-blank family, deduplicated and alphabetically sorted. Pure. */
fun qbankFamilies(banks: List<QuizBank>): List<String> =
    banks.map { it.family }.filter { it.isNotBlank() }.distinct().sortedWith(alphaOrder)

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

/** Bank labels for the picker: raw names stay plain unless the same name exists in two sources. */
fun qualifiedBankTitles(banks: List<QuizBank>): Map<Int, String> {
    val ambiguous = ambiguousTitles(banks) { it.name }
    return banks.associate { it.id to qualifiedTitle(it.name, sourceQualifier(it), it.name in ambiguous) }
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
 * One display row of the Q-Bank picker: a source header, an optional Step header, or a family with
 * its real banks. Pure so grouping can be checked without Compose.
 */
data class QBankGroup(
    val key: String,
    val sourceId: String = "",
    val sourceTitle: String = "",
    val step: String = "",
    val family: String = "",
    val banks: List<QuizBank> = emptyList(),
    /** Family label after source disambiguation; blank on source/step headers. */
    val displayTitle: String = "",
)

/**
 * The banks a family row actually owns. A family row carries the same source scope its key encodes,
 * so tapping one source's family row can never show another source's banks. Pure, so the picker's
 * filter can be tested without Compose.
 */
fun banksForGroup(banks: List<QuizBank>, group: QBankGroup): List<QuizBank> {
    if (group.family.isBlank()) return emptyList()
    val scope = group.sourceId.trim()
    return sortedBanks(banks.filter { bank ->
        bank.family == group.family && (scope.isBlank() || sourceScope(bank) == scope)
    })
}

/**
 * Build source-scoped groups for the flat family-card picker. A source database id (or its title,
 * then pack id when metadata is thin) is the only scope. Source and Step entries are internal
 * grouping only: visibleFamilyRows() returns just the family cards, so no header or vendor row is
 * rendered. Step tokens are read from the source's own text; no stored label is rewritten. Cards
 * and bank names are alphabetically ordered; bank names stay verbatim.
 */
fun qbankGroups(banks: List<QuizBank>, onlyFamilies: Set<String>? = null): List<QBankGroup> {
    fun stepOf(text: String): String? = when {
        text.contains("step 1", true) -> "Step 1"
        text.contains("step 2", true) -> "Step 2 CK"
        text.contains("step 3", true) -> "Step 3"
        else -> null
    }
    val eligible = banks.filter { bank ->
        bank.family.isNotBlank() && (onlyFamilies == null || bank.family in onlyFamilies)
    }
    val ambiguousFamilies = ambiguousTitles(eligible) { it.family }
    fun familyDisplay(family: String, inFamily: List<QuizBank>): String =
        qualifiedTitle(
            family,
            inFamily.firstOrNull()?.let(::sourceQualifier).orEmpty(),
            family in ambiguousFamilies,
        )

    val bySource = LinkedHashMap<String, LinkedHashMap<String, MutableList<QuizBank>>>()
    eligible.forEach { bank ->
        val family = bank.family
        bySource.getOrPut(sourceScope(bank)) { linkedMapOf() }
            .getOrPut(family) { ArrayList() } += bank
    }
    fun labelFor(scope: String, families: LinkedHashMap<String, MutableList<QuizBank>>): String {
        val raw = families.values.firstOrNull()?.firstOrNull()?.sourceTitle.orEmpty()
        return if (raw.isBlank()) scope
        else displaySourceTitle(raw).takeIf { it.isNotBlank() } ?: scope
    }

    val sources = bySource.entries.sortedWith { a, b ->
        alphaThenKey(labelFor(a.key, a.value), labelFor(b.key, b.value), a.key, b.key)
    }
    val out = ArrayList<QBankGroup>()
    sources.forEach { (scope, families) ->
        out += QBankGroup(key = "source:$scope", sourceId = scope, sourceTitle = labelFor(scope, families))
        fun emitFamilies(entries: List<Pair<String, List<QuizBank>>>) {
            entries.sortedWith { a, b ->
                alphaThenKey(
                    familyDisplay(a.first, a.second), familyDisplay(b.first, b.second),
                    "family:$scope:${a.first}", "family:$scope:${b.first}",
                )
            }.forEach { (family, inFamily) ->
                out += QBankGroup(
                    key = "family:$scope:$family", sourceId = scope,
                    family = family, banks = inFamily,
                    displayTitle = familyDisplay(family, inFamily),
                )
            }
        }
        val steps = LinkedHashMap<String, MutableList<Pair<String, List<QuizBank>>>>()
        val plain = ArrayList<Pair<String, List<QuizBank>>>()
        families.forEach { (family, inFamily) ->
            val step = stepOf(family) ?: inFamily.firstOrNull()?.name?.let(::stepOf)
            val entry = family to sortedBanks(inFamily)
            if (step == null) plain += entry else steps.getOrPut(step) { ArrayList() }.add(entry)
        }
        steps.entries.sortedWith { a, b ->
            alphaThenKey(a.key, b.key, "step:$scope:${a.key}", "step:$scope:${b.key}")
        }.forEach { (step, entries) ->
            out += QBankGroup(key = "step:$scope:$step", sourceId = scope, step = step)
            emitFamilies(entries)
        }
        emitFamilies(plain)
    }
    return out
}

/** Tappable family rows only: source and step headings are labels, not picker rows. Pure. */
fun visibleFamilyRows(groups: List<QBankGroup>): List<QBankGroup> =
    groups.filter { it.family.isNotBlank() }
