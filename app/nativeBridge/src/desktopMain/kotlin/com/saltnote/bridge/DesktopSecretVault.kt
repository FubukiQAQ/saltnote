package com.saltnote.bridge

import com.sun.jna.platform.win32.Crypt32Util
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64

/**
 * OS-backed Desktop secret vault:
 * - Windows: DPAPI (`Crypt32Util.cryptProtectData` / `cryptUnprotectData`) stored outside the synced Vault
 * - macOS: Keychain via `/usr/bin/security`
 * - Linux: libsecret via `secret-tool`
 */
class DesktopSecretVault internal constructor(
    osNameOverride: String?,
    private val commandExecutor: (args: List<String>, stdin: String?) -> CommandOutcome,
) : SecretVault {
    constructor() : this(null, ::execSystemCommand)

    internal data class CommandOutcome(
        val exitCode: Int,
        val output: String,
    )

    private val osName = (osNameOverride ?: System.getProperty("os.name")).lowercase()
    private val secretsDir: File by lazy {
        val base = when {
            osName.contains("win") -> System.getenv("LOCALAPPDATA")
                ?: File(System.getProperty("user.home"), "AppData/Local").absolutePath
            osName.contains("mac") -> File(
                System.getProperty("user.home"),
                "Library/Application Support",
            ).absolutePath
            else -> System.getenv("XDG_DATA_HOME")
                ?: File(System.getProperty("user.home"), ".local/share").absolutePath
        }
        File(base, "SaltNote/secrets").apply { mkdirs() }
    }

    override fun getSecret(keyRef: String): String? {
        val id = normalizeKeyId(keyRef)
        return when {
            osName.contains("win") -> getWindowsDpapi(id)
            osName.contains("mac") -> getMacKeychain(id)
            else -> getLinuxSecretService(id)
        }
    }

    override fun putSecret(keyRef: String, secretValue: String) {
        val id = normalizeKeyId(keyRef)
        when {
            osName.contains("win") -> putWindowsDpapi(id, secretValue)
            osName.contains("mac") -> putMacKeychain(id, secretValue)
            else -> putLinuxSecretService(id, secretValue)
        }
    }

    override fun deleteSecret(keyRef: String) {
        val id = normalizeKeyId(keyRef)
        when {
            osName.contains("win") -> {
                val file = dpapiFile(id)
                if (file.exists() && !file.delete()) {
                    throw IllegalStateException("Windows DPAPI secret delete failed")
                }
            }
            osName.contains("mac") -> runCmdOrThrow(
                args = listOf("security", "delete-generic-password", "-s", SERVICE, "-a", id),
                allowedExitCodes = setOf(0, MAC_KEYCHAIN_ITEM_NOT_FOUND),
                actionDescription = "macOS Keychain delete",
            )
            else -> runCmdOrThrow(
                args = listOf("secret-tool", "clear", "service", SERVICE, "account", id),
                actionDescription = "Linux Secret Service delete",
            )
        }
    }

    private fun getWindowsDpapi(id: String): String? {
        val f = dpapiFile(id)
        if (!f.exists()) return null
        return runCatching {
            val encrypted = Base64.getDecoder().decode(f.readText(StandardCharsets.UTF_8).trim())
            val plain = Crypt32Util.cryptUnprotectData(encrypted)
            String(plain, StandardCharsets.UTF_8)
        }.getOrNull()
    }

    private fun putWindowsDpapi(id: String, value: String) {
        val encrypted = Crypt32Util.cryptProtectData(value.toByteArray(StandardCharsets.UTF_8))
        dpapiFile(id).writeText(Base64.getEncoder().encodeToString(encrypted), StandardCharsets.UTF_8)
    }

    private fun getMacKeychain(id: String): String? =
        runCmd("security", "find-generic-password", "-s", SERVICE, "-a", id, "-w")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    private fun putMacKeychain(id: String, value: String) {
        runCmdOrThrow(
            args = listOf("security", "add-generic-password", "-U", "-s", SERVICE, "-a", id, "-w", value),
            secretToRedact = value,
            actionDescription = "macOS Keychain write",
        )
    }

    private fun getLinuxSecretService(id: String): String? =
        runCmd("secret-tool", "lookup", "service", SERVICE, "account", id)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    private fun putLinuxSecretService(id: String, value: String) {
        runCmdOrThrow(
            args = listOf("secret-tool", "store", "--label=SaltNote $id", "service", SERVICE, "account", id),
            stdin = value,
            secretToRedact = value,
            actionDescription = "Linux Secret Service write",
        )
    }

    private fun dpapiFile(id: String): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(id.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(24)
        return File(secretsDir, "$digest.dpapi")
    }

    private fun normalizeKeyId(keyRef: String): String =
        keyRef.removePrefix("vault://").trim()

    private fun runCmd(vararg args: String): String? = runCatching {
        val outcome = commandExecutor(args.toList(), null)
        if (outcome.exitCode == 0) outcome.output else null
    }.getOrNull()

    private fun runCmdOrThrow(
        args: List<String>,
        stdin: String? = null,
        secretToRedact: String = "",
        allowedExitCodes: Set<Int> = setOf(0),
        actionDescription: String,
    ) {
        fun sanitize(raw: String): String =
            if (secretToRedact.isNotEmpty()) raw.replace(secretToRedact, "[REDACTED]") else raw

        val outcome = try {
            commandExecutor(args, stdin)
        } catch (t: Throwable) {
            val detail = sanitize(t.message.orEmpty()).trim()
            throw IllegalStateException(
                if (detail.isNotEmpty()) "$actionDescription failed: $detail" else "$actionDescription failed",
            )
        }
        if (outcome.exitCode !in allowedExitCodes) {
            val detail = sanitize(outcome.output).trim()
            throw IllegalStateException(
                if (detail.isNotEmpty()) {
                    "$actionDescription failed (exit ${outcome.exitCode}): $detail"
                } else {
                    "$actionDescription failed (exit ${outcome.exitCode})"
                },
            )
        }
    }

    companion object {
        private const val SERVICE = "com.saltnote.byok"
        private const val MAC_KEYCHAIN_ITEM_NOT_FOUND = 44

        private fun execSystemCommand(args: List<String>, stdin: String?): CommandOutcome {
            val proc = ProcessBuilder(args).redirectErrorStream(true).start()
            if (stdin != null) {
                proc.outputStream.use { it.write(stdin.toByteArray(StandardCharsets.UTF_8)) }
            }
            val out = proc.inputStream.bufferedReader().readText()
            return CommandOutcome(exitCode = proc.waitFor(), output = out)
        }
    }
}
