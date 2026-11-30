package com.example.myapplication.data

import android.content.Context
import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.myapplication.crypto.*
import com.example.myapplication.ui.readAmbossDocument
import com.example.myapplication.ui.readUworldDocument
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.UUID
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.*
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProtectedReadersAndroidTest {
    private val alias = "medos_fixture_" + UUID.randomUUID()
    private val password = UUID.randomUUID().toString()
    private lateinit var root: File
    private lateinit var context: Context
    private lateinit var settings: ContentCredentials
    private lateinit var reader: MediaReadContext
    @Before fun setup() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        root = File(base.cacheDir, alias).apply { mkdirs() }
        context = object : ContextWrapper(base) {
            override fun getExternalFilesDir(type: String?) = root
            override fun getFilesDir() = File(root, "internal").apply { mkdirs() }
            override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
            override fun getNoBackupFilesDir() = File(root, "private")
        }
        settings = ContentCredentials(context, alias)
        reader = MediaReadContext(context, settings.lease())
        DatabaseManager.invalidateArtifactState()
    }
    @After fun cleanup() {
        reader.reader.close()
        DatabaseManager.invalidateArtifactState()
        java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
        root.deleteRecursively()
    }
    private fun set(field: ContentField, value: String?) {
        settings.change(field, value?.toByteArray(), settings.refresh().revision)
        reader.reader.close()
        reader = MediaReadContext(context, settings.lease())
    }
    private fun code(run: () -> Unit) = (runCatching(run).exceptionOrNull() as? ContentFailure)?.code
    private fun encrypted(id: String, value: String, pw: String = password): String {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(value.toByteArray()) }
        val spec = PBEKeySpec(pw.toCharArray(), id.padEnd(8).toByteArray(), 19, 128)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(byteArrayOf(
        0x11, 0x73, 0x69, 0x66, 0x67, 0x68, 0x6f, 0x6b,
        0x6c, 0x7a, 0x78, 0x77, 0x76, 0x62, 0x6e, 0x6d
    )))
        return Base64.getEncoder().encodeToString(cipher.doFinal(out.toByteArray()))
    }
    private fun database(path: String, create: SQLiteDatabase.() -> Unit): File {
        val file = File(root, path).apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use(create)
        return file
    }

    @Test fun import_discovers_documents_without_keys_and_both_library_buttons_retry() = runBlocking {
        val source = database("source.db") {
            execSQL("CREATE TABLE Docs(id INTEGER PRIMARY KEY, title TEXT, doc TEXT)")
            execSQL("INSERT INTO Docs VALUES(7,'Example',?)", arrayOf(encrypted("7", "<p>sample paragraph</p>")))
            execSQL("INSERT INTO Docs VALUES(8,'Plain','<p>prepared article</p>')")
        }
        val archive = File(root, "pack.zip")
        ZipOutputStream(archive.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("data/amboss/amboss.db"))
            source.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
        }
        assertTrue(DataImporter.importZip(context, Uri.fromFile(archive)) {}.isSuccess)
        assertFalse(java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias(alias))
        val db = DatabaseManager.getAmbossDb(context)!!
        fun amboss() = readAmbossDocument(db, 7, "file:///fixture/", settings)
        fun library() = readUworldDocument(db, 7, "file:///fixture/", settings)
        assertNull(readAmbossDocument(db, 91, "", settings))
        assertTrue(readUworldDocument(db, 8, "", settings)!!.html.contains("prepared article"))
        assertEquals(ContentCode.REQUIRED, code { amboss() })
        assertEquals(ContentCode.REQUIRED, code { library() })
        set(ContentField.COMMON, password)
        assertTrue(amboss()!!.html.contains("sample paragraph"))
        set(ContentField.AMBOSS, UUID.randomUUID().toString())
        assertEquals(ContentCode.UNUSABLE, code { library() })
        set(ContentField.AMBOSS, null)
        assertTrue(library()!!.html.contains("sample paragraph"))
    }

    @Test fun only_a_vacant_body_uses_search_preview_and_hidden_feedback_stays_lazy() {
        val bank = "nbme-fixture"
        database("data/qbank/$bank/$bank.db") {
            execSQL("CREATE TABLE Questions(id INTEGER PRIMARY KEY, question TEXT, question_html TEXT, explanation TEXT, corrAns INTEGER, subId TEXT, sysId TEXT, title TEXT, questionType INTEGER, mediaName TEXT, otherMedias TEXT, parentQId INTEGER)")
            execSQL("CREATE TABLE Answers(id INTEGER PRIMARY KEY, qId INTEGER, answerId INTEGER, answerText TEXT, correctPercentage INTEGER)")
            execSQL("CREATE TABLE Search_content(docid INTEGER, c2type INTEGER, c1content TEXT, c4contentId INTEGER)")
            execSQL("INSERT INTO Search_content VALUES(1,1,'legitimate preview',1),(2,1,'vacant fallback',2)")
            execSQL("INSERT INTO Questions VALUES(1,?,NULL,?,1,'1','2','Demo',1,NULL,NULL,0)", arrayOf(encrypted("1","<p>sample stem</p>"), encrypted("1","<p>hidden feedback</p>", UUID.randomUUID().toString())))
            execSQL("INSERT INTO Questions VALUES(2,NULL,NULL,NULL,1,'1','2','Vacant',1,NULL,NULL,0)")
            execSQL("INSERT INTO Answers VALUES(1,1,1,?,80)", arrayOf(encrypted("1","<p>sample choice</p>")))
        }
        assertEquals(listOf(1,2), QbankRepository.eligibleQuestionIds(reader, bank))
        assertTrue(QbankRepository.question(reader,bank,2,false,false)!!.questionEnc.contains("vacant fallback"))
        assertEquals(ContentCode.REQUIRED, code { QbankRepository.question(reader,bank,1,false,false) })
        assertEquals(ContentCode.REQUIRED, code { QbankRepository.answers(reader,bank,1) })
        assertEquals(ContentCode.REQUIRED, code { QbankRepository.exhibitHtml(reader,bank,"123",1) })
        set(ContentField.UWORLD, password)
        assertTrue(QbankRepository.question(reader,bank,1,false,false)!!.questionEnc.contains("sample stem"))
        assertTrue(QbankRepository.answers(reader,bank,1).single().answerTextEnc.contains("sample choice"))
        assertEquals(ContentCode.UNUSABLE, code { QbankRepository.question(reader,bank,1,true,false) })
    }

    @Test fun utd_prepared_encrypted_graphic_and_malformed_shapes_share_the_normal_repository() {
        database("data/uptodate/utd_content.db") {
            execSQL("CREATE TABLE topic_content(id INTEGER PRIMARY KEY, content TEXT)")
            execSQL("INSERT INTO topic_content VALUES(1,?), (3,'{}')",arrayOf("""{"bodyHtml":"<p>prepared</p>"}"""))
        }
        database("data/uptodate/utdasset.sqlite") {
            execSQL("CREATE TABLE topic_asset(id INTEGER PRIMARY KEY, payload TEXT)")
            execSQL("CREATE TABLE graphic_asset(id TEXT PRIMARY KEY, payload TEXT)")
            execSQL("INSERT INTO topic_asset VALUES(1,'bad'),(2,?),(4,?)", arrayOf(encrypted("2","""{"bodyHtml":"<p>sample paragraph</p>"}"""),encrypted("4","{}")))
            execSQL("INSERT INTO graphic_asset VALUES('91',?),('92',?)", arrayOf(encrypted("91","""{"imageHtml":"<p>sample figure</p>"}"""),encrypted("92","{}")))
        }
        fun topic(id: Int) = UtdRepository.topicContentJson(context,id,settings)
        assertTrue(topic(1)!!.contains("prepared"))
        assertEquals(ContentCode.FORMAT,code { topic(3) })
        set(ContentField.COMMON,password)
        assertEquals(ContentCode.REQUIRED,code { topic(2) })
        assertEquals(ContentCode.REQUIRED,code { UtdRepository.graphic(context,"91",settings) })
        set(ContentField.UTD,password)
        assertTrue(topic(2)!!.contains("sample paragraph"))
        assertTrue(UtdRepository.graphic(context,"91",settings)!!.html.contains("sample figure"))
        assertEquals(ContentCode.UNUSABLE,code { UtdRepository.graphic(context,"92",settings) })
        assertEquals(ContentCode.UNUSABLE,code { topic(4) })
        assertNull(topic(100))
    }
}
