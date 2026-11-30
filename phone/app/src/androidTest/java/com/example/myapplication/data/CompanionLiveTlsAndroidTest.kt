package com.example.myapplication.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import javax.net.ssl.SSLException

/** External synthetic fixture only: start tests/companion_android_fixture.py first.
 * This never uses the developer's desktop service or existing phone profile.
 */
@RunWith(AndroidJUnit4::class)
class CompanionLiveTlsAndroidTest {
    @Test fun android_pairs_with_real_python_tls_and_rejects_a_changed_key() {
        val args = InstrumentationRegistry.getArguments()
        org.junit.Assume.assumeTrue("Opt in with companionLiveTls=true", args.getString("companionLiveTls") == "true")
        val code = args.getString("pairingCode")
            ?: error("Start the isolated companion Android fixture and supply pairingCode")
        val invitation = CompanionInvitation.parse(code)
        check(invitation.owner == "fixture@medos") { "This test may only use a synthetic account" }
        val profile = CompanionTransport.pair(invitation, "Synthetic emulator")
        assertEquals("medos-companion-v1", CompanionTransport.status(profile).getString("protocol"))
        try {
            CompanionTransport.status(profile.copy(publicKeySha256 = "0".repeat(64)))
            fail("Android accepted a server with the wrong public key")
        } catch (_: SSLException) { }
        try {
            CompanionTransport.pair(invitation, "Replay")
            fail("An invitation was used twice")
        } catch (error: CompanionRequestException) {
            assertEquals(401, error.statusCode)
        }
    }
}
