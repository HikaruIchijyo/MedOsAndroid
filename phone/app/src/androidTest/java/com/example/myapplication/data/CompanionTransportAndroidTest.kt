package com.example.myapplication.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject
import java.util.Base64

/** JSON uses Android's implementation, with synthetic account and key material. */
@RunWith(AndroidJUnit4::class)
class CompanionTransportAndroidTest {
    private fun invitation(expiry: Long = 2000L, endpoint: String = "https://192.168.1.10:8043"): String {
        val json = JSONObject().put("server_id", "a".repeat(32)).put("owner", "fixture@medos")
            .put("account_id", "f".repeat(64))
            .put("endpoint", endpoint).put("spki_sha256", "b".repeat(64)).put("token", "c".repeat(43))
            .put("expires_at", expiry)
        return "MEDOS-PAIR:1:" + Base64.getUrlEncoder().withoutPadding().encodeToString(json.toString().toByteArray())
    }

    @Test fun invitation_is_expiring_bounded_and_never_allows_plain_http() {
        val valid = CompanionInvitation.parse(invitation(), nowSeconds = 1900)
        assertEquals("fixture@medos", valid.owner)
        assertFalse(valid.toString().contains("c".repeat(43)))
        for (bad in listOf(invitation(expiry = 1800), invitation(endpoint = "http://192.168.1.10:8043"),
            "MEDOS-PAIR:1:" + "a".repeat(20000), "MEDOS-PAIR:1:###", invitation(expiry = 5000))) {
            try { CompanionInvitation.parse(bad, nowSeconds = 1900); fail("Invalid code was accepted") }
            catch (_: IllegalArgumentException) { }
        }
    }

    @Test fun paired_reply_cannot_change_owner_or_server() {
        val invite = CompanionInvitation.parse(invitation(), nowSeconds = 1900)
        fun response() = JSONObject().put("server_id", invite.serverId).put("owner", invite.owner)
            .put("account_id", invite.accountId)
            .put("device_id", "d".repeat(32)).put("credential", "e".repeat(43))
        assertEquals(invite.owner, CompanionTransport.validatePairReply(invite, response()).owner)
        for (body in listOf(response().put("owner", "other@medos"), response().put("server_id", "f".repeat(32)),
            response().put("account_id", "0".repeat(64)))) {
            try { CompanionTransport.validatePairReply(invite, body); fail("Account switched during pairing") }
            catch (_: IllegalArgumentException) { }
        }
    }
}
