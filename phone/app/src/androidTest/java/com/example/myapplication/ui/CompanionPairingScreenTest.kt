package com.example.myapplication.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.*
import com.example.myapplication.data.CompanionProfile
import com.example.myapplication.ui.theme.MyApplicationTheme
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.Base64

class CompanionPairingScreenTest {
    @get:Rule val compose = createComposeRule()
    private class Gateway : PhoneConnectionGateway {
        var paired: CompanionProfile? = null
        var claimed: Boolean? = null
        override fun profile() = paired
        override suspend fun pair(code: String, name: String, claimExisting: Boolean): CompanionProfile {
            claimed = claimExisting
            return CompanionProfile("a".repeat(32), "fixture@medos", "b".repeat(32), "https://192.168.1.10:8043", "c".repeat(64), "d".repeat(43), "e".repeat(64)).also { paired = it }
        }
        override fun check(profile: CompanionProfile) { }
        override fun disconnect() { paired = null }
    }

    @Test fun original_phone_history_is_never_claimed_by_default() {
        val gateway = Gateway()
        compose.setContent { MyApplicationTheme { SyncDialog(onDismiss = {}, gateway = gateway) } }
        val payload = JSONObject().put("server_id", "a".repeat(32)).put("owner", "fixture@medos")
            .put("account_id", "e".repeat(64))
            .put("endpoint", "https://192.168.1.10:8043").put("spki_sha256", "c".repeat(64))
            .put("token", "t".repeat(43)).put("expires_at", java.lang.System.currentTimeMillis() / 1000 + 180)
        val code = "MEDOS-PAIR:1:" + Base64.getUrlEncoder().withoutPadding().encodeToString(payload.toString().toByteArray())
        compose.onNodeWithText("Pairing code").performTextInput(code)
        compose.onNodeWithText("Account: fixture@medos").assertExists()
        compose.onNodeWithTag("claim-existing").assertIsOff()
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithText("Pair phone", substring = false)
            .performScrollTo().assertIsEnabled().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        compose.onNodeWithText("Connected to fixture@medos").assertExists()
        compose.runOnIdle { assertEquals(false, gateway.claimed) }
    }
}
