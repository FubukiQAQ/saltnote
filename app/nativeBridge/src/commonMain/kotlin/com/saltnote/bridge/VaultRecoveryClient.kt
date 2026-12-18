package com.saltnote.bridge

/**
 * Standalone Vault inspection, upgrade checkpointing, backup verification, and staged restore
 * service callable BEFORE opening any active [SaltNoteClient] (Section 11.2).
 */
interface VaultRecoveryClient : AutoCloseable {
    fun inspectVault(vaultPath: String): VaultInspectionReportDto
    fun createUpgradeCheckpoint(vaultPath: String, checkpointDir: String): UpgradeCheckpointInfoDto
    fun rollbackUpgradeCheckpoint(vaultPath: String, checkpointDir: String): UpgradeCheckpointInfoDto
    fun verifyBackup(archivePath: String, passphrase: String? = null): BackupVerifyResultDto
    fun stageRestore(
        archivePath: String,
        passphrase: String? = null,
        stagingParentDir: String,
        deviceName: String,
    ): RestoreStageResultDto
    fun activateRestore(restoreId: String, finalDir: String): RestoreActivationResultDto
}

expect fun openVaultRecoveryClient(): VaultRecoveryClient
