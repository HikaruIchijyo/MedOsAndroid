package com.example.myapplication.data

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences

/** Personal stores use a captured account context. A delayed A write stays in A
 * after pairing B; shared medical content and device credentials stay unscoped.
 */
object CompanionAccounts {
    private const val OWNERSHIP = "medos_companion_ownership"
    private const val RESERVED_OWNER = "legacy_claim_namespace"
    internal const val LEGACY_OWNER = "legacy_owner"
    private val personal = setOf("medos_qbank_prefs", "medos_prefs", "medos_recents",
        "medos_library_prefs", "medos_acls_prefs", "medos_study_prefs")

    internal fun raw(context: Context): Context = if (context is AccountContext) context.unscoped else context

    private fun ownership(base: Context) = raw(base).getSharedPreferences(OWNERSHIP, Context.MODE_PRIVATE)

    internal fun reservedOwner(base: Context): String? = checkedOwner(ownership(base).getString(RESERVED_OWNER, null))

    private fun checkedOwner(owner: String?) = owner?.also {
        check(it.matches(Regex("[0-9a-f]{64}"))) { "The saved account ownership is damaged; restore it before opening study data." }
    }

    @Synchronized internal fun resolveLegacyOwner(base: Context, forBackup: Boolean = false): String? {
        val evidence = ownership(base)
        val original = checkedOwner(evidence.getString(LEGACY_OWNER, null))
        val secure = checkedOwner(raw(base).getSharedPreferences("medos_companion_secure", Context.MODE_PRIVATE)
            .getString(LEGACY_OWNER, null))
        if (secure != null) {
            val reservation = reservedOwner(base)
            check((original == null || original == secure) && (reservation == null || reservation == secure)) {
                "The saved account ownership is inconsistent."
            }
            // A published secure marker confirms the earlier reservation. Keep that proof
            // in the backed-up file even when the next install has no device credentials.
            // Backup must confirm a disk write even if a failed commit already updated
            // the process's in-memory preferences. Pairing can recover from its reservation.
            if (forBackup || original == null || reservation != null) {
                val preserved = evidence.edit().putString(LEGACY_OWNER, secure).remove(RESERVED_OWNER).commit()
                check(preserved || (!forBackup && reservation == secure)) {
                    "Could not preserve account ownership."
                }
            }
        }
        return secure ?: original
    }

    @Synchronized internal fun preserveOwnershipForBackup(base: Context) {
        resolveLegacyOwner(base, forBackup = true)
    }

    internal fun reserveClaim(base: Context, namespace: String): Boolean {
        if (resolveLegacyOwner(base) != null || reservedOwner(base) != null) return false
        check(ownership(base).edit().putString(RESERVED_OWNER, namespace).commit()) { "Could not reserve this phone's study data." }
        return true
    }

    internal fun releaseReservation(base: Context, namespace: String) {
        val evidence = ownership(base)
        if (evidence.getString(RESERVED_OWNER, null) == namespace) {
            check(evidence.edit().remove(RESERVED_OWNER).commit()) { "Could not release the reserved study data." }
        }
    }

    fun namespace(context: Context): String? = (context as? AccountContext)?.namespace

    @Synchronized fun context(base: Context, namespace: String?): Context {
        require(namespace == null || namespace.matches(Regex("[0-9a-f]{64}")))
        val original = raw(base)
        return AccountContext(original, namespace, suffix(original, namespace))
    }

    private fun suffix(base: Context, namespace: String?): String {
        val claimed = resolveLegacyOwner(base)
        return when {
            namespace != null && namespace == claimed -> ""
            namespace == null && claimed == null && reservedOwner(base) == null -> ""
            namespace == null -> "_local"
            else -> "_account_$namespace"
        }
    }

    /** Only used to guard an upgrade from a profile whose key was already lost
     * before its local account locator could be recorded. Never display these
     * sessions until the phone proves ownership through a fresh pairing.
     */
    internal fun unfinishedNamespaces(base: Context): Set<String?> {
        val original = raw(base)
        val name = "medos_acls_prefs"
        val prefix = name + "_account_"
        val folder = java.io.File(original.dataDir, "shared_prefs")
        val files = if (folder.exists()) checkNotNull(folder.list()) { "Cannot inspect saved ACLS sessions." } else emptyArray()
        val owners = mutableSetOf<String?>(null, resolveLegacyOwner(original))
        for (entry in files) {
            val namespace = entry.removePrefix(prefix).removeSuffix(".bak").removeSuffix(".xml")
            if (entry.startsWith(prefix) && namespace.matches(Regex("[0-9a-f]{64}"))) owners.add(namespace)
        }
        return owners.filterTo(mutableSetOf()) { AclsStore.loadAnyActive(context(original, it)) != null }
    }

    internal fun ownsLegacy(base: Context, namespace: String) = resolveLegacyOwner(base) == namespace

    fun legacyCanBeClaimed(base: Context, namespace: String): Boolean =
        (resolveLegacyOwner(base) ?: reservedOwner(base)).let { it == null || it == namespace }

    @Synchronized internal fun validateClaim(base: Context, namespace: String) {
        require(namespace.matches(Regex("[0-9a-f]{64}")))
        val original = raw(base)
        val existing = resolveLegacyOwner(original)
        if (existing == namespace) return
        val reservation = reservedOwner(original)
        check(existing == null && (reservation == null || reservation == namespace)) { "This phone's original study data already belongs to another paired account." }
        // An old backup can contain only the named reservation plus an already populated
        // replica. A verified return to that namespace keeps the same replica path.
        // Scoped preferences would instead be hidden by a suffix change, even on recovery.
        val hasReplica = CompanionStore.hasOwnedState(original, namespace)
        check(personal.all { original.getSharedPreferences(it + "_account_$namespace", Context.MODE_PRIVATE).all.isEmpty() }
            && (!hasReplica || reservation == namespace)) {
            "This account already has local study data. Keep its history; import older data separately."
        }
    }

    private class AccountContext(val unscoped: Context, val namespace: String?, private val capturedSuffix: String) : ContextWrapper(unscoped) {
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            if (name !in personal) return unscoped.getSharedPreferences(name, mode)
            val target = unscoped.getSharedPreferences(name + capturedSuffix, mode)
            return object : SharedPreferences by target {
                override fun edit(): SharedPreferences.Editor = ScopedEditor(target.edit()) {
                    suffix(unscoped, namespace) == capturedSuffix
                }
            }
        }

        override fun getApplicationContext(): Context = AccountContext(unscoped.applicationContext, namespace, capturedSuffix)
    }

    // SharedPreferences.Editor methods return the editor for chaining. Keep that
    // chain wrapped until the actual apply/commit shares the adoption lock.
    private class ScopedEditor(private val delegate: SharedPreferences.Editor, private val valid: () -> Boolean) : SharedPreferences.Editor {
        override fun putString(key: String?, value: String?) = apply { delegate.putString(key, value) }
        override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { delegate.putStringSet(key, values) }
        override fun putInt(key: String?, value: Int) = apply { delegate.putInt(key, value) }
        override fun putLong(key: String?, value: Long) = apply { delegate.putLong(key, value) }
        override fun putFloat(key: String?, value: Float) = apply { delegate.putFloat(key, value) }
        override fun putBoolean(key: String?, value: Boolean) = apply { delegate.putBoolean(key, value) }
        override fun remove(key: String?) = apply { delegate.remove(key) }
        override fun clear() = apply { delegate.clear() }
        override fun commit() = synchronized(CompanionAccounts) { valid() && delegate.commit() }
        override fun apply() = synchronized(CompanionAccounts) { if (valid()) delegate.apply() }
    }
}
