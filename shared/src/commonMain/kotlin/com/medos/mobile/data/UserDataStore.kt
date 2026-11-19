package com.medos.mobile.data

/**
 * The part of the local user-data database that backup and restore need.
 *
 * Everything the user creates — settings, open tabs and reading positions, Q-Bank answers,
 * bookmarks, notes, recents and calculator history — is persisted through [SettingsStorage]. A
 * store that also implements this interface can be exported as one portable document and restored
 * on another device, without any medical content travelling with it.
 */
interface UserDataStore {
    /** Every persisted key/value, for export. */
    fun snapshot(): Map<String, String>

    /** Replace all persisted data with [values]; returns the number of entries written. */
    fun restore(values: Map<String, String>): Int
}
