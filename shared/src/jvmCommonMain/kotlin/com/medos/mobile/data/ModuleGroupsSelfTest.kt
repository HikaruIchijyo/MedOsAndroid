package com.medos.mobile.data

import com.medos.mobile.data.packs.InstalledPack
import com.medos.mobile.data.packs.ModuleGroupKind
import com.medos.mobile.data.packs.PackPendingReason
import com.medos.mobile.data.packs.PackEntryInfo
import com.medos.mobile.data.packs.PackManifest
import com.medos.mobile.data.packs.PackTableInfo
import com.medos.mobile.data.packs.classify

/**
 * Pure, in-memory checks of the main-module classifier. No device, network, real medical data or
 * fixtures are used — every pack and DB below is synthetic. Registered as the 17th CI self-test.
 */
object ModuleGroupsSelfTest {

    private fun pack(
        id: String,
        title: String = id,
        type: String = "",
        capabilities: List<String> = emptyList(),
        family: String = "",
        subject: String = "",
        source: String = "",
        entries: List<String> = emptyList(),
        tables: Map<String, List<String>> = emptyMap(),
        bytes: Long = 1_000L,
    ): InstalledPack {
        val manifest = PackManifest(
            id = id, title = title, type = type, capabilities = capabilities,
            family = family, subject = subject, source = source,
            entries = entries.map { PackEntryInfo(path = it) },
            tables = tables.mapValues { (_, names) -> names.map { PackTableInfo(it) } },
            installBytes = bytes,
        )
        return InstalledPack(manifest = manifest, directory = "/none/$id", bytesOnDisk = bytes)
    }

    private fun db(
        packId: String = "db",
        relPath: String = "data/x.sqlite",
        vararg tables: String,
    ): GenericDbRef = GenericDbRef(
        packId = packId, packTitle = "$packId pack", relPath = relPath,
        bytes = 512L, tables = tables.map { PackTableInfo(it) },
    )

    fun run(): String {
        val out = StringBuilder()
        var checks = 0
        var failures = 0
        fun check(label: String, ok: Boolean, detail: String = "") {
            checks++
            out.appendLine("${if (ok) "PASS" else "FAIL"} $label${if (ok) "" else " — $detail"}")
            if (!ok) failures++
        }

        // ~39 mixed packs spanning every visible group, plus two search-only feeds.
        val mixed = ArrayList<InstalledPack>()
        repeat(8) { mixed += pack("medos-qbanks", title = "NBME form ${it + 1}", entries = listOf("data/qbank/form$it.sqlite"), tables = mapOf("form$it.sqlite" to listOf("Questions", "Answers"))) }
        repeat(7) { mixed += pack("medos-uptodate", title = "UpToDate asset $it", entries = listOf("data/utd/asset$it.sqlite"), tables = mapOf("asset$it.sqlite" to listOf("TOC", "Docs"))) }
        repeat(6) { mixed += pack("medos-drugs", title = "Drug reference $it", entries = listOf("data/drugs/d$it.sqlite")) }
        repeat(5) { mixed += pack("medos-library", title = "Library pack $it", entries = listOf("data/library/l$it.sqlite")) }
        repeat(5) { mixed += pack("tool-anatomy-$it", title = "3D model $it", type = "tool", entries = listOf("models/m$it.glb")) }
        repeat(4) { mixed += pack("misc-db-$it", title = "Misc data $it", entries = listOf("data/misc/r$it.sqlite")) }
        repeat(2) { mixed += pack("custom-$it", title = "Custom pack $it") }
        val searchPacks = listOf(
            pack("global-idx", title = "Global index", type = "search-index",
                entries = listOf("data/idx-global/global.sqlite"),
                tables = mapOf("global.sqlite" to listOf("entries", "entries_fts", "entries_fts_data", "entries_fts_idx"))),
            pack("search-feed", title = "Search feed", capabilities = listOf("index"),
                entries = listOf("data/searchindex/feed.sqlite")),
        )
        mixed += searchPacks
        val searchDb = db("global-idx", "data/idx-global/global.sqlite", "entries", "entries_fts", "entries_fts_data")
        val plainDb = db("misc-db", "data/misc/plain.sqlite", "Facts", "Notes")
        val mixedDbs = listOf(searchDb, plainDb)

        val titlesBefore = mixed.map { it.manifest.title }
        val index = classify(mixed, mixedDbs)

        // Group count and completeness (a–c of the plan's test list).
        check("~39 mixed packs yield 6 main modules", mixed.size == 39 && index.groups.size == 6,
            "${mixed.size} packs, ${index.groups.size} groups")
        check("all six expected groups are present",
            index.groups.map { it.kind }.toSet() == setOf(
                ModuleGroupKind.QUIZ_BANKS, ModuleGroupKind.LIBRARIES, ModuleGroupKind.DRUGS,
                ModuleGroupKind.TOOLS, ModuleGroupKind.REFERENCE, ModuleGroupKind.OTHER,
            ), index.groups.map { it.kind.title }.joinToString())
        check("mainModuleCount equals the visible group count", index.mainModuleCount == index.groups.size)
        check("search-only packs land in hidden", searchPacks.all { p -> index.hidden.flatMap { it.packs }.contains(p) })
        check("search-only packs are absent from visible tiles",
            index.groups.flatMap { it.packs }.none { it.id in setOf("global-idx", "search-feed") })
        check("search-only DB lands in hidden", index.hidden.flatMap { it.dbs }.contains(searchDb))
        check("search-only DB is absent from the visible Databases section",
            index.groups.flatMap { it.dbs }.none { it == searchDb })
        check("no pack is dropped", (index.groups + index.hidden).flatMap { it.packs }.toSet() == mixed.toSet())
        check("no DB is dropped", (index.groups + index.hidden).flatMap { it.dbs }.toSet() == mixedDbs.toSet())

        // Classification rules, first match wins.
        val searchableBank = pack("searchable-qbank", title = "Searchable bank", type = "search-index",
            capabilities = listOf("qbank"), entries = listOf("data/qbank/b.sqlite"))
        val withReader = classify(listOf(searchableBank), emptyList())
        check("reader capability beats the search token",
            withReader.hidden.isEmpty() && withReader.groups.singleOrNull()?.kind == ModuleGroupKind.QUIZ_BANKS)
        val ftsOnly = pack("fts-only", entries = listOf("data/x.sqlite"),
            tables = mapOf("x.sqlite" to listOf("entries", "entries_fts", "entries_fts_content")))
        check("table-only search index is hidden", classify(listOf(ftsOnly), emptyList()).hidden.singleOrNull()?.packs == listOf(ftsOnly))
        val pathIdx = pack("path-idx", entries = listOf("data/idx-global/global.sqlite"))
        check("entry-path search token is hidden", classify(listOf(pathIdx), emptyList()).hidden.singleOrNull()?.packs == listOf(pathIdx))
        val flashcards = pack("flashcards", capabilities = listOf("flashcards"))
        check("flashcard capability → Question Banks", classify(listOf(flashcards), emptyList()).groups.singleOrNull()?.kind == ModuleGroupKind.QUIZ_BANKS)
        val article = pack("article-pack", capabilities = listOf("article"))
        check("article capability → Libraries & Reading", classify(listOf(article), emptyList()).groups.singleOrNull()?.kind == ModuleGroupKind.LIBRARIES)
        val tocPack = pack("toc-pack", entries = listOf("data/t.sqlite"), tables = mapOf("t.sqlite" to listOf("TOC", "Docs")))
        check("TOC + Docs tables → Libraries & Reading", classify(listOf(tocPack), emptyList()).groups.singleOrNull()?.kind == ModuleGroupKind.LIBRARIES)
        check("DRUGS-family pack → Drugs",
            classify(listOf(pack("medos-drugs", title = "Drug reference")), emptyList()).groups.singleOrNull()?.kind == ModuleGroupKind.DRUGS)
        check("lexi-drugs type pack → Drugs",
            classify(listOf(pack("lexi-type", type = "lexi-drugs", entries = listOf("data/lexi/l.sqlite"))), emptyList())
                .groups.singleOrNull()?.kind == ModuleGroupKind.DRUGS)
        val mediaOnly = pack("media-only", entries = listOf("models/heart.glb", "models/heart.png"))
        check("no-DB media/model pack → Tools", classify(listOf(mediaOnly), emptyList()).groups.singleOrNull()?.kind == ModuleGroupKind.TOOLS)
        check("DB pack with no known token → Reference & Data",
            index.groups.first { it.kind == ModuleGroupKind.REFERENCE }.packs.any { it.id == "misc-db-0" })
        check("truly unclassified pack → Other modules",
            index.groups.first { it.kind == ModuleGroupKind.OTHER }.packs.any { it.id == "custom-0" })

        // OTHER appears only when populated; no fabricated module for empty input.
        check("OTHER appears only when something lands there",
            classify(listOf(pack("solo", title = "Solo")), emptyList()).groups.map { it.kind } == listOf(ModuleGroupKind.OTHER))
        val empty = classify(emptyList(), emptyList())
        check("empty snapshots produce no modules", empty.groups.isEmpty() && empty.hidden.isEmpty() && empty.mainModuleCount == 0)

        // Known vendor/family/subject strings survive grouping byte-for-byte.
        val vendor = pack("medos-data", title = "SampleVendor_Ethics", family = "SampleVendor", subject = "Ethics",
            entries = listOf("data/SampleVendor_Ethics/Ethics.sqlite"))
        val vendorMember = classify(listOf(vendor), emptyList()).groups.flatMap { it.packs }.single()
        // Fold the structured formatter check in here: fixed field order, no check-count change.
        val formatted = Diagnostics.format(
            Diagnostics.Phase.MODULE, "classify", target = vendor.id,
            kv = Diagnostics.sanitizeKv("groups" to index.groups.size),
        )
        check("vendor/family/subject titles unchanged",
            vendorMember.title == "SampleVendor_Ethics" && vendorMember.manifest.family == "SampleVendor" &&
                vendorMember.manifest.subject == "Ethics" && vendorMember.manifest.id == "medos-data" &&
                "phase=module" in formatted && "event=classify" in formatted &&
                "target=${vendor.id}" in formatted && "k=groups=${index.groups.size}" in formatted,
            formatted)

        // Data Integrity report: the 7 confirmed internal feeds must be hidden by evidence tokens,
        // never hardcoded zip names. idx-* paths and FTS/concept-graph tables carry the evidence.
        val internalFeedPacks = listOf(
            pack("idx-global-search", type = "search", entries = listOf("data/idx-global-search/g.sqlite")),
            pack("idx-book-chapters", type = "index", entries = listOf("data/idx-book-chapters/b.sqlite")),
            pack("idx-firstaid", entries = listOf("data/idx-firstaid/f.sqlite"),
                tables = mapOf("f.sqlite" to listOf("entries", "entries_fts"))),
            pack("idx-rxnorm", entries = listOf("data/idx-rxnorm/r.sqlite")),
            pack("idx-umls-lite", entries = listOf("data/idx-umls-lite/u.sqlite")),
            pack("idx-umls", entries = listOf("data/large/idx-umls/u.sqlite")),
        )
        val conceptFeedDb = db("ref-concepts", "data/ref-concepts/concepts.sqlite",
            "concept_links", "content_concepts", "entities")
        val reportIndex = classify(internalFeedPacks, listOf(conceptFeedDb))
        check("all confirmed idx- feed packs hidden",
            internalFeedPacks.all { it in reportIndex.hidden.flatMap { g -> g.packs } },
            reportIndex.hidden.flatMap { g -> g.packs }.map { it.id }.joinToString())
        check("concept-graph feed hidden by its tables",
            reportIndex.hidden.flatMap { g -> g.dbs }.contains(conceptFeedDb) && reportIndex.groups.isEmpty())

        // Generic DBs are routed by their own table/path evidence, not all dumped into Reference.
        val routedDbs = listOf(
            db("lexi-drugs", "data/lexi-drugs/lexi.sqlite", "document", "field"),
            db("sanford", "data/sanford/sanford.sqlite", "Drugs"),
            db("openfda", "data/openfda/labels.sqlite", "Drugs", "Labels"),
            db("drug-core", "data/drugs/core.sqlite", "drugs", "drug_dosing_rules"),
            db("qbank-db", "data/qbank/bank.sqlite", "Questions", "Answers"),
            db("library-db", "data/library/books.sqlite", "TOC", "Docs"),
            db("topics-db", "data/topics/topics.sqlite", "topic_asset"),
            db("tool-ao-db", "data/tool-ao/assets.sqlite", "Assets", "Models"),
            db("glossary-db", "data/glossary/glossary.sqlite", "glossary", "glossary_fts"),
            db("diseases-db", "data/cliniccons/diseases.sqlite", "diseases", "aliases", "disease_algorithms"),
            db("search-feed-db", "data/idx-global/search.sqlite", "entries", "entries_fts"),
            db("plain-db", "data/misc/plain.sqlite", "Facts", "Notes"),
        )
        val expectedDbKinds = mapOf(
            "lexi-drugs" to ModuleGroupKind.DRUGS,
            "sanford" to ModuleGroupKind.DRUGS,
            "openfda" to ModuleGroupKind.DRUGS,
            "drug-core" to ModuleGroupKind.DRUGS,
            "qbank-db" to ModuleGroupKind.QUIZ_BANKS,
            "library-db" to ModuleGroupKind.LIBRARIES,
            "topics-db" to ModuleGroupKind.LIBRARIES,
            "tool-ao-db" to ModuleGroupKind.TOOLS,
            "glossary-db" to ModuleGroupKind.GLOSSARY,
            "diseases-db" to ModuleGroupKind.REFERENCE,
            "search-feed-db" to ModuleGroupKind.SEARCH_FEEDS,
            "plain-db" to ModuleGroupKind.REFERENCE,
        )
        val routedIndex = classify(emptyList(), routedDbs)
        check("every synthetic DB lands in exactly one bucket",
            (routedIndex.groups + routedIndex.hidden).flatMap { it.dbs }.toSet() == routedDbs.toSet())
        routedDbs.forEach { d ->
            val expected = expectedDbKinds.getValue(d.packId)
            val actual = (routedIndex.groups + routedIndex.hidden).firstOrNull { d in it.dbs }?.kind
            check("DB ${d.packId} → ${expected.title}", actual == expected, "got ${actual?.title ?: "none"}")
        }

        // The four generic-DB-only user-facing references must stay visible with the right section.
        val visibleOnlyDbs = listOf(
            db("tool-ao", "data/tool-ao/assets.sqlite", "Assets", "Models"),
            db("ref-uptodate-ddx", "data/ref-uptodate-ddx/ddx.sqlite", "Ddx", "Nodes"),
            db("ref-sanford", "data/ref-sanford/sanford.sqlite", "Drugs"),
            db("ref-openfda", "data/ref-openfda/fda.sqlite", "Drugs", "Labels"),
        )
        val expectedVisibleKinds = mapOf(
            "tool-ao" to ModuleGroupKind.TOOLS,
            "ref-uptodate-ddx" to ModuleGroupKind.LIBRARIES,
            "ref-sanford" to ModuleGroupKind.DRUGS,
            "ref-openfda" to ModuleGroupKind.DRUGS,
        )
        val visibleIndex = classify(emptyList(), visibleOnlyDbs)
        check("4 generic-DB user-facing references stay visible",
            visibleOnlyDbs.all { it in visibleIndex.groups.flatMap { g -> g.dbs } } && visibleIndex.hidden.isEmpty(),
            visibleIndex.groups.flatMap { g -> g.dbs }.map { it.relPath }.joinToString())
        visibleOnlyDbs.forEach { d ->
            val expected = expectedVisibleKinds.getValue(d.packId)
            val actual = visibleIndex.groups.firstOrNull { d in it.dbs }?.kind
            check("generic DB ${d.packId} → ${expected.title}", actual == expected, "got ${actual?.title ?: "none"}")
        }

        // Broad search/index hints are a last resort: real reader evidence always wins, and only
        // definitive feed tables/paths hide a module. No module is dropped by the hint fix.
        val libraryIndex = pack("library-index", type = "index", capabilities = listOf("library"))
        check("index hint with library capability → Libraries",
            classify(listOf(libraryIndex), emptyList()).groups.singleOrNull()?.kind == ModuleGroupKind.LIBRARIES)
        val drugSearch = pack("medos-drugs", title = "Searchable drug reference", type = "search")
        check("search hint with DRUGS family → Drugs",
            classify(listOf(drugSearch), emptyList()).groups.singleOrNull()?.kind == ModuleGroupKind.DRUGS)
        val toolIndex = pack("tool-index", capabilities = listOf("tool", "index"))
        check("index hint with tool capability → Tools",
            classify(listOf(toolIndex), emptyList()).groups.singleOrNull()?.kind == ModuleGroupKind.TOOLS)
        val hintOnly = pack("hint-only", type = "search-index")
        check("broad hint with no reader evidence is a last-resort hidden feed",
            classify(listOf(hintOnly), emptyList()).hidden.singleOrNull()?.packs == listOf(hintOnly))
        val hintedDb = db("misc-hint", "data/misc/hints.sqlite", "Facts", "Notes")
            .copy(schemaKind = "search-index")
        val hintedIndex = classify(emptyList(), listOf(hintedDb))
        check("hint-only search-index DB stays visible",
            hintedIndex.hidden.isEmpty() && hintedIndex.groups.flatMap { it.dbs }.contains(hintedDb) &&
                hintedIndex.groups.firstOrNull { hintedDb in it.dbs }?.kind != ModuleGroupKind.SEARCH_FEEDS,
            hintedIndex.groups.map { it.kind.title }.joinToString())
        val bookFeed = pack("book-feed-with-capabilities", type = "library",
            capabilities = listOf("library", "search"),
            entries = listOf("data/idx-book-chapters/b.sqlite"))
        check("idx-book-chapters feed stays hidden despite library/search capabilities",
            classify(listOf(bookFeed), emptyList()).hidden.singleOrNull()?.packs == listOf(bookFeed))
        check("confirmed idx-* feeds and concept graph stay hidden",
            internalFeedPacks.all { it in reportIndex.hidden.flatMap { g -> g.packs } } &&
                reportIndex.hidden.flatMap { g -> g.dbs }.contains(conceptFeedDb))
        val hintFixInputs = listOf(libraryIndex, drugSearch, toolIndex, hintOnly, bookFeed)
        val hintFixIndex = classify(hintFixInputs, listOf(hintedDb))
        check("no pack or DB dropped by the hint fixes",
            (hintFixIndex.groups + hintFixIndex.hidden).flatMap { it.packs }.toSet() == hintFixInputs.toSet() &&
                (hintFixIndex.groups + hintFixIndex.hidden).flatMap { it.dbs }.toSet() == setOf(hintedDb))

        // Deterministic and side-effect free. The pending taxonomy stays verbatim: the ghost fix
        // changes only when a reason is emitted, never the eight PENDING_* codes themselves.
        val pendingCodes = setOf(
            "PENDING_NEW_PACK", "PENDING_NEW_DATABASE", "PENDING_VERSION_CHANGED",
            "PENDING_BYTES_CHANGED", "PENDING_UNKNOWN_ZIP", "PENDING_CONTAINER_NEW",
            "PENDING_UNPARSEABLE_MANIFEST", "PENDING_OTHER",
        )
        check("classify is deterministic",
            classify(mixed, mixedDbs) == index &&
                PackPendingReason.values().map { it.code }.toSet() == pendingCodes &&
                PackPendingReason.values().size == pendingCodes.size)
        check("classify is deterministic for routed DBs", classify(emptyList(), routedDbs) == routedIndex)
        check("classify does not mutate its inputs",
            mixed.map { it.manifest.title } == titlesBefore && mixedDbs.size == 2 && routedDbs.size == 12)

        val header = if (failures == 0) "ModuleGroups OK · $checks checks"
        else "ModuleGroups FAILED · $failures of $checks checks"
        return "$header\n$out"
    }
}
