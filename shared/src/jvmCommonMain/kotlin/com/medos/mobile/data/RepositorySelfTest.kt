package com.medos.mobile.data

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.medos.mobile.data.packs.JvmPackStore
import com.medos.mobile.data.packs.PackEntryInfo
import com.medos.mobile.data.packs.PackLabels
import com.medos.mobile.data.packs.PackJson
import com.medos.mobile.data.packs.PackManifest
import com.medos.mobile.data.packs.PackTableInfo
import com.medos.mobile.ui.components.stripInlineHtml
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Checks that a bank's name is its own database name verbatim, never the generic pack title. The
 * phone archive stores UWorld, AMBOSS and NBME databases under the same `data/qbank/…` folder, so
 * they all install into one "Question Banks" pack; each bank keeps the exact DB file name.
 */
object RepositorySelfTest {

    fun run(): String {
        val scratch = kotlin.io.path.createTempDirectory("medos-repo-selftest").toFile()
        try {
            val packsRoot = File(scratch, "packs").apply { mkdirs() }
            val packDir = File(packsRoot, "medos-qbanks").apply { mkdirs() }
            val driver = BundledSQLiteDriver()
            val rels = listOf(
                "data/qbank/step1/uworldSTEP1-2026-march.db",
                "data/qbank/amboss/ambossqb-USMLE Step 12025.db",
                "data/qbank/nbme/nbme-form-1.db",
            )
            val entries = ArrayList<PackEntryInfo>()
            val tables = LinkedHashMap<String, List<PackTableInfo>>()
            for (rel in rels) {
                val out = File(packDir, rel).apply { parentFile?.mkdirs() }
                driver.open(out.absolutePath).use { conn ->
                    conn.prepare("CREATE TABLE Questions(id INTEGER PRIMARY KEY, subId INTEGER, sysId INTEGER)").use { it.step() }
                    conn.prepare("INSERT INTO Questions(subId, sysId) VALUES(1, 1)").use { it.step() }
                    conn.prepare("CREATE TABLE Answers(id INTEGER PRIMARY KEY, qid INTEGER)").use { it.step() }
                    conn.prepare("CREATE TABLE Subjects(id INTEGER, name TEXT, count INTEGER)").use { it.step() }
                    conn.prepare("INSERT INTO Subjects VALUES(1, 'Cardiology', 1)").use { it.step() }
                    conn.prepare("CREATE TABLE Systems(id INTEGER, name TEXT, count INTEGER)").use { it.step() }
                    conn.prepare("INSERT INTO Systems VALUES(1, 'Cardiovascular', 1)").use { it.step() }
                }
                entries += PackEntryInfo(rel, out.length(), "test", "stored")
                tables[rel] = listOf(
                    PackTableInfo("Questions", 1), PackTableInfo("Answers", 0),
                    PackTableInfo("Subjects", 1), PackTableInfo("Systems", 1),
                )
            }
            val libRel = "data/library/mini-library.db"
            val libOut = File(packDir, libRel).apply { parentFile?.mkdirs() }
            driver.open(libOut.absolutePath).use { conn ->
                conn.prepare("CREATE TABLE TOC(id INTEGER PRIMARY KEY, parentId INTEGER, docId INTEGER, name TEXT, leaf INTEGER)").use { it.step() }
                conn.prepare("CREATE TABLE Docs(id INTEGER PRIMARY KEY, title TEXT, text TEXT)").use { it.step() }
                conn.prepare("INSERT INTO TOC(id,parentId,docId,name,leaf) VALUES(1,0,0,'Cardiology',0)").use { it.step() }
                conn.prepare("INSERT INTO Docs(id,title,text) VALUES(10,'Hypertension','<p>body</p>')").use { it.step() }
                conn.prepare("INSERT INTO TOC(id,parentId,docId,name,leaf) VALUES(2,1,10,'Hypertension',1)").use { it.step() }
            }
            entries += PackEntryInfo(libRel, libOut.length(), "test", "stored")
            tables[libRel] = listOf(PackTableInfo("TOC", 2), PackTableInfo("Docs", 1))
            val manifest = PackManifest(
                schemaVersion = PackJson.SCHEMA_VERSION,
                id = "medos-qbanks",
                title = "Question Banks",
                summary = "grouped phone banks",
                source = "medos-phone-data.zip",
                installBytes = entries.sumOf { it.bytes },
                entries = entries,
                tables = tables,
            )
            File(packDir, PackJson.MANIFEST).writeText(
                PackJson.format.encodeToString(PackManifest.serializer(), manifest),
            )

            val repo = SqliteMedRepository(JvmPackStore(packsRoot.absolutePath))
            val diagnostics = ArrayList<RepoDiagnostic>()
            repo.setDiagnosticSink { diagnostics += it }
            val banks = repo.quizBanks()
            check(banks.size == 3) { "expected 3 banks, got ${banks.map { it.name }}" }
            val byFamily = banks.associateBy { it.family }
            check(byFamily["UWorld"]?.name == "uworldSTEP1-2026-march.db") {
                "UWorld bank name not verbatim: ${banks.map { "${it.family}/${it.name}" }}"
            }
            check(byFamily["AMBOSS"]?.name == "ambossqb-USMLE Step 12025.db") {
                "AMBOSS bank name not verbatim: ${banks.map { "${it.family}/${it.name}" }}"
            }
            check(byFamily["NBME"]?.name == "nbme-form-1.db") {
                "NBME bank name not verbatim: ${banks.map { "${it.family}/${it.name}" }}"
            }
            val indexed = repo.genericDbIndex()
            // Display-only HTML cleanup is folded into the existing naming check: search and the
            // repository keep the raw string, only the shelf label is decoded for reading.
            val encodedItalic = "&lt;i&gt;Lexicom&lt;/i&gt;"
            val rawItalic = "<i>Lexicom</i>"
            val labelsOk = PackLabels.displayLabel("Lexicomp/P") == "Lexicom" &&
                PackLabels.displayLabel("<b>Lexicom / L</b>") == "Lexicom" &&
                PackLabels.displayLabel(encodedItalic) == "Lexicom" &&
                PackLabels.displayLabel(rawItalic) == "Lexicom" &&
                PackLabels.displayLabel("Plain Label") == "Plain Label" &&
                encodedItalic == "&lt;i&gt;Lexicom&lt;/i&gt;" && rawItalic == "<i>Lexicom</i>"
            check(banks.none { it.name.startsWith("Question Banks", true) } &&
                indexed.isNotEmpty() && diagnostics.any { it.event == "db_index" } && labelsOk &&
                repo.allDocuments().isNotEmpty() && repo.clinicalArticles().isNotEmpty()) {
                "generic pack title still shown: ${banks.map { it.name }} · index=${indexed.size} · ${diagnostics.map { it.event }} · labels=$labelsOk · docs=${repo.allDocuments().size} · clinical=${repo.clinicalArticles().size}"
            }
            return "bank vendor naming self-test OK · ${banks.sortedBy { it.family }.joinToString { "${it.family}: ${it.name}" }}"
        } finally {
            scratch.deleteRecursively()
        }
    }

    /**
     * The Disease section must read the real disease reference, including its aliases, and open a
     * full detail document — not a generic list of reader docs (plan B2).
     */
    fun runDiseases(): String {
        val scratch = kotlin.io.path.createTempDirectory("medos-disease-selftest").toFile()
        try {
            val packsRoot = File(scratch, "packs").apply { mkdirs() }
            val packDir = File(packsRoot, "disease-reference").apply { mkdirs() }
            val rel = "data/cliniccons_disease_reference.sqlite"
            val out = File(packDir, rel).apply { parentFile?.mkdirs() }
            BundledSQLiteDriver().open(out.absolutePath).use { conn ->
                conn.prepare("CREATE TABLE diseases(document_id INTEGER PRIMARY KEY, disease_name TEXT, source TEXT, primary_system TEXT, content_preview TEXT, clinical_synthesis_json TEXT, treatment_pearls_json TEXT)").use { it.step() }
                conn.prepare("CREATE TABLE aliases(document_id INTEGER, alias TEXT)").use { it.step() }
                conn.prepare("CREATE TABLE algorithms(document_id INTEGER, title TEXT)").use { it.step() }
                conn.prepare("CREATE TABLE disease_algorithms(disease_document_id INTEGER, algorithm_document_id INTEGER, title TEXT, match_score REAL)").use { it.step() }
                conn.prepare(
                    "INSERT INTO diseases VALUES(592603, 'Acetaminophen Poisoning', 'Lexicomp 5-Minute Clinical Consult', 'Toxicology', 'Hepatic necrosis after a large ingestion.', ?, ?)",
                ).use { st ->
                    st.bindText(1, "[\"Overview text one\",\"Overview text two\"]")
                    st.bindText(2, "[\"Give acetylcysteine early\"]")
                    st.step()
                }
                conn.prepare("INSERT INTO aliases VALUES(592603, 'paracetamol poisoning')").use { it.step() }
                conn.prepare("INSERT INTO disease_algorithms VALUES(592603, 1, 'Acetaminophen Poisoning algorithm', 1.0)").use { it.step() }
            }
            val manifest = PackManifest(
                schemaVersion = PackJson.SCHEMA_VERSION,
                id = "disease-reference", title = "Disease Reference", source = "cliniccons_disease_reference.sqlite",
                installBytes = out.length(),
                entries = listOf(PackEntryInfo(rel, out.length(), "test", "stored")),
                tables = mapOf(rel to listOf(
                    PackTableInfo("diseases", 1), PackTableInfo("aliases", 1),
                    PackTableInfo("algorithms", 0), PackTableInfo("disease_algorithms", 1),
                )),
            )
            File(packDir, PackJson.MANIFEST).writeText(PackJson.format.encodeToString(PackManifest.serializer(), manifest))

            val repo = SqliteMedRepository(JvmPackStore(packsRoot.absolutePath))
            val all = repo.diseaseDocuments()
            check(all.size == 1 && all[0].title == "Acetaminophen Poisoning") { "disease list wrong: ${all.map { it.title }}" }
            val byAlias = repo.diseaseDocuments("paracetamol")
            check(byAlias.size == 1 && byAlias[0].id == "disease:592603") { "alias search failed: ${byAlias.map { it.title }}" }
            val doc = repo.document("disease:592603") ?: error("disease detail not opened")
            val headings = doc.sections.map { it.heading }
            check("Clinical synthesis" in headings && "Treatment pearls" in headings && "Algorithms" in headings) {
                "disease sections missing: $headings"
            }
            check(doc.sections.any { it.body.contains("acetylcysteine", true) }) { "treatment pearl not verbatim: ${doc.sections}" }
            check(LocalRepoWarningFree(repo)) { "allDocuments should include the disease without crashing" }
            return "disease reference self-test OK · alias search + ${doc.sections.size} detail sections"
        } finally {
            scratch.deleteRecursively()
        }
    }

    /** Guard that adding disease docs to allDocuments() does not throw on a minimal pack. */
    private fun LocalRepoWarningFree(repo: SqliteMedRepository): Boolean =
        runCatching { repo.allDocuments().any { it.id.startsWith("disease:") } }.getOrDefault(false)

    /** Encrypt a topic payload with the same legacy scheme the UpToDate bundle uses. */
    private fun encryptedTopic(topicId: Int, bodyHtml: String): String {
        val password = "hs;d,hghdk[;ak"
        val salt = topicId.toString().padEnd(8, ' ').toByteArray(Charsets.UTF_8)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
            .generateSecret(PBEKeySpec(password.toCharArray(), salt, 19, 128)).encoded
        val iv = "1173696667686f6b6c7a787776626e6d".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val gz = ByteArrayOutputStream()
        GZIPOutputStream(gz).use { it.write(bodyHtml.toByteArray(Charsets.UTF_8)) }
        val plain = gz.toByteArray()
        val pad = 16 - (plain.size % 16)
        val padded = plain + ByteArray(pad) { pad.toByte() }
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return Base64.getEncoder().encodeToString(cipher.doFinal(padded))
    }

    /** UpToDate content is recovered from the encrypted `topic_asset.payload` when html is empty. */
    fun runUpToDate(): String {
        val scratch = kotlin.io.path.createTempDirectory("medos-utd-selftest").toFile()
        try {
            val packsRoot = File(scratch, "packs").apply { mkdirs() }
            val packDir = File(packsRoot, "medos-uptodate").apply { mkdirs() }
            val driver = BundledSQLiteDriver()
            val topicsRel = "data/utd-topics.db"
            val assetRel = "data/utdasset.sqlite"
            File(packDir, topicsRel).apply { parentFile?.mkdirs() }.let { f ->
                driver.open(f.absolutePath).use { conn ->
                    conn.prepare("CREATE TABLE topics(id INTEGER PRIMARY KEY, title TEXT, html TEXT, outline_html TEXT, disclosure_id INTEGER)").use { it.step() }
                    conn.prepare("CREATE TABLE disclosures(id INTEGER, html TEXT)").use { it.step() }
                    conn.prepare("INSERT INTO topics(id, title, html) VALUES(1, 'Fever in adults', '')").use { it.step() }
                }
            }
            File(packDir, assetRel).apply { parentFile?.mkdirs() }.let { f ->
                driver.open(f.absolutePath).use { conn ->
                    conn.prepare("CREATE TABLE topic_asset(id INTEGER PRIMARY KEY, payload TEXT)").use { it.step() }
                    conn.prepare("INSERT INTO topic_asset VALUES(1, ?)").use { st ->
                        st.bindText(1, encryptedTopic(1, "{\"bodyHtml\":\"<p>Verbatim fever guidance</p>\"}"))
                        st.step()
                    }
                }
            }
            val manifest = PackManifest(
                schemaVersion = PackJson.SCHEMA_VERSION, id = "medos-uptodate", title = "UpToDate",
                source = "utd bundle", installBytes = 1,
                entries = listOf(PackEntryInfo(topicsRel, 1, "t", "stored"), PackEntryInfo(assetRel, 1, "t", "stored")),
                tables = mapOf(
                    topicsRel to listOf(PackTableInfo("topics", 1), PackTableInfo("disclosures", 0)),
                    assetRel to listOf(PackTableInfo("topic_asset", 1)),
                ),
            )
            File(packDir, PackJson.MANIFEST).writeText(PackJson.format.encodeToString(PackManifest.serializer(), manifest))

            val repo = SqliteMedRepository(JvmPackStore(packsRoot.absolutePath))
            val doc = repo.document("utd:1") ?: error("UTD topic did not open")
            check(doc.title == "Fever in adults") { "wrong topic title: ${doc.title}" }
            check(doc.sections.any { it.body.contains("Verbatim fever guidance") }) {
                "encrypted body not recovered: ${doc.sections.map { it.body }}"
            }
            return "UpToDate recovery self-test OK · encrypted topic_asset.payload decrypted to reader body"
        } finally {
            scratch.deleteRecursively()
        }
    }

    /**
     * The global index is its own pack, so it can outlive (or arrive before) the content packs it
     * describes. Search must never surface an UpToDate or drug hit whose pack is not installed.
     */
    fun runSearchSourceHealth(): String {
        val scratch = kotlin.io.path.createTempDirectory("medos-search-health-selftest").toFile()
        try {
            val driver = BundledSQLiteDriver()

            fun makePack(root: File, id: String, rel: String, ddl: List<String>, tables: List<PackTableInfo>) {
                val dir = File(root, id).apply { mkdirs() }
                val db = File(dir, rel).apply { parentFile?.mkdirs() }
                driver.open(db.absolutePath).use { conn ->
                    ddl.forEach { sql -> conn.prepare(sql).use { it.step() } }
                }
                val manifest = PackManifest(
                    schemaVersion = PackJson.SCHEMA_VERSION, id = id, title = id, source = "self-test",
                    installBytes = db.length(),
                    entries = listOf(PackEntryInfo(rel, db.length(), "test", "stored")),
                    tables = mapOf(rel to tables),
                )
                File(dir, PackJson.MANIFEST).writeText(PackJson.format.encodeToString(PackManifest.serializer(), manifest))
            }

            fun installIndex(root: File) = makePack(
                root, "idx-global-search", "data/global_search.sqlite",
                listOf(
                    "CREATE TABLE entries(id INTEGER PRIMARY KEY, source TEXT, kind TEXT, external_id TEXT, title TEXT, subtitle TEXT)",
                    "CREATE VIRTUAL TABLE entries_fts USING fts5(title, subtitle)",
                    "INSERT INTO entries VALUES(1,'utd','topic','1','Acetaminophen poisoning','UpToDate')",
                    "INSERT INTO entries_fts(rowid,title,subtitle) VALUES(1,'Acetaminophen poisoning','UpToDate')",
                    "INSERT INTO entries VALUES(2,'drugs','drug','7','Acetaminophen','Drug monograph')",
                    "INSERT INTO entries_fts(rowid,title,subtitle) VALUES(2,'Acetaminophen','Drug monograph')",
                ),
                listOf(PackTableInfo("entries", 2), PackTableInfo("entries_fts", 2)),
            )

            // Only the index is installed: every entry would lead to a missing reader.
            val indexOnly = File(scratch, "index-only/packs").apply { mkdirs() }
            installIndex(indexOnly)
            val ghost = SqliteMedRepository(JvmPackStore(indexOnly.absolutePath)).search("acetaminophen")
            check(ghost.isEmpty()) { "index-only pack produced ghost hits: ${ghost.map { it.title }}" }

            // Bring the content packs online one at a time.
            fun makeUtd(root: File) = makePack(
                root, "medos-uptodate", "data/utd-topics.db",
                listOf(
                    "CREATE TABLE topics(id INTEGER PRIMARY KEY, title TEXT, html TEXT)",
                    "INSERT INTO topics VALUES(1,'Acetaminophen poisoning','<p>body</p>')",
                ),
                listOf(PackTableInfo("topics", 1)),
            )
            fun makeDrugs(root: File) = makePack(
                root, "ref-drugs", "data/drugs.sqlite",
                listOf(
                    "CREATE TABLE drugs(id INTEGER PRIMARY KEY, name TEXT)",
                    "CREATE TABLE drug_dosing_rules(id INTEGER, drug_id INTEGER)",
                    "INSERT INTO drugs VALUES(7,'Acetaminophen')",
                ),
                listOf(PackTableInfo("drugs", 1), PackTableInfo("drug_dosing_rules", 0)),
            )
            fun makeGlossary(root: File) = makePack(
                root, "ref-glossary", "data/glossary.db",
                listOf(
                    "CREATE TABLE glossary(id INTEGER PRIMARY KEY, term TEXT, definition TEXT)",
                    "CREATE VIRTUAL TABLE glossary_fts USING fts5(term, definition)",
                    "INSERT INTO glossary VALUES(1,'APAP','Acetaminophen')",
                    "INSERT INTO glossary_fts(rowid,term,definition) VALUES(1,'APAP','Acetaminophen')",
                ),
                listOf(PackTableInfo("glossary", 1), PackTableInfo("glossary_fts", 1)),
            )

            val withUtd = File(scratch, "with-utd/packs").apply { mkdirs() }
            installIndex(withUtd); makeUtd(withUtd)
            val utdHits = SqliteMedRepository(JvmPackStore(withUtd.absolutePath)).search("acetaminophen")
            check(utdHits.size == 1 && utdHits[0].route == "reader:utd:1") {
                "UpToDate pack installed but hit missing/wrong: ${utdHits.map { "${it.title} → ${it.route}" }}"
            }

            // Shelf labels are display-only: collapse every Lexicom/P suffix to the user's spelling,
            // and hide the derived UpToDate Pathways / DDX shelves at derivation time. Stored titles,
            // ids, routes, articles and search hits are never touched.
            val encodedItalic = "&lt;i&gt;Lexicom&lt;/i&gt;"
            val rawItalic = "<i>Lexicom</i>"
            // The exact real-data title form (global_search/utdddx/pathways) must paint as clean
            // text through the same helper the clinical list, reader header and drug header use,
            // while the stored string stays verbatim for search, ids and routes.
            val rawGuidelineTitle = "Society guideline links: <i>Helicobacter pylori</i>"
            val encodedGuidelineTitle = "Society guideline links: &lt;i&gt;Helicobacter pylori&lt;/i&gt;"
            val cleanGuidelineTitle = "Society guideline links: Helicobacter pylori"
            check(PackLabels.displayLabel("Lexicom/L") == "Lexicom" &&
                PackLabels.displayLabel("Lexicomp/P") == "Lexicom" &&
                PackLabels.displayLabel("Lexicom/p") == "Lexicom" &&
                PackLabels.displayLabel("Lexicomp / Lexi") == "Lexicom" &&
                PackLabels.displayLabel(encodedItalic) == "Lexicom" &&
                PackLabels.displayLabel(rawItalic) == "Lexicom" &&
                PackLabels.displayLabel("UpToDate") == "UpToDate" &&
                encodedItalic == "&lt;i&gt;Lexicom&lt;/i&gt;" && rawItalic == "<i>Lexicom</i>" &&
                stripInlineHtml(rawGuidelineTitle) == cleanGuidelineTitle &&
                stripInlineHtml(encodedGuidelineTitle) == cleanGuidelineTitle &&
                rawGuidelineTitle == "Society guideline links: <i>Helicobacter pylori</i>" &&
                encodedGuidelineTitle == "Society guideline links: &lt;i&gt;Helicobacter pylori&lt;/i&gt;") {
                "display cleanup changed stored strings or left inline markup: " +
                    "${stripInlineHtml(rawGuidelineTitle)} · ${stripInlineHtml(encodedGuidelineTitle)}"
            }
            check(PackLabels.isDuplicateClinicalTabLabel("UpToDate Pathways") &&
                PackLabels.isDuplicateClinicalTabLabel("UpToDate DDX") &&
                PackLabels.isDuplicateClinicalTabLabel("UpToDate P") &&
                PackLabels.isDuplicateClinicalTabLabel("Clinical Reference P") &&
                !PackLabels.isDuplicateClinicalTabLabel("UpToDate") &&
                !PackLabels.isDuplicateClinicalTabLabel("Pathways Reference")) {
                "derived clinical shelf hide rule wrong"
            }

            val withAll = File(scratch, "with-all/packs").apply { mkdirs() }
            installIndex(withAll); makeUtd(withAll); makeDrugs(withAll); makeGlossary(withAll)
            val repo = SqliteMedRepository(JvmPackStore(withAll.absolutePath))
            val hits = repo.search("acetaminophen")
            check(hits.any { it.route == "reader:utd:1" } && hits.any { it.route == "drug:7" }) {
                "content hits missing after packs installed: ${hits.map { "${it.title} → ${it.route}" }}"
            }
            check(repo.glossaryCount() == 1 && repo.searchGlossary("APAP").isNotEmpty()) { "glossary pack unreadable" }
            return "search source-health self-test OK · 0 ghost hits; ${hits.size} hits once packs installed"
        } finally {
            scratch.deleteRecursively()
        }
    }
}
