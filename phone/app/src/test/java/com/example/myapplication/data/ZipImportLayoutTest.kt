package com.example.myapplication.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZipImportLayoutTest {
    private val nestedError =
        "Zip is nested more than one folder deep; unzip so `data/` or `local-databases/` is at the top."

    @Test
    fun layout_a_keeps_data_paths_and_reports_only_carried_groups() {
        val result = ZipImportLayouts.classify(
            listOf(
                "data/search/global.sqlite",
                "data/calculators/catalog.json",
                "data/search/",
                "__MACOSX/data/search/junk.db",
                ".DS_Store",
                "data/search/.DS_Store",
            )
        )

        assertNull(result.error)
        assertEquals(ZipImportLayoutKind.MEDOS_GROUPS, result.kind)
        assertEquals(setOf("search", "calculators"), result.groups)
        assertTrue(result.packIds.isEmpty())
        assertEquals(
            mapOf(
                "data/search/global.sqlite" to "data/search/global.sqlite",
                "data/calculators/catalog.json" to "data/calculators/catalog.json",
            ),
            result.mappings,
        )
    }

    @Test
    fun layout_b_maps_both_pack_prefixes_and_merges_casing_variants() {
        val result = ZipImportLayouts.classify(
            listOf(
                "local-databases/Foo/one.db",
                "LOCAL-DATABASES/foo/media/page.html",
                "data/local-databases/FOO/two.sqlite",
                "local-databases/foo/",
            )
        )

        assertNull(result.error)
        assertEquals(ZipImportLayoutKind.MINGMING_PACKS, result.kind)
        assertEquals(setOf("foo"), result.packIds)
        assertTrue(result.groups.isEmpty())
        assertEquals(
            mapOf(
                "local-databases/Foo/one.db" to "data/local-databases/foo/one.db",
                "LOCAL-DATABASES/foo/media/page.html" to "data/local-databases/foo/media/page.html",
                "data/local-databases/FOO/two.sqlite" to "data/local-databases/foo/two.sqlite",
            ),
            result.mappings,
        )
    }

    @Test
    fun layout_c_prefers_a_valid_manifest_resource_id() {
        val manifest = """
            {"manifestVersion":1,"resourceId":"Step-2_CK","type":"qbank","adapter":"qbank","primaryDb":"bank.db"}
        """.trimIndent()
        val result = ZipImportLayouts.classify(
            listOf("manifest.json", "bank.db", "media/page.html", "icon.png"),
            manifest,
        )

        assertNull(result.error)
        assertEquals(ZipImportLayoutKind.MINGMING_ROOT_PACK, result.kind)
        assertEquals(setOf("step2ck"), result.packIds)
        assertEquals(
            mapOf(
                "manifest.json" to "data/local-databases/step2ck/manifest.json",
                "bank.db" to "data/local-databases/step2ck/bank.db",
                "media/page.html" to "data/local-databases/step2ck/media/page.html",
                "icon.png" to "data/local-databases/step2ck/icon.png",
            ),
            result.mappings,
        )
    }

    @Test
    fun layout_c_falls_back_to_the_primary_database_stem() {
        val result = ZipImportLayouts.classify(listOf("notes.sqlite3", "icon.png"))

        assertNull(result.error)
        assertEquals(ZipImportLayoutKind.MINGMING_ROOT_PACK, result.kind)
        assertEquals(setOf("notes"), result.packIds)
        assertEquals("data/local-databases/notes/icon.png", result.mappings["icon.png"])
    }

    @Test
    fun layout_c_ignores_a_manifest_resource_id_that_is_not_valid() {
        val manifest = """{"manifestVersion":2,"resourceId":"step2ck","primaryDb":"bank.db"}"""
        val result = ZipImportLayouts.classify(listOf("bank.db"), manifest)

        assertNull(result.error)
        assertEquals(setOf("bank"), result.packIds)
    }

    @Test
    fun directory_entries_are_not_treated_as_files() {
        val result = ZipImportLayouts.classify(
            listOf(
                "data/",
                "data/local-databases/",
                "data/local-databases/foo/",
                "data/local-databases/foo/bank.db",
            )
        )

        assertNull(result.error)
        assertEquals(ZipImportLayoutKind.MINGMING_PACKS, result.kind)
        assertEquals(setOf("foo"), result.packIds)
        assertTrue(result.groups.isEmpty())
        assertEquals(
            mapOf("data/local-databases/foo/bank.db" to "data/local-databases/foo/bank.db"),
            result.mappings,
        )
    }

    @Test
    fun bare_pack_root_entry_is_root_junk_and_does_not_crash() {
        val alone = ZipImportLayouts.classify(listOf("local-databases"))
        val besideData = ZipImportLayouts.classify(
            listOf("data/search/global.sqlite", "local-databases")
        )

        assertNotNull(alone.error)
        assertNull(alone.kind)
        assertNull(besideData.error)
        assertEquals(ZipImportLayoutKind.MEDOS_GROUPS, besideData.kind)
        assertEquals(
            mapOf("data/search/global.sqlite" to "data/search/global.sqlite"),
            besideData.mappings,
        )
    }

    @Test
    fun single_wrapping_folder_is_unwrapped_and_its_manifest_is_used() {
        val manifest = """{"manifestVersion":"1","resourceId":"Step-2_CK","primaryDb":"bank.db"}"""
        val result = ZipImportLayouts.classify(
            listOf(
                "WeirdRoot/manifest.json",
                "WeirdRoot/bank.db",
                "WeirdRoot/media/page.html",
            ),
            mapOf("weirdroot/manifest.json" to manifest),
        )

        assertNull(result.error)
        assertEquals(ZipImportLayoutKind.MINGMING_ROOT_PACK, result.kind)
        assertEquals(setOf("step2ck"), result.packIds)
        assertEquals(
            mapOf(
                "WeirdRoot/manifest.json" to "data/local-databases/step2ck/manifest.json",
                "WeirdRoot/bank.db" to "data/local-databases/step2ck/bank.db",
                "WeirdRoot/media/page.html" to "data/local-databases/step2ck/media/page.html",
            ),
            result.mappings,
        )
    }

    @Test
    fun nested_local_databases_below_one_wrapper_is_rejected_even_with_a_root_manifest() {
        val manifest = """{"manifestVersion":"1","resourceId":"Step-2_CK","primaryDb":"step2ck.db"}"""
        val result = ZipImportLayouts.classify(
            listOf(
                "Outer/manifest.json",
                "Outer/Inner/local-databases/step2ck/step2ck.db",
                "Outer/Inner/local-databases/step2ck/manifest.json",
            ),
            mapOf(
                "outer/manifest.json" to manifest,
                "outer/inner/local-databases/step2ck/manifest.json" to manifest,
            ),
        )

        assertEquals(nestedError, result.error)
        assertNull(result.kind)
        assertTrue(result.mappings.isEmpty())
        assertTrue(result.packIds.isEmpty())
    }

    @Test
    fun nested_data_tree_below_one_wrapper_is_rejected_even_with_a_root_manifest() {
        val manifest = """{"manifestVersion":1,"resourceId":"bundle","primaryDb":"x.db"}"""
        val result = ZipImportLayouts.classify(
            listOf(
                "Outer/manifest.json",
                "Outer/Inner/data/search/global.sqlite",
                "Outer/Inner/data/calculators/catalog.json",
            ),
            mapOf("outer/manifest.json" to manifest),
        )

        assertEquals(nestedError, result.error)
        assertNull(result.kind)
        assertTrue(result.mappings.isEmpty())
        assertTrue(result.groups.isEmpty())
    }

    @Test
    fun multiple_unrelated_wrapped_roots_with_databases_are_rejected() {
        val manifest = """{"manifestVersion":1,"resourceId":"bundle","primaryDb":"x.db"}"""
        val result = ZipImportLayouts.classify(
            listOf("Outer/manifest.json", "Outer/A/x.db", "Outer/B/y.db"),
            mapOf("outer/manifest.json" to manifest),
        )

        assertEquals(nestedError, result.error)
        assertNull(result.kind)
        assertTrue(result.mappings.isEmpty())
        assertTrue(result.packIds.isEmpty())
    }

    @Test
    fun data_bundle_with_data_prefixed_packs_is_supported() {
        val result = ZipImportLayouts.classify(
            listOf(
                "data/search/global.sqlite",
                "data/calculators/catalog.json",
                "data/local-databases/foo/manifest.json",
                "data/local-databases/foo/bank.db",
            )
        )

        assertNull(result.error)
        assertEquals(ZipImportLayoutKind.MEDOS_GROUPS, result.kind)
        assertEquals(setOf("search", "calculators"), result.groups)
        assertEquals(setOf("foo"), result.packIds)
        assertEquals(
            mapOf(
                "data/search/global.sqlite" to "data/search/global.sqlite",
                "data/calculators/catalog.json" to "data/calculators/catalog.json",
                "data/local-databases/foo/manifest.json" to "data/local-databases/foo/manifest.json",
                "data/local-databases/foo/bank.db" to "data/local-databases/foo/bank.db",
            ),
            result.mappings,
        )
    }

    @Test
    fun a_bare_root_pack_tree_alongside_a_data_tree_is_rejected() {
        val result = ZipImportLayouts.classify(
            listOf("data/search/global.sqlite", "local-databases/pack/bank.db")
        )

        assertNotNull(result.error)
        assertTrue(result.error!!.contains("Mixed", ignoreCase = true))
        assertNull(result.kind)
        assertTrue(result.mappings.isEmpty())
    }

    @Test
    fun hostile_paths_are_ignored_instead_of_mapped() {
        val result = ZipImportLayouts.classify(
            listOf(
                "../escape.db",
                "/absolute.db",
                "C:/windows.db",
                "data/search/../../escape.db",
                "data/group/ok.db",
            )
        )

        assertNull(result.error)
        assertEquals(ZipImportLayoutKind.MEDOS_GROUPS, result.kind)
        assertEquals(setOf("group"), result.groups)
        assertEquals(mapOf("data/group/ok.db" to "data/group/ok.db"), result.mappings)
    }

    @Test
    fun packs_without_a_database_are_rejected() {
        val pack = ZipImportLayouts.classify(
            listOf("local-databases/pack/manifest.json", "local-databases/pack/media/page.html")
        )
        val root = ZipImportLayouts.classify(listOf("manifest.json", "media/page.html"))

        assertNotNull(pack.error)
        assertTrue(pack.error!!.contains("database", ignoreCase = true))
        assertNotNull(root.error)
        assertTrue(root.error!!.contains("database", ignoreCase = true))
    }

    @Test
    fun distinct_raw_folder_names_that_share_a_canonical_id_are_rejected() {
        val result = ZipImportLayouts.classify(
            listOf("local-databases/foo-bar/one.db", "local-databases/foo_bar/two.db")
        )

        assertNotNull(result.error)
        assertTrue(result.error!!.contains("Ambiguous", ignoreCase = true))
        assertNull(result.kind)
    }

    @Test
    fun windows_backslash_root_pack_is_recognised_with_its_manifest_id() {
        // Zips written on Windows store one entry name such as `FCPS_Ethics\Ethics.db`, with no
        // real directory entries at all. `\` is a separator here and nothing else.
        val manifest = """
            {"manifestVersion":1,"resourceId":"FCPS_Ethics","displayName":"FCPS Ethics",
             "type":"qbank","adapter":"qbank","primaryDb":"Ethics.db","icon":"icon.png"}
        """.trimIndent()
        val result = ZipImportLayouts.classify(
            listOf(
                "FCPS_Ethics\\Ethics.db",
                "FCPS_Ethics\\manifest.json",
                "FCPS_Ethics\\icon.png",
                "FCPS_Ethics\\logo.png",
            ),
            // The importer keys manifests by the raw entry name it read.
            mapOf("fcps_ethics\\manifest.json" to manifest),
        )

        assertNull(result.error)
        assertEquals(ZipImportLayoutKind.MINGMING_ROOT_PACK, result.kind)
        assertEquals(setOf("fcpsethics"), result.packIds)
        assertEquals(
            mapOf(
                "FCPS_Ethics\\Ethics.db" to "data/local-databases/fcpsethics/Ethics.db",
                "FCPS_Ethics\\manifest.json" to "data/local-databases/fcpsethics/manifest.json",
                "FCPS_Ethics\\icon.png" to "data/local-databases/fcpsethics/icon.png",
                "FCPS_Ethics\\logo.png" to "data/local-databases/fcpsethics/logo.png",
            ),
            result.mappings,
        )
    }

    @Test
    fun windows_backslash_local_databases_tree_maps_to_the_normalised_target() {
        val result = ZipImportLayouts.classify(
            listOf(
                "data\\local-databases/foo\\bank.db",
                "local-databases\\Baz\\note.sqlite",
            )
        )

        assertNull(result.error)
        assertEquals(ZipImportLayoutKind.MINGMING_PACKS, result.kind)
        assertEquals(setOf("foo", "baz"), result.packIds)
        assertEquals(
            mapOf(
                "data\\local-databases/foo\\bank.db" to "data/local-databases/foo/bank.db",
                "local-databases\\Baz\\note.sqlite" to "data/local-databases/baz/note.sqlite",
            ),
            result.mappings,
        )
    }

    @Test
    fun backslash_traversal_and_drive_letters_are_ignored_instead_of_mapped() {
        val result = ZipImportLayouts.classify(
            listOf(
                "..\\..\\escape.db",
                "C:\\windows.db",
                "\\absolute.db",
                "data\\group\\ok.db",
            )
        )

        assertNull(result.error)
        assertEquals(ZipImportLayoutKind.MEDOS_GROUPS, result.kind)
        assertEquals(setOf("group"), result.groups)
        assertEquals(mapOf("data\\group\\ok.db" to "data/group/ok.db"), result.mappings)
    }

    @Test
    fun trailing_backslash_marks_a_directory_entry() {
        val result = ZipImportLayouts.classify(
            listOf("FCPS_Ethics\\", "FCPS_Ethics\\Ethics.db")
        )

        assertNull(result.error)
        assertEquals(ZipImportLayoutKind.MINGMING_ROOT_PACK, result.kind)
        assertEquals(setOf("ethics"), result.packIds)
        assertEquals(mapOf("FCPS_Ethics\\Ethics.db" to "data/local-databases/ethics/Ethics.db"), result.mappings)
    }

    @Test
    fun manifest_entries_are_detected_and_keyed_across_separators() {
        assertEquals("manifest.json", ZipImportLayouts.manifestKey("manifest.json"))
        assertEquals("fcps_ethics/manifest.json", ZipImportLayouts.manifestKey("FCPS_Ethics\\MANIFEST.JSON"))
        assertEquals("data/foo/manifest.json", ZipImportLayouts.manifestKey("data\\foo/manifest.json"))
        assertNull(ZipImportLayouts.manifestKey("FCPS_Ethics\\Ethics.db"))
        assertNull(ZipImportLayouts.manifestKey("sub/manifesto.json"))
    }

    @Test
    fun a_zip_without_a_supported_layout_is_rejected() {
        val result = ZipImportLayouts.classify(
            listOf("__MACOSX/notes", ".DS_Store", "README.txt")
        )

        assertNotNull(result.error)
        assertNull(result.kind)
    }
}
