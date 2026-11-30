package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SearchSourceRegistryTest {
    @Test
    fun global_index_alone_does_not_install_a_source() {
        val registry = SearchSourceRegistry(
            FakeArtifactProbe(existing = setOf("search/global_search.sqlite")),
        )

        assertFalse(registry.isAvailable(SearchSource.UTD))
        assertFalse(registry.isAvailable(SearchSource.AMBOSS))
    }

    @Test
    fun source_requires_every_artifact_group_needed_by_its_reader() {
        val indexOnly = SearchSourceRegistry(
            FakeArtifactProbe(existing = setOf("uptodate/unidex.en.sqlite")),
        )
        val complete = SearchSourceRegistry(
            FakeArtifactProbe(
                existing = setOf(
                    "uptodate/unidex.en.sqlite",
                    "uptodate/utdasset.sqlite",
                ),
            ),
        )

        assertFalse(indexOnly.isAvailable(SearchSource.UTD))
        assertTrue(complete.isAvailable(SearchSource.UTD))
    }

    @Test
    fun unavailable_book_is_not_available() {
        val registry = SearchSourceRegistry(
            FakeArtifactProbe(existing = setOf("search/global_search.sqlite")),
        )

        assertFalse(registry.isBookAvailable("missing.pdf"))
    }

    @Test
    fun book_result_requires_the_exact_indexed_pdf() {
        val registry = SearchSourceRegistry(
            FakeArtifactProbe(existing = setOf("library/books/Cardiology/present.pdf")),
        )

        assertTrue(registry.isBookAvailable("Cardiology/present.pdf"))
        assertFalse(registry.isBookAvailable("Cardiology/missing.pdf"))
        assertFalse(registry.isBookAvailable("../outside.pdf"))
    }

    @Test
    fun first_aid_requires_both_heading_index_and_pdf() {
        val indexOnly = SearchSourceRegistry(
            FakeArtifactProbe(existing = setOf("firstaid/firstaid_index.sqlite")),
        )
        val complete = SearchSourceRegistry(
            FakeArtifactProbe(
                existing = setOf(
                    "firstaid/firstaid_index.sqlite",
                    "library/books/USMLE/First Aid for the USMLE Step 1 2026.pdf",
                ),
            ),
        )

        assertFalse(indexOnly.isAvailable(SearchSource.FIRSTAID))
        assertTrue(complete.isAvailable(SearchSource.FIRSTAID))
    }

    @Test
    fun unknown_source_is_unroutable_instead_of_books() {
        assertNull(SearchSourceRegistry.sourceFromIndexKey("future_source"))
        assertTrue(SearchSourceRegistry.resolveIndexKey("future_source") is SourceResolution.Unknown)
    }

    @Test
    fun known_but_unsupported_sources_are_explicitly_unroutable() {
        val unsupported = setOf("sanford", "utdddx", "lexi", "anatomy")

        unsupported.forEach { key ->
            val resolution = SearchSourceRegistry.resolveIndexKey(key)
            assertTrue("$key should be explicit but unroutable", resolution is SourceResolution.Unroutable)
            assertNull(SearchSourceRegistry.sourceFromIndexKey(key))
        }
    }

    @Test
    fun retrieval_uses_only_registry_declared_keys_and_rejects_alias_or_unroutable_rows() {
        assertEquals(setOf("utd"), SearchSourceRegistry.indexKeysFor(SearchSource.UTD))
        assertTrue(SearchSourceRegistry.rowMapsTo("utd", SearchSource.UTD))
        assertFalse(SearchSourceRegistry.rowMapsTo("up_to_date", SearchSource.UTD))
        assertFalse(SearchSourceRegistry.rowMapsTo("library", SearchSource.BOOKS))
        assertFalse(SearchSourceRegistry.rowMapsTo("anatomy", SearchSource.BOOKS))
        assertFalse(SearchSourceRegistry.rowMapsTo("future_source", SearchSource.BOOKS))
    }

    @Test
    fun every_index_builder_source_has_a_registry_entry() {
        assertEquals(
            setOf(
                "firstaid", "amboss", "uworld", "utd", "sanford", "utdddx", "drugs",
                "qbank", "calc", "lexi", "books", "anatomy", "diseases",
            ),
            SearchSourceRegistry.entries.flatMap { it.indexKeys }.toSet(),
        )
    }

    @Test
    fun qbank_result_requires_its_own_bank_database() {
        val registry = SearchSourceRegistry(
            FakeArtifactProbe(existing = setOf("qbank/step1/uworldSTEP1-2026-march.db")),
        )

        assertTrue(registry.resultCapability("qbank", "step1:101").available)
        assertFalse(registry.resultCapability("qbank", "step2:202").available)
    }

    @Test
    fun named_qbank_does_not_borrow_the_default_step2_database() {
        val registry = SearchSourceRegistry(
            FakeArtifactProbe(existing = setOf("qbank/step2/uworldSTEP2-2026-march.db")),
        )

        assertFalse(registry.resultCapability("qbank", "amboss-step2:202").available)
    }

    @Test
    fun clinic_image_result_requires_the_exact_safe_indexed_image_file() {
        val registry = SearchSourceRegistry(
            FakeArtifactProbe(
                existing = setOf(
                    "cliniccons/cliniccons_disease_reference.sqlite",
                    "cliniccons/img/installed.jpg",
                    "cliniccons/legacy.png",
                ),
            ),
        )

        assertTrue(registry.resultCapability("diseases", "clinic-image:installed.jpg", "clinic_image").available)
        assertTrue(registry.resultCapability("diseases", "clinic-image:legacy.png", "clinic_image").available)
        assertFalse(registry.resultCapability("diseases", "clinic-image:missing.jpg", "clinic_image").available)
        assertFalse(registry.resultCapability("diseases", "clinic-image:../installed.jpg", "clinic_image").available)
        assertTrue(registry.resultCapability("diseases", "disease:asthma", "disease").available)
    }

    @Test
    fun imported_calculator_result_requires_its_subtype_artifact() {
        val registry = SearchSourceRegistry(
            FakeArtifactProbe(existing = setOf("lexi/calc/calc.sqlite")),
        )

        assertTrue(registry.resultCapability("calc", "lexi-calc:42").available)
        assertFalse(registry.resultCapability("calc", "mdcalc:42").available)
        assertTrue(registry.resultCapability("calc", "bmi").available)
    }

    @Test
    fun desktop_builtin_calculator_ids_normalize_to_registered_android_ids() {
        val aliases = mapOf(
            "creatinine" to "cockcroft",
            "meld-na" to "meld_na",
            "curb-65" to "curb65",
            "chads-vasc" to "cha2ds2vasc",
            "wells-dvt" to "wells_dvt",
        )

        aliases.forEach { (indexedId, expectedId) ->
            assertEquals(expectedId, CalculatorCatalogIds.normalize(indexedId))
            assertEquals(expectedId, SearchService.calculatorCatalogId(indexedId))
        }
        CalculatorRegistry.allCalculators.forEach { calculator ->
            assertEquals(calculator.id, CalculatorCatalogIds.normalize(calculator.id))
        }
    }

    @Test
    fun unknown_builtin_calculator_id_is_unavailable() {
        val registry = SearchSourceRegistry(FakeArtifactProbe(existing = emptySet()))

        assertFalse(registry.resultCapability("calc", "not-a-real-calculator").available)
        assertTrue(registry.resultCapability("calc", "creatinine").available)
    }

    @Test
    fun nested_mdcalc_id_uses_mdcalc_artifact_and_canonical_route_id() {
        val indexId = "lexi-calc:mdcalc_10514"
        val lexiOnly = SearchSourceRegistry(
            FakeArtifactProbe(existing = setOf("lexi/calc/calc.sqlite")),
        )
        val mdcalcInstalled = SearchSourceRegistry(
            FakeArtifactProbe(
                existing = setOf("calculators/mdcalc-live-catalog.compact.json"),
            ),
        )

        assertEquals("mdcalc_10514", CalculatorCatalogIds.normalize(indexId))
        assertEquals("mdcalc_10514", SearchService.calculatorCatalogId(indexId))
        assertFalse(lexiOnly.resultCapability("calc", indexId).available)
        assertTrue(mdcalcInstalled.resultCapability("calc", indexId).available)
    }

    @Test
    fun qbank_and_uworld_readers_reject_sqlite_extension() {
        val sqliteOnly = SearchSourceRegistry(
            FakeArtifactProbe(
                existing = setOf(
                    "qbank/step1/not-supported.sqlite",
                    "uworld-library/not-supported.sqlite",
                ),
            ),
        )
        val readerDatabases = SearchSourceRegistry(
            FakeArtifactProbe(
                existing = setOf(
                    "qbank/step1/questions.db",
                    "uworld-library/library.db",
                ),
            ),
        )

        assertFalse(sqliteOnly.isAvailable(SearchSource.QBANK))
        assertFalse(sqliteOnly.isAvailable(SearchSource.UWORLD_LIB))
        assertFalse(sqliteOnly.resultCapability("qbank", "step1:101").available)
        assertTrue(readerDatabases.isAvailable(SearchSource.QBANK))
        assertTrue(readerDatabases.isAvailable(SearchSource.UWORLD_LIB))
        assertTrue(readerDatabases.resultCapability("qbank", "step1:101").available)
    }

    @Test
    fun exact_artifact_probe_rejects_a_directory_with_the_expected_file_name() {
        val root = Files.createTempDirectory("medos-artifact-probe").toFile()
        try {
            File(root, "amboss/amboss-2025.db").mkdirs()
            val realFile = File(root, "drugs/drug_reference.sqlite")
            realFile.parentFile?.mkdirs()
            assertTrue(realFile.createNewFile())
            val probe = DeviceArtifactProbe(listOf(root))

            assertFalse(probe.exists("amboss/amboss-2025.db"))
            assertTrue(probe.exists("drugs/drug_reference.sqlite"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun search_pack_generation_tracks_exact_artifact_changes_with_the_same_source_set() {
        val root = Files.createTempDirectory("medos-search-pack-generation").toFile()
        try {
            val book = File(root, "library/books/Cardiology/present.pdf")
            book.parentFile?.mkdirs()
            book.writeBytes(byteArrayOf(1))
            assertTrue(book.setLastModified(1_000L))
            val sources = setOf(SearchSource.BOOKS)
            val probe = DeviceArtifactProbe(listOf(root))

            val original = probe.searchPackGeneration(sources)
            book.writeBytes(byteArrayOf(1, 2, 3))
            assertTrue(book.setLastModified(2_000L))
            val modified = probe.searchPackGeneration(sources)
            val addedBook = File(root, "library/books/Cardiology/new.pdf")
            addedBook.writeBytes(byteArrayOf(4))
            assertTrue(addedBook.setLastModified(3_000L))
            val added = probe.searchPackGeneration(sources)
            assertTrue(addedBook.delete())
            val removed = probe.searchPackGeneration(sources)

            assertTrue(original.cacheable)
            assertTrue(modified.cacheable)
            assertNotEquals(original.value, modified.value)
            assertNotEquals(modified.value, added.value)
            assertNotEquals(added.value, removed.value)
            assertEquals(modified.value, removed.value)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun incomplete_generation_bypasses_cache_when_a_later_root_artifact_changes() {
        val container = Files.createTempDirectory("medos-incomplete-generation").toFile()
        try {
            val oversizedRoot = File(container, "oversized").apply { mkdirs() }
            val laterRoot = File(container, "later").apply { mkdirs() }
            val irrelevantDirectory = File(oversizedRoot, "library/books").apply { mkdirs() }
            repeat(5) { index -> File(irrelevantDirectory, "irrelevant-$index.txt").writeText("x") }
            val laterBook = File(laterRoot, "library/books/later.pdf")
            laterBook.parentFile?.mkdirs()
            laterBook.writeBytes(byteArrayOf(1))
            assertTrue(laterBook.setLastModified(1_000L))
            val sources = setOf(SearchSource.BOOKS)
            val probe = DeviceArtifactProbe(
                roots = listOf(oversizedRoot, laterRoot),
                fingerprintNodeLimit = 4,
            )
            var loads = 0

            val before = probe.searchPackGeneration(sources)
            val first = loadForArtifactGeneration(
                generation = before,
                cachedLoad = { error("Incomplete generation must not use cache") },
                freshLoad = { loads += 1; listOf("before") },
            )
            laterBook.writeBytes(byteArrayOf(1, 2, 3))
            assertTrue(laterBook.setLastModified(2_000L))
            val after = probe.searchPackGeneration(sources)
            val second = loadForArtifactGeneration(
                generation = after,
                cachedLoad = { error("Incomplete generation must not use cache") },
                freshLoad = { loads += 1; listOf("after") },
            )

            assertFalse(before.cacheable)
            assertFalse(after.cacheable)
            assertEquals(listOf("before"), first)
            assertEquals(listOf("after"), second)
            assertEquals(2, loads)
        } finally {
            container.deleteRecursively()
        }
    }

    @Test
    fun complete_generation_preserves_case_sensitive_artifact_paths() {
        val upperRoot = Files.createTempDirectory("medos-upper-artifact").toFile()
        val lowerRoot = Files.createTempDirectory("medos-lower-artifact").toFile()
        try {
            val upper = File(upperRoot, "library/books/Drug.pdf")
            val lower = File(lowerRoot, "library/books/drug.pdf")
            listOf(upper, lower).forEach { artifact ->
                artifact.parentFile?.mkdirs()
                artifact.writeBytes(byteArrayOf(1, 2, 3))
                assertTrue(artifact.setLastModified(1_000L))
            }
            val sources = setOf(SearchSource.BOOKS)

            val upperGeneration = DeviceArtifactProbe(listOf(upperRoot)).searchPackGeneration(sources)
            val lowerGeneration = DeviceArtifactProbe(listOf(lowerRoot)).searchPackGeneration(sources)

            assertTrue(upperGeneration.cacheable)
            assertTrue(lowerGeneration.cacheable)
            assertNotEquals(upperGeneration.value, lowerGeneration.value)
        } finally {
            upperRoot.deleteRecursively()
            lowerRoot.deleteRecursively()
        }
    }

    @Test
    fun exact_artifact_generation_invalidates_correction_cache_without_source_change() {
        val cache = CorrectionLexiconCache()
        val sources = setOf(SearchSource.BOOKS)
        var loads = 0

        val original = SuggestionIndexFingerprint("same-index", sources, "book:1:1000")
        val changedArtifact = SuggestionIndexFingerprint("same-index", sources, "book:3:2000")

        cache.getOrLoad(original) { loads += 1; listOf("sepsis") }
        cache.getOrLoad(original) { loads += 1; listOf("unused") }
        cache.getOrLoad(changedArtifact) { loads += 1; listOf("shock") }

        assertEquals(2, loads)
    }

    @Test
    fun availability_exposes_only_routable_installed_sources() {
        val registry = SearchSourceRegistry(
            FakeArtifactProbe(
                existing = setOf(
                    "amboss/amboss-2025.db",
                    "sanfordguide/sanford.sqlite",
                    "uptodate ddx/utdddx.sqlite",
                ),
            ),
        )

        assertEquals(setOf(SearchSource.AMBOSS, SearchSource.CALC), registry.availableSources())
    }

    private class FakeArtifactProbe(existing: Set<String>) : ArtifactProbe {
        private val files = existing.map(::normalize).toSet()

        override fun exists(relativePath: String): Boolean = normalize(relativePath) in files

        override fun anyFile(
            relativeDirectory: String,
            maxDepth: Int,
            predicate: (String) -> Boolean,
        ): Boolean {
            val directory = normalize(relativeDirectory).trimEnd('/')
            return files.any { path ->
                val remainder = path.removePrefix("$directory/")
                path.startsWith("$directory/") &&
                    remainder.count { it == '/' } < maxDepth &&
                    predicate(path.substringAfterLast('/'))
            }
        }

        private fun normalize(path: String): String = path.replace('\\', '/').lowercase()
    }
}
