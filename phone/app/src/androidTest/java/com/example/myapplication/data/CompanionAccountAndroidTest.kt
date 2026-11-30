package com.example.myapplication.data

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CompanionAccountAndroidTest {
    private class FixtureContext(base: Context) : ContextWrapper(base) {
        private val prefix = "test_owner_${java.lang.System.nanoTime()}_"
        private val names = mutableSetOf<String>()
        override fun getApplicationContext(): Context = this
        private val fixtureDir = java.io.File(base.cacheDir, prefix)
        override fun getDataDir() = fixtureDir
        override fun getDatabasePath(name: String) = java.io.File(fixtureDir, "databases/$name")
        // Supply the same on-disk names that the unprefixed production Context
        // uses when recovering an older profile. Values stay in real isolated prefs.
        fun snapshotNamesAfterRestart() {
            val directory = java.io.File(fixtureDir, "shared_prefs").apply { mkdirs() }
            for (name in names) java.io.File(directory, name.removePrefix(prefix) + ".xml").createNewFile()
        }
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            names.add(prefix + name)
            return super.getSharedPreferences(prefix + name, mode)
        }
        fun restoreUsing(resource: Int, section: String, target: FixtureContext) {
            val excludes = mutableSetOf<String>()
            val includes = mutableSetOf<String>()
            var inSection = false
            resources.getXml(resource).use { xml ->
                while (xml.eventType != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                    if (xml.eventType == org.xmlpull.v1.XmlPullParser.START_TAG) {
                        if (xml.name == section) inSection = true
                        if (inSection && xml.getAttributeValue(null, "domain") == "sharedpref") {
                            val path = xml.getAttributeValue(null, "path")
                            if (xml.name == "exclude") excludes.add(path)
                            if (xml.name == "include") includes.add(path)
                        }
                    }
                    if (xml.eventType == org.xmlpull.v1.XmlPullParser.END_TAG && xml.name == section) inSection = false
                    xml.next()
                }
            }
            check("medos_companion_secure.xml" in excludes && "medos_companion_secure.xml.bak" in excludes)
            for (physical in names.toList()) {
                val name = physical.removePrefix(prefix)
                if ("$name.xml" in excludes || (includes.isNotEmpty() && "." !in includes && "$name.xml" !in includes)) continue
                val edit = target.getSharedPreferences(name, 0).edit()
                for ((key, value) in super.getSharedPreferences(physical, 0).all) {
                    when (value) {
                        is String -> edit.putString(key, value)
                        is Long -> edit.putLong(key, value)
                        else -> error("Unexpected fixture value")
                    }
                }
                check(edit.commit())
            }
        }
        fun clean() { names.forEach { super.deleteSharedPreferences(it) }; fixtureDir.deleteRecursively() }
    }

    @Test fun backup_and_transfer_quarantine_adopted_history_until_the_original_account_pairs() {
        val policies = listOf(com.example.myapplication.R.xml.backup_rules to "full-backup-content",
            com.example.myapplication.R.xml.data_extraction_rules to "cloud-backup",
            com.example.myapplication.R.xml.data_extraction_rules to "device-transfer")
        val personal = listOf("medos_qbank_prefs", "medos_acls_prefs", "medos_recents")
        for ((resource, section) in policies) {
            for (interrupted in listOf(false, true)) {
                val application = ApplicationProvider.getApplicationContext<Context>()
                val source = FixtureContext(application)
                val target = FixtureContext(application)
                val a = paired("a")
                val b = paired("b")
                try {
                    for (name in personal) source.getSharedPreferences(name, 0).edit().putString("entry", name).commit()
                    // Snapshot exactly at secure publication, before its profile is durable.
                    val checkpoint = object : ContextWrapper(source) {
                        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                            val prefs = source.getSharedPreferences(name, mode)
                            if (!interrupted || name != "medos_companion_secure") return prefs
                            return object : SharedPreferences by prefs {
                                override fun edit(): SharedPreferences.Editor {
                                    val editor = prefs.edit()
                                    return object : SharedPreferences.Editor by editor {
                                        override fun putString(key: String?, value: String?) = apply { editor.putString(key, value) }
                                        override fun putLong(key: String?, value: Long) = apply { editor.putLong(key, value) }
                                        override fun commit(): Boolean {
                                            source.restoreUsing(resource, section, target)
                                            throw InterruptedClaim()
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (interrupted) {
                        try { claim(checkpoint, a); fail("Expected interrupted claim") } catch (_: InterruptedClaim) { }
                    } else {
                        claim(source, a)
                        source.restoreUsing(resource, section, target)
                    }
                    fun credentials() = CompanionCredentials(target, keyAlias = fixtureAlias)
                    assertNull(credentials().load())
                    val local = credentials().localContext()
                    for (name in personal) assertFalse("$section before pairing", local.getSharedPreferences(name, 0).contains("entry"))
                    assertTrue(runCatching { credentials().save(b, claimExisting = true) }.isFailure)
                    credentials().save(b)
                    for (name in personal) assertFalse(credentials().localContext().getSharedPreferences(name, 0).contains("entry"))
                    credentials().save(a)
                    for (name in personal) assertEquals(name, credentials().localContext().getSharedPreferences(name, 0).getString("entry", null))
                } finally { source.clean(); target.clean() }
            }
        }
    }

    @Test fun backup_agent_preserves_a_preupgrade_claim_before_normal_app_startup() {
        val application = ApplicationProvider.getApplicationContext<Context>()
        val source = FixtureContext(application)
        val target = FixtureContext(application)
        try {
            val a = paired("a")
            source.getSharedPreferences("medos_recents", 0).edit().putString("entry", "original").commit()
            source.getSharedPreferences("medos_companion_secure", 0).edit().putString("legacy_owner", a.namespace).commit()
            val agentName = application.applicationInfo.backupAgentName
            assertNotNull("An upgrade can back up before the account UI opens", agentName)
            val agent = Class.forName(agentName).getDeclaredConstructor().newInstance() as android.app.backup.BackupAgent
            // Attach the same isolated base context the OS provides before onCreate.
            ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java)
                .apply { isAccessible = true }.invoke(agent, source)
            agent.onCreate()
            source.restoreUsing(com.example.myapplication.R.xml.backup_rules, "full-backup-content", target)
            val creds = CompanionCredentials(target, keyAlias = fixtureAlias)
            assertNull(creds.load())
            assertFalse(creds.localContext().getSharedPreferences("medos_recents", 0).contains("entry"))
            assertTrue(runCatching { creds.save(paired("b"), claimExisting = true) }.isFailure)
            creds.save(a)
            assertEquals("original", creds.localContext().getSharedPreferences("medos_recents", 0).getString("entry", null))
        } finally { source.clean(); target.clean() }
    }

    private class InterruptedClaim : Error()

    @Test fun failed_ownership_promotion_returns_the_committed_account_and_backup_retries_without_pairing() {
        val base = FixtureContext(ApplicationProvider.getApplicationContext())
        val ownershipName = "medos_companion_ownership"
        val failing = object : ContextWrapper(base) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                val prefs = base.getSharedPreferences(name, mode)
                if (name != ownershipName) return prefs
                return object : SharedPreferences by prefs {
                    override fun edit(): SharedPreferences.Editor {
                        val editor = prefs.edit()
                        return object : SharedPreferences.Editor by editor {
                            private var promotesOwner = false
                            override fun putString(key: String?, value: String?) = apply {
                                if (key == "legacy_owner") promotesOwner = true
                                editor.putString(key, value)
                            }
                            override fun remove(key: String?) = apply { editor.remove(key) }
                            override fun commit() = !promotesOwner && editor.commit()
                        }
                    }
                }
            }
        }
        try {
            val a = paired("a")
            val b = paired("b")
            fun reopen(context: Context) = CompanionCredentials(context, keyAlias = fixtureAlias)
            check(base.getSharedPreferences("medos_recents", 0).edit().putString("entry", "original").commit())
            reopen(base).save(b)
            val result = runCatching { reopen(failing).save(a, claimExisting = true) }
            val secure = base.getSharedPreferences("medos_companion_secure", 0)
            val ownership = base.getSharedPreferences(ownershipName, 0)
            assertEquals(a, reopen(base).load())
            assertEquals(2L, secure.getLong("revision", 0))
            assertEquals(a.namespace, secure.getString("legacy_owner", null))
            assertEquals(a.namespace, ownership.getString("legacy_claim_namespace", null))
            assertNull(ownership.getString("legacy_owner", null))
            result.getOrThrow()
            assertEquals("original", reopen(failing).localContext().getSharedPreferences("medos_recents", 0)
                .getString("entry", null))
            assertThrows(IllegalStateException::class.java) { CompanionAccounts.preserveOwnershipForBackup(failing) }
            CompanionAccounts.preserveOwnershipForBackup(base)
            assertEquals(a.namespace, ownership.getString("legacy_owner", null))
            assertFalse(ownership.contains("legacy_claim_namespace"))
            // Android can already show the promoted value in memory after a failed disk write.
            // Backup must still confirm the write when the process sees that value.
            assertThrows(IllegalStateException::class.java) { CompanionAccounts.preserveOwnershipForBackup(failing) }
            check(ownership.edit().putString("legacy_owner", b.namespace).commit())
            assertThrows(IllegalStateException::class.java) { reopen(base).localContext() }
        } finally { base.clean() }
    }

    @Test fun successful_claim_leaves_confirmation_in_backed_up_ownership_without_opening_the_ui() {
        val base = FixtureContext(ApplicationProvider.getApplicationContext())
        try {
            val original = paired("a")
            claim(base, original)
            assertEquals(original.namespace, base.getSharedPreferences("medos_companion_ownership", 0)
                .getString("legacy_owner", null))
        } finally { base.clean() }
    }

    @Test fun old_reservation_backup_reopens_only_after_matching_pair_with_namespace_rows() {
        val base = FixtureContext(ApplicationProvider.getApplicationContext())
        fun credentials() = CompanionCredentials(base, keyAlias = fixtureAlias)
        try {
            val a = paired("a")
            val b = paired("b")
            base.getSharedPreferences("medos_recents", 0).edit().putString("entry", "legacy").commit()
            claim(base, a)
            val store = CompanionStore(requireNotNull(credentials().capture()))
            store.startSnapshot(store.checkpoint(), "start")
            val row = HighlightRecordEvent(HighlightRecord("removed", 1, 1, 1, true, null),
                "desktop", java.util.UUID.randomUUID().toString())
            store.applySnapshotPage(store.checkpoint(), HighlightSnapshotPage(listOf(row), mapOf(HIGHLIGHT_DOMAIN to 1L),
                1, true, "tail"))
            // Older backups preserved the reservation but omitted its secure confirmation.
            base.getSharedPreferences("medos_companion_ownership", 0).edit().clear()
                .putString("legacy_claim_namespace", a.namespace).commit()
            base.getSharedPreferences("medos_companion_secure", 0).edit().clear().commit()
            assertNull(credentials().capture())
            assertFalse(credentials().localContext().getSharedPreferences("medos_recents", 0).contains("entry"))
            assertThrows(IllegalStateException::class.java) { credentials().checkPairing(b.namespace, true) }
            credentials().checkPairing(b.namespace, false)
            credentials().save(b)
            val conflictingPrefs = base.getSharedPreferences("medos_recents_account_${a.namespace}", 0)
            check(conflictingPrefs.edit().putString("entry", "scoped history").commit())
            assertThrows(IllegalStateException::class.java) { credentials().checkPairing(a.namespace, false) }
            assertThrows(IllegalStateException::class.java) { credentials().save(a) }
            assertEquals("scoped history", conflictingPrefs.getString("entry", null))
            check(conflictingPrefs.edit().clear().commit())
            credentials().checkPairing(a.namespace, false)
            assertFalse(credentials().localContext().getSharedPreferences("medos_recents", 0).contains("entry"))
            assertFalse(CompanionAccounts.ownsLegacy(base, a.namespace))
            credentials().save(a.copy(deviceId = "0".repeat(32)))
            assertEquals("legacy", credentials().localContext().getSharedPreferences("medos_recents", 0).getString("entry", null))
            assertTrue(CompanionStore.hasOwnedState(base, a.namespace))
        } finally { base.clean() }
    }

    @Test fun failed_profile_write_leaves_original_history_unassigned_on_restart() {
        val base = FixtureContext(ApplicationProvider.getApplicationContext())
        var firstWrite = true
        val failing = object : ContextWrapper(base) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                val prefs = base.getSharedPreferences(name, mode)
                if (name != "medos_companion_secure") return prefs
                return object : SharedPreferences by prefs {
                    override fun edit(): SharedPreferences.Editor {
                        val editor = prefs.edit()
                        return object : SharedPreferences.Editor by editor {
                            override fun putString(key: String?, value: String?) = apply { editor.putString(key, value) }
                            override fun putLong(key: String?, value: Long) = apply { editor.putLong(key, value) }
                            override fun commit(): Boolean {
                                val stored = editor.commit()
                                if (!firstWrite) return stored
                                firstWrite = false
                                return false
                            }
                        }
                    }
                }
            }
        }
        try {
            val a = paired("a")
            val history = base.getSharedPreferences("medos_recents", 0)
            history.edit().putString("note", "original").commit()
            assertTrue(runCatching { claim(failing, a) }.isFailure)
            assertNull(CompanionCredentials(base, keyAlias = fixtureAlias).load())
            assertTrue(CompanionAccounts.legacyCanBeClaimed(base, paired("b").namespace))
            assertEquals("original", CompanionAccounts.context(base, null).getSharedPreferences("medos_recents", 0)
                .getString("note", null))
        } finally { base.clean() }
    }

    @Test fun active_code_survives_key_loss_and_blocks_replacement_in_each_layout() {
        for (claim in listOf(false, true)) {
            val base = FixtureContext(ApplicationProvider.getApplicationContext())
            val alias = "medos.fixture." + java.util.UUID.randomUUID()
            fun credentials() = CompanionCredentials(base, keyAlias = alias)
            val a = CompanionProfile("a".repeat(32), "a@medos", "b".repeat(32), "https://192.168.1.1",
                "c".repeat(64), "d".repeat(43), "e".repeat(64))
            try {
                credentials().save(a, claimExisting = claim)
                val scoped = CompanionAccounts.context(base, a.namespace)
                assertTrue(AclsStore.saveActive(scoped, CodeSession("fixture", "cardiac-arrest", 12345, currentNodeId = "start")))
                java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
                val restarted = credentials()
                assertTrue(runCatching { restarted.load() }.isFailure)
                val recover = restarted.localContext()
                assertEquals("fixture", AclsStore.loadAnyActive(recover)?.id)
                assertTrue(runCatching { restarted.clear() }.isFailure)
                assertTrue(runCatching { restarted.save(a.copy(accountId = "1".repeat(64))) }.isFailure)
                // A profile written by the first pairing build has no non-secret
                // locator. Only a proven matching re-pair may restore that code.
                base.getSharedPreferences("medos_companion_secure", 0).edit().remove("namespace").commit()
                base.snapshotNamesAfterRestart()
                assertNull(credentials().recoveryContext())
                assertTrue(runCatching { credentials().save(a.copy(accountId = "1".repeat(64))) }.isFailure)
                restarted.save(a)
                assertEquals(a, credentials().load())
            } finally {
                base.clean()
                java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
            }
        }
    }

    @Test fun late_completion_does_not_replace_the_newer_account_or_adopt_original_preferences() {
        val base = FixtureContext(ApplicationProvider.getApplicationContext())
        val alias = "medos.fixture." + java.util.UUID.randomUUID()
        try {
            fun credentials() = CompanionCredentials(base, keyAlias = alias)
            val a = CompanionProfile("a".repeat(32), "a@medos", "b".repeat(32), "https://192.168.1.1",
                "c".repeat(64), "d".repeat(43), "e".repeat(64))
            val earlier = credentials()
            credentials().save(a)
            assertTrue(runCatching { earlier.save(a.copy(accountId = "1".repeat(64)), claimExisting = true) }.isFailure)
            assertEquals(a, credentials().load())
            assertTrue(CompanionAccounts.legacyCanBeClaimed(base, a.namespace))
            val beforeDisconnect = credentials()
            credentials().clear()
            assertTrue(runCatching { beforeDisconnect.save(a) }.isFailure)
            assertNull(credentials().load())
        } finally {
            base.clean()
            java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
        }
    }

    private val fixtureAlias = "medos.fixture." + java.util.UUID.randomUUID()
    @org.junit.After fun cleanKey() {
        java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(fixtureAlias) }
    }
    private fun paired(account: String) = CompanionProfile("a".repeat(32), "fixture@medos", "b".repeat(32),
        "https://192.168.1.1", "c".repeat(64), "d".repeat(43), account.repeat(64))
    private fun claim(base: Context, profile: CompanionProfile) = CompanionCredentials(base, keyAlias = fixtureAlias)
        .save(profile, claimExisting = true)

    @Test fun legacy_data_needs_explicit_claim_and_stale_context_keeps_its_owner() {
        val base = FixtureContext(ApplicationProvider.getApplicationContext())
        try {
            base.getSharedPreferences("medos_qbank_prefs", 0).edit().putString("saved", "legacy block").commit()
            val ownerA = paired("a").namespace
            val ownerB = paired("b").namespace
            val cleanA = CompanionAccounts.context(base, ownerA)
            assertFalse(cleanA.getSharedPreferences("medos_qbank_prefs", 0).contains("saved"))
            val delayedUnpaired = CompanionAccounts.context(base, null).getSharedPreferences("medos_recents", 0)
                .edit().putString("late", "unpaired")
            val delayedClean = cleanA.getSharedPreferences("medos_recents", 0).edit().putString("late", "clean A")
            claim(base, paired("a"))
            assertFalse(delayedUnpaired.commit())
            assertFalse(delayedClean.commit())
            val a = CompanionAccounts.context(base, ownerA)
            val b = CompanionAccounts.context(base, ownerB)
            assertEquals("legacy block", a.getSharedPreferences("medos_qbank_prefs", 0).getString("saved", null))
            assertFalse(b.getSharedPreferences("medos_qbank_prefs", 0).contains("saved"))
            assertFalse(CompanionAccounts.context(base, null).getSharedPreferences("medos_qbank_prefs", 0).contains("saved"))
            a.applicationContext.getSharedPreferences("medos_qbank_prefs", 0).edit().putString("delayed", "A").commit()
            assertFalse(b.getSharedPreferences("medos_qbank_prefs", 0).contains("delayed"))
            assertEquals(ownerA, CompanionAccounts.namespace(a.applicationContext))
            try { claim(base, paired("b")); fail("Legacy data assigned twice") }
            catch (_: IllegalStateException) { }
            assertEquals("legacy block", base.getSharedPreferences("medos_qbank_prefs", 0).getString("saved", null))
        } finally { base.clean() }
    }

    @Test fun legacy_claim_does_not_hide_an_existing_account_history() {
        val base = FixtureContext(ApplicationProvider.getApplicationContext())
        try {
            val owner = paired("c").namespace
            CompanionAccounts.context(base, owner).getSharedPreferences("medos_recents", 0).edit().putString("read", "own").commit()
            try { claim(base, paired("c")); fail("Existing history would be hidden") }
            catch (_: IllegalStateException) { }
            assertEquals("own", CompanionAccounts.context(base, owner).getSharedPreferences("medos_recents", 0).getString("read", null))
        } finally { base.clean() }
    }
}
