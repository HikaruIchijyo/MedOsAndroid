package com.medos.desktop

import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.res.loadImageBitmap
import androidx.compose.ui.res.useResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.medos.mobile.data.AnkiExportSelfTest
import com.medos.mobile.data.BackupSelfTest
import com.medos.mobile.data.BugfixSelfTest
import com.medos.mobile.data.CalcSelfTest
import com.medos.mobile.data.PdfExportSelfTest
import com.medos.mobile.data.QBankFamilySelfTest
import com.medos.mobile.data.DesktopSettingsStorage
import com.medos.mobile.data.GlbSelfTest
import com.medos.mobile.data.ImportRewireSelfTest
import com.medos.mobile.data.ModuleGroupsSelfTest
import com.medos.mobile.data.QBankCryptoSelfTest
import com.medos.mobile.data.QBankMediaCryptoSelfTest
import com.medos.mobile.data.QuizProgressSelfTest
import com.medos.mobile.data.RepositorySelfTest
import com.medos.mobile.data.SchemaRegistrySelfTest
import com.medos.mobile.data.SqliteMedRepository
import com.medos.mobile.data.SqliteUserDataStore
import com.medos.mobile.data.packs.ContainerImportSelfTest
import com.medos.mobile.data.packs.DeviceConverterSelfTest
import com.medos.mobile.data.packs.EncryptedZipSelfTest
import com.medos.mobile.data.packs.ExternalQbankSelfTest
import com.medos.mobile.data.packs.ImportPathwaysSelfTest
import com.medos.mobile.data.packs.JvmPackInstaller
import com.medos.mobile.data.packs.JvmPackStore
import com.medos.mobile.data.packs.UserPackSelfTest
import com.medos.mobile.data.packs.V3PackSelfTest
import com.medos.mobile.ui.HighlightSelfTest
import com.medos.mobile.ui.ImportSheetSelfTest
import com.medos.mobile.ui.MedApp
import com.medos.mobile.ui.PackSources
import com.medos.mobile.ui.QBankPickerScrollSelfTest
import com.medos.mobile.ui.QuestionSnapshotSelfTest
import com.medos.mobile.ui.ScreenCoverageSelfTest
import com.medos.mobile.ui.SearchUiSelfTest
import java.io.File

/** All self-tests that need no device, network or external fixture — one JVM, one CI step. */
private fun ciSelfTests() {
    val tests = listOf(
        "converter" to { DeviceConverterSelfTest.run() },
        "folder-migration" to { DeviceConverterSelfTest.runFolderMigration() },
        "v3-migration" to { DeviceConverterSelfTest.runV3MigrationPreservation() },
        "origin-backfill" to { DeviceConverterSelfTest.runOriginBackfill() },
        "repository" to { RepositorySelfTest.run() },
        "diseases" to { RepositorySelfTest.runDiseases() },
        "search-health" to { RepositorySelfTest.runSearchSourceHealth() },
        "user-pack" to { UserPackSelfTest.run(null, emptyList()) },
        "v3-pack" to { V3PackSelfTest.run() },
        "import-pathways" to { ImportPathwaysSelfTest.run() },
        "container-import" to { ContainerImportSelfTest.run() },
        "encrypted-zip" to { EncryptedZipSelfTest.run() },
        "calculators" to { CalcSelfTest.run() },
        "backup" to { BackupSelfTest.run() },
        "anki-export" to { AnkiExportSelfTest.run() },
        "pdf-export" to { PdfExportSelfTest.run() },
        "highlights" to { HighlightSelfTest.run() },
        "search-ui" to { SearchUiSelfTest.run() },
        "appdata-restore" to { com.medos.mobile.data.AppDataRestoreSelfTest.run() },
        "quiz-progress" to { QuizProgressSelfTest.run() },
        "module-groups" to { ModuleGroupsSelfTest.run() },
        "schema-registry" to { SchemaRegistrySelfTest.run() },
        "import-rewire" to { ImportRewireSelfTest.run() },
        "qbank-family" to { QBankFamilySelfTest.run() },
        "qbank-media-crypto" to { QBankMediaCryptoSelfTest.run() },
        "qbank-picker-scroll" to { QBankPickerScrollSelfTest.run() },
        "question-snapshot" to { QuestionSnapshotSelfTest.run() },
        "import-sheet" to { ImportSheetSelfTest.run() },
        "screen-coverage" to { ScreenCoverageSelfTest.run() },
    )
    val failures = ArrayList<String>()
    for ((name, test) in tests) {
        val result = runCatching { test() }
        val summary = result.getOrNull()?.lineSequence()?.first().orEmpty()
        // Several legacy self-tests report failures in their summary string instead of throwing.
        val failed = result.isFailure || summary.contains("FAILED", ignoreCase = true)
        println("CI ${if (failed) "FAIL" else "PASS"} $name · $summary")
        if (failed) failures += result.exceptionOrNull()?.let { "$name: ${it.message ?: it::class.simpleName}" }
            ?: "$name: ${summary.take(200)}"
    }
    if (failures.isNotEmpty()) error("Self-tests failed: ${failures.joinToString("; ")}")
}

fun main(args: Array<String>) {
    if (args.contains("--ci-selftests")) {
        ciSelfTests()
        return
    }
    if (args.contains("--bugfix-selftest")) {
        println(BugfixSelfTest.run())
        return
    }
    if (args.contains("--converter-selftest")) {
        println(DeviceConverterSelfTest.run())
        return
    }
    if (args.contains("--repo-selftest")) {
        println(RepositorySelfTest.run())
        return
    }
    if (args.contains("--disease-selftest")) {
        println(RepositorySelfTest.runDiseases())
        return
    }
    if (args.contains("--search-health-selftest")) {
        println(RepositorySelfTest.runSearchSourceHealth())
        return
    }
    if (args.contains("--search-ui-selftest")) {
        println(SearchUiSelfTest.run())
        return
    }
    if (args.contains("--user-pack-selftest")) {
        val rest = args.drop(args.indexOf("--user-pack-selftest") + 1).takeWhile { !it.startsWith("--") }
        println(UserPackSelfTest.run(rest.getOrNull(0), rest.drop(1)))
        return
    }
    if (args.contains("--import-pathways-selftest")) {
        println(ImportPathwaysSelfTest.run())
        return
    }
    if (args.contains("--container-import-selftest")) {
        println(ContainerImportSelfTest.run())
        return
    }
    if (args.contains("--external-qbank-check")) {
        val i = args.indexOf("--external-qbank-check")
        println(ExternalQbankSelfTest.run(args.getOrNull(i + 1).orEmpty()))
        return
    }
    if (args.contains("--anki-export-selftest")) {
        println(AnkiExportSelfTest.run())
        return
    }
    if (args.contains("--pdf-export-selftest")) {
        println(PdfExportSelfTest.run())
        return
    }
    if (args.contains("--pdf-export-dump")) {
        val i = args.indexOf("--pdf-export-dump")
        val path = args.getOrNull(i + 1) ?: "/tmp/opencode/medos-test.pdf"
        java.io.File(path).writeText(PdfExportSelfTest.sample().text)
        println("Wrote $path")
        return
    }
    if (args.contains("--utd-selftest")) {
        println(RepositorySelfTest.runUpToDate())
        return
    }
    if (args.contains("--fts-selftest")) {
        println(DeviceConverterSelfTest.runFtsSupport())
        return
    }
    if (args.contains("--rawzip-selftest")) {
        println(DeviceConverterSelfTest.runRawZip())
        return
    }
    if (args.contains("--rawzip-fts-selftest")) {
        println(DeviceConverterSelfTest.runRawZipFts())
        return
    }
    if (args.contains("--rawzip-grouping-selftest")) {
        println(DeviceConverterSelfTest.runRawZipGrouping())
        return
    }
    if (args.contains("--rawzip-folder-selftest")) {
        println(DeviceConverterSelfTest.runRawZipFolderGrouping())
        return
    }
    if (args.contains("--lazy-media-selftest")) {
        println(DeviceConverterSelfTest.runLazyMedia())
        return
    }
    if (args.contains("--spellfix-selftest")) {
        println(DeviceConverterSelfTest.runSpellfixStrip())
        return
    }
    if (args.contains("--encrypted-zip-selftest")) {
        println(EncryptedZipSelfTest.run())
        return
    }
    if (args.contains("--v3-pack-selftest")) {
        println(V3PackSelfTest.run())
        return
    }
    if (args.contains("--calc-selftest")) {
        println(CalcSelfTest.run())
        return
    }
    if (args.contains("--backup-selftest")) {
        println(BackupSelfTest.run())
        return
    }
    args.firstOrNull { it.startsWith("--qbank-selftest=") }?.let {
        println(QBankCryptoSelfTest.run(it.removePrefix("--qbank-selftest=")))
        return
    }
    if (args.contains("--glb-selftest")) {
        println(GlbSelfTest.run())
        return
    }
    if (args.contains("--highlight-selftest")) {
        println(HighlightSelfTest.run())
        return
    }
    if (args.contains("--appdata-selftest")) {
        println(com.medos.mobile.data.AppDataRestoreSelfTest.run())
        return
    }
    args.firstOrNull { it.startsWith("--glb-file=") }?.let {
        println(GlbSelfTest.runFile(it.removePrefix("--glb-file=")))
        return
    }
    application {
    val state = rememberWindowState(size = DpSize(1280.dp, 820.dp))
    val icon = BitmapPainter(useResource("icon-512.png", ::loadImageBitmap))

    // Same layout as the phone: <storage root>/<pack>.zip is imported, <root>/packs/<id>/ installed.
    // The root comes from its own preference, read once here; changing it needs a restart.
    val root = File(com.medos.mobile.storageRoot())
    val store = JvmPackStore(File(root, "packs").absolutePath)
    val installer = JvmPackInstaller(store)
    val repo = SqliteMedRepository(store)
    root.mkdirs()

    // Same local user-data DB as the phone, with the old prefs migrated once on first launch.
    val storage = SqliteUserDataStore(root.absolutePath, DesktopSettingsStorage())
    Window(onCloseRequest = ::exitApplication, title = "MedOS", icon = icon, state = state) {
        MedApp(storage, repo, PackSources(store, installer, root.absolutePath))
    }
    }
}
