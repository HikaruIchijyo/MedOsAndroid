package com.example.myapplication.data

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.security.KeyStore
import java.util.UUID

class CompanionCredentialsAndroidTest {
    private lateinit var context: Context
    private lateinit var name: String
    private lateinit var alias: String
    private lateinit var store: CompanionCredentials

    @Before fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        name = "companion_fixture_" + UUID.randomUUID().toString()
        alias = "medos.fixture." + name
        store = CompanionCredentials(context, name, alias)
    }

    @After fun tearDown() {
        context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
    }

    private fun profile() = CompanionProfile("a".repeat(32), "fixture@medos", "b".repeat(32),
        "https://192.168.1.2:8043", "c".repeat(64), "s".repeat(43), "d".repeat(64))

    @Test fun credential_round_trip_uses_keystore_ciphertext_with_fresh_nonce() {
        val original = profile()
        store.save(original)
        val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        val first = prefs.getString("profile", null)!!
        assertFalse(first.contains(original.credential))
        assertFalse(first.contains(original.owner))
        assertEquals(original, CompanionCredentials(context, name, alias).load())
        store.save(original)
        assertNotEquals(first, prefs.getString("profile", null))
    }

    @Test fun missing_key_never_turns_encrypted_profile_into_another_owner() {
        store.save(profile())
        val before = context.getSharedPreferences(name, Context.MODE_PRIVATE).getString("profile", null)
        KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
        try {
            store.load()
            fail("A missing credential key must require pairing again")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("pair"))
        }
        assertEquals(before, context.getSharedPreferences(name, Context.MODE_PRIVATE).getString("profile", null))
    }
}
