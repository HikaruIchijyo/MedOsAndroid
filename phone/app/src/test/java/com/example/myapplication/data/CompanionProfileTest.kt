package com.example.myapplication.data

import org.junit.Assert.*
import org.junit.Test

class CompanionProfileTest {
    @Test fun endpoint_requires_tls_and_rejects_credentials_paths_and_queries() {
        assertEquals("https://192.168.1.2:8043", normalizeCompanionEndpoint("https://192.168.1.2"))
        assertEquals("https://[::1]:8043", normalizeCompanionEndpoint("https://[::1]:8043/"))
        for (value in listOf("http://192.168.1.2", "https://user:pass@host", "https://host/api", "https://host?token=secret", "https://host#x", "https://host:99999")) {
            assertNull(value, normalizeCompanionEndpoint(value))
        }
    }

    @Test fun separate_accounts_and_servers_have_separate_local_namespaces() {
        assertNotEquals(companionNamespace("a", "alice"), companionNamespace("a", "bob"))
        assertNotEquals(companionNamespace("a", "alice"), companionNamespace("b", "alice"))
        assertEquals(companionNamespace("a", "alice"), companionNamespace("a", "alice"))
    }

    @Test fun diagnostic_text_never_contains_the_credential() {
        val secret = "s".repeat(43)
        val profile = CompanionProfile("a".repeat(32), "alice@medos", "b".repeat(32),
            "https://192.168.1.2:8043", "c".repeat(64), secret, "d".repeat(64))
        assertFalse(profile.toString().contains(secret))
        assertTrue(profile.toString().contains("redacted"))
    }

    @Test fun reusing_a_deleted_account_name_does_not_reuse_its_phone_store() {
        val old = CompanionProfile("a".repeat(32), "alice@medos", "b".repeat(32),
            "https://192.168.1.2:8043", "c".repeat(64), "s".repeat(43), accountId = "d".repeat(64))
        val recreated = old.copy(accountId = "e".repeat(64))
        assertNotEquals(old.namespace, recreated.namespace)
    }
}
