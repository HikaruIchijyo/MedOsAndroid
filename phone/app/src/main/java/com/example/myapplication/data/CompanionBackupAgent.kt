package com.example.myapplication.data

import android.app.backup.BackupAgentHelper

/** Keep OS file-based backup and XML policies. An upgrade may be backed up
 * before an activity has opened the earlier secure-only ownership record.
 */
class CompanionBackupAgent : BackupAgentHelper() {
    override fun onCreate() {
        super.onCreate()
        CompanionAccounts.preserveOwnershipForBackup(this)
    }
}
