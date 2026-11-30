package com.example.myapplication.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Profile secrets enter preferences as ciphertext. The AES key never leaves Android Keystore. */
class CompanionCredentials(
    private val context: Context,
    preferencesName: String = "medos_companion_secure",
    private val keyAlias: String = "com.example.myapplication.companion.v1",
) {
    private val preferences = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
    private var expectedRevision = preferences.getLong("revision", 0)

    /** Captured before asynchronous work; identity and key availability are rechecked at commit. */
    internal class Session internal constructor(
        private val credentials: CompanionCredentials,
        val profile: CompanionProfile,
        val revision: Long,
        val originTenure: String,
    ) {
        internal fun canResumeLegacy() = credentials.preferences.getString(credentials.v1OriginKey(profile), null) == originTenure

        internal fun <T> withCurrentReplica(action: (Context) -> T): T = synchronized(CompanionAccounts) {
            credentials.requireCurrent()
            check(credentials.expectedRevision == revision &&
                credentials.preferences.getString("namespace", null) == profile.namespace &&
                credentials.load() == profile && credentials.tenure(profile) == originTenure) {
                "The connection changed. Reopen Laptop connection."
            }
            action(CompanionAccounts.raw(credentials.context))
        }
    }

    internal fun capture(): Session? = synchronized(CompanionAccounts) {
        requireCurrent()
        // load() finishes the legacy namespace-locator upgrade before capture.
        load()?.let { profile ->
            val marker = tenure(profile) ?: run {
                // Upgrade an authenticated pre-tenure profile. A restored v2 replica may have a
                // different marker; its next SQLite transaction then quarantines the old work.
                val editor = preferences.edit().putString("profile", preferences.getString("profile", null))
                    .putString("namespace", profile.namespace)
                val fresh = establishTenure(editor, profile) { true }
                publish(editor, profile)
                fresh
            }
            Session(this, profile, expectedRevision, marker)
        }
    }

    fun localContext(): Context = synchronized(CompanionAccounts) {
        CompanionAccounts.context(context, preferences.getString("namespace", null))
    }

    fun recoveryContext(): Context? = synchronized(CompanionAccounts) {
        if (preferences.contains("profile") && !preferences.contains("namespace")) null else localContext()
    }

    private fun requireCurrent() {
        check(expectedRevision == preferences.getLong("revision", 0)) { "The account changed. Reopen Laptop connection." }
    }

    private fun requireTransitionAllowed(next: String?, claim: Boolean = false) {
        requireCurrent()
        val current = preferences.getString("namespace", null)
        if (current == null && preferences.contains("profile")) {
            val unfinished = CompanionAccounts.unfinishedNamespaces(context)
            check(next != null && (unfinished.isEmpty() || (!claim && unfinished == setOf(next)))) {
                "Reconnect the original desktop account to resume its unfinished ACLS code."
            }
            return
        }
        if (current != next || claim) {
            check(AclsStore.loadAnyActive(localContext()) == null) { "Finish the active ACLS code before changing accounts." }
        }
    }

    private class ProfileWriteFailure(val restored: Boolean) : IllegalStateException(
        "Could not save this connection. Check device storage and try again."
    )

    private fun tenureKey(profile: CompanionProfile) = "highlight_origin_${profile.namespace}"

    private fun tenure(profile: CompanionProfile): String? {
        val record = preferences.getString(tenureKey(profile), null) ?: return null
        val origin = record.substringBefore('/')
        check(origin.matches(Regex("[0-9a-f]{32}")) && '/' in record) { "Invalid paired origin marker." }
        val marker = HighlightIds.operation(record.substringAfter('/'))
        return marker.takeIf { origin == profile.deviceId }
    }

    private fun v1OriginKey(profile: CompanionProfile) = "highlight_v1_origin_${profile.namespace}"

    private fun establishTenure(editor: android.content.SharedPreferences.Editor, profile: CompanionProfile,
                                continuousLegacy: () -> Boolean): String {
        tenure(profile)?.let { return it }
        val fresh = UUID.randomUUID().toString()
        val current = tenureKey(profile)
        val initial = v1OriginKey(profile)
        // A v1 file has no marker of its own. Only the first proven tenure may retain its cursors.
        if (!preferences.contains(current) && !preferences.contains(initial) && continuousLegacy()) {
            editor.putString(initial, fresh)
        }
        editor.putString(current, "${profile.deviceId}/$fresh")
        return fresh
    }

    private fun publish(editor: android.content.SharedPreferences.Editor, profile: CompanionProfile? = null) {
        val previous = preferences.all
        val revision = expectedRevision + 1
        if (!editor.putLong("revision", revision).commit()) {
            // Android can publish to memory before the disk write fails. Put back
            // the previous record before another transition can observe it.
            val rollback = preferences.edit()
            for (field in listOfNotNull("profile", "namespace", CompanionAccounts.LEGACY_OWNER,
                    profile?.let(::tenureKey), profile?.let(::v1OriginKey))) {
                rollback.putString(field, previous[field] as? String)
            }
            throw ProfileWriteFailure(rollback.putLong("revision", expectedRevision).commit())
        }
        expectedRevision = revision
    }

    private val aad = "com.example.myapplication:companion-profile:1".toByteArray(Charsets.UTF_8)

    private fun key(create: Boolean): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = keyStore.getEntry(keyAlias, null)
        if (existing is KeyStore.SecretKeyEntry) return existing.secretKey
        check(create && existing == null) { "Device credentials are unavailable; pair with your desktop again." }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(keyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build())
        }.generateKey()
    }

    fun save(profile: CompanionProfile, claimExisting: Boolean = false) = synchronized(CompanionAccounts) {
        val adopt = claimExisting || CompanionAccounts.reservedOwner(context) == profile.namespace
        requireTransitionAllowed(profile.namespace, adopt && !ownsLegacy(profile.namespace))
        if (adopt) CompanionAccounts.validateClaim(context, profile.namespace)
        val plaintext = JSONObject().put("server", profile.serverId).put("owner", profile.owner)
            .put("account_id", profile.accountId)
            .put("device", profile.deviceId).put("endpoint", profile.endpoint)
            .put("key", profile.publicKeySha256).put("credential", profile.credential)
            .toString().toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
        cipher.updateAAD(aad)
        val encrypted = cipher.doFinal(plaintext)
        plaintext.fill(0)
        val stored = "1:${Base64.encodeToString(cipher.iv, Base64.NO_WRAP)}:${Base64.encodeToString(encrypted, Base64.NO_WRAP)}"
        val editor = preferences.edit().putString("profile", stored).putString("namespace", profile.namespace)
        establishTenure(editor, profile) {
            if (CompanionStore.replicaDefinitelyAbsent(context, profile.namespace)) true else {
                // Authenticate the old encrypted identity without publishing its optional legacy locator.
                val prior = try { readProfile(upgradeLocator = false) } catch (_: IllegalStateException) { null }
                prior != null && prior.namespace == profile.namespace && prior.deviceId == profile.deviceId
            }
        }
        if (adopt) editor.putString(CompanionAccounts.LEGACY_OWNER, profile.namespace)
        // The OS can restore personal preferences without the excluded credential file.
        // Reserve their owner before publication. A restored or interrupted reservation
        // quarantines the originals until that same account pairs successfully.
        val reserved = adopt && CompanionAccounts.reserveClaim(context, profile.namespace)
        try {
            publish(editor, profile)
        } catch (failure: ProfileWriteFailure) {
            if (reserved && failure.restored) CompanionAccounts.releaseReservation(context, profile.namespace)
            throw failure
        }
        if (adopt) CompanionAccounts.resolveLegacyOwner(context)
    }

    internal fun checkPairing(namespace: String, claimExisting: Boolean) = synchronized(CompanionAccounts) {
        val adopt = claimExisting || CompanionAccounts.reservedOwner(context) == namespace
        requireTransitionAllowed(namespace, adopt && !ownsLegacy(namespace))
        if (adopt) CompanionAccounts.validateClaim(context, namespace)
    }

    private fun ownsLegacy(namespace: String) = CompanionAccounts.ownsLegacy(context, namespace)

    fun load(): CompanionProfile? = synchronized(CompanionAccounts) { readProfile(upgradeLocator = true) }

    private fun readProfile(upgradeLocator: Boolean): CompanionProfile? {
        val stored = preferences.getString("profile", null) ?: return null
        try {
            check(stored.length <= 16384)
            val pieces = stored.split(':')
            check(pieces.size == 3 && pieces[0] == "1")
            val iv = Base64.decode(pieces[1], Base64.NO_WRAP)
            check(iv.size == 12)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(create = false), GCMParameterSpec(128, iv))
            cipher.updateAAD(aad)
            val plaintext = cipher.doFinal(Base64.decode(pieces[2], Base64.NO_WRAP))
            try {
                val json = JSONObject(String(plaintext, Charsets.UTF_8))
                val profile = CompanionProfile(json.getString("server"), json.getString("owner"), json.getString("device"),
                    json.getString("endpoint"), json.getString("key"), json.getString("credential"), json.getString("account_id"))
                val savedNamespace = preferences.getString("namespace", null)
                check(savedNamespace == null || savedNamespace == profile.namespace)
                if (upgradeLocator && savedNamespace == null) {
                    check(preferences.edit().putString("namespace", profile.namespace).commit())
                }
                return profile
            } finally {
                plaintext.fill(0)
            }
        } catch (_: Exception) {
            // Keep encrypted evidence and local study data; never reinterpret it as a new account.
            throw IllegalStateException("Device credentials could not be opened; pair with your desktop again.")
        }
    }

    fun clear() = synchronized(CompanionAccounts) {
        requireTransitionAllowed(null)
        check(AclsStore.loadAnyActive(localContext()) == null) { "Finish the active ACLS code before disconnecting." }
        publish(preferences.edit().remove("profile").remove("namespace"))
    }
}
