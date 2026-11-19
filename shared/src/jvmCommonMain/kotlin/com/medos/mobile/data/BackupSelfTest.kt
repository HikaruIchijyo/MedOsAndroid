package com.medos.mobile.data

import com.medos.mobile.listMedOsBackups
import com.medos.mobile.readMedOsBackup
import com.medos.mobile.saveMedOsFile
import java.io.File

/**
 * End-to-end check of the backup file round trip: write a snapshot to the MedOs folder, find it
 * again, read it back, decode it and restore it into a different store. Run with `--backup-selftest`.
 */
object BackupSelfTest {
    fun run(): String {
        val scratchA = kotlin.io.path.createTempDirectory("medos-backup-a").toFile()
        val scratchB = kotlin.io.path.createTempDirectory("medos-backup-b").toFile()
        val source = SqliteUserDataStore(scratchA.absolutePath)
        val target = SqliteUserDataStore(scratchB.absolutePath)

        val sample = mapOf(
            "settings.theme" to "dark",
            "qbank.uworld.answer.42" to "B",
            "reading.acls.epub" to "47",
            "tabs" to "[\"home\",\"book:acls\"]",
            "notes" to "High-yield note",
        )
        sample.forEach { (k, v) -> source.write(k, v) }

        val name = "MedOS-backup-selftest-${System.currentTimeMillis()}.json"
        val path = saveMedOsFile(name, UserDataBackup.encode(source.snapshot()))
            ?: return "backup self-test FAILED · could not write the backup file"
        try {
            val listed = listMedOsBackups().firstOrNull { it.path == path }
                ?: return "backup self-test FAILED · saved file was not listed"
            val text = readMedOsBackup(path) ?: return "backup self-test FAILED · saved file could not be read"
            val parsed = UserDataBackup.decode(text) ?: return "backup self-test FAILED · saved file did not decode"
            if (parsed.entries != sample)
                return "backup self-test FAILED · decoded ${parsed.entries.size} entries, expected ${sample.size}"

            val written = target.restore(parsed.entries)
            if (written != sample.size)
                return "backup self-test FAILED · restored $written entries, expected ${sample.size}"
            if (target.snapshot().filterKeys { it != "userdata.migrated" } != sample)
                return "backup self-test FAILED · restored snapshot differs from the original"

            return "backup self-test OK · ${sample.size} entries · ${listed.size / 1024} KB · saved/list/read/decode/restore"
        } finally {
            runCatching { File(path).delete() }
        }
    }
}
