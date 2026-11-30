package com.medos.mobile.data

import kotlinx.coroutines.runBlocking

/**
 * Regression for the startup NPE that made MedOS crash before its first frame on any phone with
 * saved data. `AppData` used to call its restore methods from an init block placed above the
 * declarations of `activeBook`, `bookProgress`, `bookmarks`, `notes` and `highlights`, so restore
 * called `.clear()` on still-null fields. A fresh install had nothing to restore and worked, which
 * is why it looked like a device-only crash. Run with `--appdata-selftest`.
 */
object AppDataRestoreSelfTest {

    private class MemoryStorage : SettingsStorage {
        val values = LinkedHashMap<String, String>()
        override fun read(key: String): String? = values[key]
        override fun write(key: String, value: String) { values[key] = value }
    }

    fun run(): String {
        val store = MemoryStorage()

        // First session: write real saved state through the public API, so the JSON on disk is
        // exactly what a real phone would have.
        val first = AppData(store)
        first.addHighlight(
            SavedHighlight(
                id = "h-1", kind = "topic", source = "Clinical", anchor = "sepsis",
                locator = "reader:12", startOffset = 3, endOffset = 9,
            ),
        )
        first.rememberBookPosition("/sdcard/MedOs/books/acls.pdf", 3, 40)
        first.toggleBookmark(ContentItem("Sepsis", Source.UpToDate, "topic", route = "reader:12"))
        first.addNote("Sepsis", "A real note")
        first.jumpToPdfHighlight("/sdcard/MedOs/books/acls.pdf", 3)
        // Tabs are off by default now; this restore path is only reachable when the user enabled them.
        first.openNextAsTab = true
        first.openTab(OpenTab("reader:12", "Sepsis", "Clinical", "reader:12", OpenTab.KIND_READER))
        // Saves are ordered on the global writer; drain it before reading them back as session two.
        runBlocking { SaveWriter.flush() }

        // Second session: the constructor used to throw NPE here. The app defers these reads to IO;
        // the self-test drives the same ordered restore explicitly.
        val second = AppData(store, restoreOnCreate = false).also { it.restoreAll() }
        // The logging setter writes once per real change and never on a no-op. Folded into the
        // existing "open tab" check below so the restore-path count stays the same.
        val logsBefore = second.logs.size
        second.activeDocumentId = "reader:12"
        val loggedOnce = second.logs.size == logsBefore + 1 &&
            second.phaseTimeline.any { it.event == "document_selected" }
        second.activeDocumentId = "reader:12"
        val noRepeat = second.logs.size == logsBefore + 1
        val checks = listOf(
            "highlight" to (second.highlights.size == 1 && second.highlights[0].anchor == "sepsis"),
            "book progress" to (second.bookProgress.size == 1 && second.bookProgress.values.first().page == 3),
            "bookmark" to (second.bookmarks.size == 1 && second.bookmarks[0].title == "Sepsis"),
            "note" to (second.notes.size == 1 && second.notes[0].text == "A real note"),
            "active book" to (second.activeBook?.path == "/sdcard/MedOs/books/acls.pdf"),
            "open tab" to (second.openTabs.size == 1 && second.openTabs[0].id == "reader:12" &&
                second.activeDocumentId == "reader:12" && loggedOnce && noRepeat),
        )
        val failed = checks.filter { !it.second }.map { it.first }
        return if (failed.isEmpty()) {
            "appdata restore self-test OK · ${checks.size} restore paths · cold start with saved data"
        } else {
            "appdata restore self-test FAILED · ${failed.joinToString(", ")}"
        }
    }
}
