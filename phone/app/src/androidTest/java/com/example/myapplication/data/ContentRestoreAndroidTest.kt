package com.example.myapplication.data

import android.os.Bundle
import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.myapplication.contentCredentials
import com.example.myapplication.crypto.*
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ContentRestoreAndroidTest {
    @Test fun isolated_host_stage() {
        val args = InstrumentationRegistry.getArguments()
        val stage = args.getString("contentStage")
        assumeTrue(stage != null)
        val inst = InstrumentationRegistry.getInstrumentation()
        val uid = args.getString("user")!!.toInt()
        val nonce = args.getString("nonce")!!
        check(uid >= 10 && Process.myUid() / 100000 == uid && nonce.matches(Regex("[a-f0-9]{32}")))
        val context = inst.targetContext
        val credentials = context.contentCredentials()
        val protectedFile = File(context.filesDir, "synthetic-content-$nonce.bin")
        val cache = File(context.cacheDir, "synthetic-content-$nonce.tmp")
        val marker = "fixture-$nonce"
        fun open() = UWorldCrypto.decryptLibraryDoc(7, protectedFile.readText(), credentials)
        fun progress() = SessionStore.activeStudy(context)?.id == marker
        fun missing() = (runCatching { open() }.exceptionOrNull() as? ContentFailure)?.code == ContentCode.REQUIRED
        when (stage) {
            "seed" -> {
                check(credentials.refresh().fields.isEmpty() && !protectedFile.exists())
                val value = UUID.randomUUID().toString().toByteArray()
                try {
                    credentials.change(ContentField.V2, value, credentials.status.value.revision)
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(value), "AES"))
                    cipher.updateAAD("7|128".toByteArray())
                    val framed = byteArrayOf(2,0) + cipher.iv + cipher.doFinal("<p>sample paragraph</p>".toByteArray())
                    protectedFile.writeText("v2:" + java.util.Base64.getEncoder().encodeToString(framed))
                } finally { value.fill(0) }
                SessionStore.saveStudy(context, StudySession(marker, "step2", "tutor", listOf(7), "2026-01-01", "2026-01-01"), true)
                cache.writeText("sample figure")
                assertTrue(progress() && open().contains("sample paragraph"))
            }
            "reopen" -> {
                assertTrue(progress() && cache.isFile && open().contains("sample paragraph"))
                credentials.change(ContentField.V2, null, credentials.refresh().revision)
                assertTrue(missing() && progress())
            }
            "removed" -> assertTrue(missing() && progress())
            "restore" -> {
                assertTrue(progress() && protectedFile.isFile && !cache.exists())
                assertFalse(File(context.noBackupFilesDir, "medos-content/credentials.v1").exists())
                assertFalse(KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias("medos_content_wrap_v1"))
                assertTrue(credentials.refresh().fields.isEmpty() && missing())
            }
            else -> error("Unknown synthetic stage")
        }
        inst.sendStatus(0, Bundle().apply { putString("content_observed", "$nonce-$stage-" + Process.myPid()) })
        if (args.getString("contentHold") == "true") {
            check(stage == "seed")
            java.util.concurrent.CountDownLatch(1).await(150, java.util.concurrent.TimeUnit.SECONDS)
            error("Host did not close the synthetic process")
        }
    }
}
