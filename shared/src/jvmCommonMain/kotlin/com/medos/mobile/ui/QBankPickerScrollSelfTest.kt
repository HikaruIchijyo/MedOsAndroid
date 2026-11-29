package com.medos.mobile.ui

import com.medos.mobile.data.AppData
import com.medos.mobile.data.QBankScrollKeys
import com.medos.mobile.data.QuizBank
import com.medos.mobile.data.ScrollMemory

/**
 * Pure checks of the session-only Q-Bank picker scroll memory. Keys must be derived from the
 * source identity (not the numeric bank id), positions must never go negative, and the bounded LRU
 * must drop the least recently used level before it grows without limit. No device, no repository.
 */
object QBankPickerScrollSelfTest {
    fun run(): String {
        val out = StringBuilder()
        var checks = 0
        var failures = 0
        fun check(label: String, ok: Boolean, detail: String = "") {
            checks++
            out.appendLine("${if (ok) "PASS" else "FAIL"} $label${if (ok) "" else " — $detail"}")
            if (!ok) failures++
        }

        check("family key is a stable literal", QBankScrollKeys.FAMILIES == "family")
        check("bank key is scoped to one family",
            QBankScrollKeys.banks("UWorld") == "bank:UWorld" &&
                QBankScrollKeys.banks("NBME") != QBankScrollKeys.banks("UWorld"))

        val oldBank = QuizBank(11, "Form 1", "pack-a", 1, family = "NBME", rel = "data/f1/Form1.db")
        val reimported = oldBank.copy(id = 99)
        check("subject key survives a re-import that re-ids the bank",
            QBankScrollKeys.subjects(oldBank.packId, oldBank.rel, oldBank.family) ==
                QBankScrollKeys.subjects(reimported.packId, reimported.rel, reimported.family))
        check("subject key shape is pack|rel|family",
            QBankScrollKeys.subjects("p", "data/x.db", "F") == "subject:p|data/x.db|F")
        check("different packs keep separate subject positions",
            QBankScrollKeys.subjects("pack-a", "data/x.db", "F") !=
                QBankScrollKeys.subjects("pack-b", "data/x.db", "F"))

        val data = AppData(restoreOnCreate = false)
        check("no position before the first write", data.qBankScroll(QBankScrollKeys.FAMILIES) == null)
        data.rememberQBankScroll(QBankScrollKeys.FAMILIES, 7, 42)
        check("position is stored verbatim",
            data.qBankScroll(QBankScrollKeys.FAMILIES) == ScrollMemory(7, 42))
        data.rememberQBankScroll("negative", -5, -9)
        check("negative index and offset clamp to zero",
            data.qBankScroll("negative") == ScrollMemory(0, 0))
        data.rememberQBankScroll("", 3, 4)
        check("a blank key is never stored", data.qBankScroll("") == null)

        val lru = AppData(restoreOnCreate = false)
        repeat(17) { i -> lru.rememberQBankScroll("k$i", i, 0) }
        check("least recently used level drops at the 16-position cap",
            lru.qBankScroll("k0") == null && lru.qBankScroll("k1") != null &&
                lru.qBankScroll("k16") == ScrollMemory(16, 0))
        lru.qBankScroll("k1") // read promotes it to most recently used
        lru.rememberQBankScroll("k17", 17, 0)
        check("reading a position promotes it before the next eviction",
            lru.qBankScroll("k1") != null && lru.qBankScroll("k2") == null)

        val header = if (failures == 0) "QBankPickerScroll OK · $checks checks"
        else "QBankPickerScroll FAILED · $failures of $checks checks"
        return "$header\n$out"
    }
}
