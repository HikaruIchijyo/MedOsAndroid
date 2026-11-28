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

/*
 * Legacy lane helpers. Kept only until the snapshot paint that still consumes them is removed in
 * the next phase; no picker code reads them. Persistence (origin/external) is untouched.
 */
enum class QBankLane(val title: String) {
    CORE("Core Qbanks"),
    EXTERNAL("External Qbanks"),
}

fun qbankLane(packId: String): QBankLane {
    val id = packId.trim()
    val core = ModuleFamily.entries.any { it != ModuleFamily.OTHER && it.id.equals(id, true) } ||
        id.startsWith("qbank-", true) || id.contains("-qbank", true)
    return if (core) QBankLane.CORE else QBankLane.EXTERNAL
}

fun qbankLane(bank: QuizBank): QBankLane =
    if (bank.origin.equals("first_party", true)) QBankLane.CORE else QBankLane.EXTERNAL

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
)

/**
 * The banks a family row actually owns. A family row carries the same source scope its key encodes,
 * so tapping one source's "NBME" can never show another source's "NBME". Pure, so the picker's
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
 * Group banks for the flat, source-scoped picker. A source database id (or its title, then pack id
 * when metadata is thin) is the only scope; every source gets a header and its vendors beneath it.
 * Step headers appear only where the source's own text carries a Step token; no stored label is
 * rewritten. Every level is alphabetically ordered; every bank name stays verbatim.
 */
fun qbankGroups(banks: List<QuizBank>, onlyFamilies: Set<String>? = null): List<QBankGroup> {
    fun stepOf(text: String): String? = when {
        text.contains("step 1", true) -> "Step 1"
        text.contains("step 2", true) -> "Step 2 CK"
        text.contains("step 3", true) -> "Step 3"
        else -> null
    }
    val bySource = LinkedHashMap<String, LinkedHashMap<String, MutableList<QuizBank>>>()
    banks.forEach { bank ->
        val family = bank.family
        if (family.isBlank() || (onlyFamilies != null && family !in onlyFamilies)) return@forEach
        bySource.getOrPut(sourceScope(bank)) { linkedMapOf() }
            .getOrPut(family) { ArrayList() } += bank
    }
    fun labelFor(scope: String, families: LinkedHashMap<String, MutableList<QuizBank>>): String =
        displaySourceTitle(families.values.firstOrNull()?.firstOrNull()?.sourceTitle.orEmpty())
            .takeIf { it.isNotBlank() }
            ?: scope

    val sources = bySource.entries.sortedWith { a, b ->
        alphaThenKey(labelFor(a.key, a.value), labelFor(b.key, b.value), a.key, b.key)
    }
    val out = ArrayList<QBankGroup>()
    sources.forEach { (scope, families) ->
        out += QBankGroup(key = "source:$scope", sourceId = scope, sourceTitle = labelFor(scope, families))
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
            entries.sortedWith { a, b ->
                alphaThenKey(a.first, b.first, "family:$scope:${a.first}", "family:$scope:${b.first}")
            }.forEach { (family, inFamily) ->
                out += QBankGroup(
                    key = "family:$scope:$family", sourceId = scope,
                    family = family, banks = inFamily,
                )
            }
        }
        plain.sortedWith { a, b ->
            alphaThenKey(a.first, b.first, "family:$scope:${a.first}", "family:$scope:${b.first}")
        }.forEach { (family, inFamily) ->
            out += QBankGroup(
                key = "family:$scope:$family", sourceId = scope,
                family = family, banks = inFamily,
            )
        }
    }
    return out
}
