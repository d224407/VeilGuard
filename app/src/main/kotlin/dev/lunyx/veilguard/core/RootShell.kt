package dev.lunyx.veilguard.core

import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

object RootShell {
    private const val CONFIG_DIR = "/data/system/veilguard"
    private const val CONFIG_FILE = "$CONFIG_DIR/config.json"
    private val packageNamePattern = Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+")

    data class Result(val exitCode: Int, val output: String) {
        val ok: Boolean get() = exitCode == 0
    }

    fun execute(command: String, timeoutSeconds: Long = 12): Result {
        var process: Process? = null
        return try {
            val started = ProcessBuilder("su", "-c", command)
                .redirectErrorStream(true)
                .start()
            process = started
            val outputFuture = CompletableFuture.supplyAsync {
                started.inputStream.bufferedReader().use { it.readText() }
            }
            if (!started.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                started.destroyForcibly()
                return Result(124, "Root command timed out")
            }
            val output = runCatching { outputFuture.get(2, TimeUnit.SECONDS) }
                .getOrDefault("Root command output unavailable")
            Result(started.exitValue(), output.trim())
        } catch (error: Exception) {
            process?.destroyForcibly()
            Result(127, error.message ?: error.javaClass.simpleName)
        }
    }

    fun hasRoot(): Boolean = execute("id -u", timeoutSeconds = 8).let {
        it.ok && it.output.lineSequence().lastOrNull()?.trim() == "0"
    }

    fun readConfig(): String? {
        val result = execute("cat '$CONFIG_FILE'", timeoutSeconds = 8)
        return result.output.takeIf { result.ok && it.isNotBlank() }
    }

    fun writeConfig(json: String): Result {
        val encoded = android.util.Base64.encodeToString(
            json.toByteArray(Charsets.UTF_8),
            android.util.Base64.NO_WRAP
        )
        val tempFile = "$CONFIG_DIR/config.json.tmp.${System.nanoTime()}"
        // Base64's alphabet is shell-safe; the destination path is generated locally.
        val command = "mkdir -p '$CONFIG_DIR' && " +
            "chown 0:1000 '$CONFIG_DIR' && chmod 0750 '$CONFIG_DIR' && " +
            "printf '%s' '$encoded' | base64 -d > '$tempFile' && " +
            "chown 0:1000 '$tempFile' && chmod 0640 '$tempFile' && " +
            "mv '$tempFile' '$CONFIG_FILE' && " +
            "(restorecon -RF '$CONFIG_DIR' >/dev/null 2>&1 || true)"
        return execute(command)
    }

    fun listUsers(): List<AndroidUser> {
        val result = execute("pm list users")
        if (!result.ok) return emptyList()
        val pattern = Regex("UserInfo\\{(\\d+):([^:}]+):")
        return pattern.findAll(result.output).mapNotNull { match ->
            val id = match.groupValues[1].toIntOrNull() ?: return@mapNotNull null
            AndroidUser(id, match.groupValues[2].trim().ifBlank { "User" })
        }.distinctBy(AndroidUser::id).toList()
    }

    fun listPackages(userId: Int): List<String> {
        if (userId < 0) return emptyList()
        val result = execute("pm list packages --user $userId")
        if (!result.ok) return emptyList()
        return result.output.lineSequence()
            .map { it.trim().removePrefix("package:") }
            .filter(packageNamePattern::matches)
            .distinct()
            .sorted()
            .toList()
    }

    /** All packages of the profile plus the subset that is not part of the system image (pm -3). */
    fun listPackagesWithKind(userId: Int): Pair<List<String>, Set<String>> {
        if (userId < 0) return emptyList<String>() to emptySet()
        val result = execute("pm list packages --user $userId; echo '#THIRD'; pm list packages -3 --user $userId")
        if (!result.ok) return emptyList<String>() to emptySet()
        val all = linkedSetOf<String>()
        val third = linkedSetOf<String>()
        var inThird = false
        result.output.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line == "#THIRD") { inThird = true; return@forEach }
            val name = line.removePrefix("package:")
            if (!packageNamePattern.matches(name)) return@forEach
            if (inThird) third += name else all += name
        }
        return all.sorted() to third
    }

    fun freeze(userId: Int, packageName: String): Result {
        validateTarget(userId, packageName)
        if (packageName in criticalPackages || packageName in activeSystemPackages(userId)) {
            return Result(2, "Refusing to freeze a critical Android component: $packageName")
        }
        val command = "am force-stop --user $userId $packageName >/dev/null 2>&1; " +
            "pm unsuspend --user $userId $packageName >/dev/null 2>&1; " +
            "pm disable-user --user $userId $packageName"
        return execute(command)
    }

    fun unfreeze(userId: Int, packageName: String): Result {
        validateTarget(userId, packageName)
        val command = "pm unsuspend --user $userId $packageName >/dev/null 2>&1; " +
            "pm enable --user $userId $packageName"
        return execute(command)
    }

    fun isPackageDisabled(userId: Int, packageName: String): Boolean {
        validateTarget(userId, packageName)
        val result = execute("pm list packages --user $userId -d")
        if (!result.ok) return false
        return result.output.lineSequence().any { it.trim() == "package:$packageName" }
    }

    fun launchPackage(userId: Int, packageName: String): Result {
        validateTarget(userId, packageName)
        return execute("am start --user $userId -a android.intent.action.MAIN " +
            "-c android.intent.category.LAUNCHER -p $packageName")
    }

    /** Opens a short-lived, challenge-bound fingerprint identity capture window for system_server. */
    fun armFingerprintCapture(token: String): Result {
        require(token.matches(Regex("[A-Za-z0-9_-]{16,96}"))) { "Invalid fingerprint capture token" }
        val directory = "/data/user_de/0/android/files"
        val request = "$directory/veilguard-fingerprint-request.tsv"
        val result = "$directory/veilguard-fingerprint-result.tsv"
        val now = System.currentTimeMillis()
        return execute("mkdir -p '$directory' && rm -f '$result' && " +
            "printf '%s\\t%s\\n' '$token' '$now' > '$request' && " +
            "chown 0:1000 '$request' && chmod 0640 '$request'")
    }

    /** Returns the ID only when the system callback used the currently armed challenge. */
    fun readFingerprintCapture(token: String): Int? {
        if (!token.matches(Regex("[A-Za-z0-9_-]{16,96}"))) return null
        val path = "/data/user_de/0/android/files/veilguard-fingerprint-result.tsv"
        val result = execute("cat '$path'", timeoutSeconds = 5)
        val fields = result.output.trim().split('\t')
        if (!result.ok || fields.size < 3 || fields[0] != token) return null
        val id = fields[1].toIntOrNull()?.takeIf { it > 0 } ?: return null
        val timestamp = fields[2].toLongOrNull() ?: return null
        if (System.currentTimeMillis() - timestamp !in 0..60_000L) return null
        execute("rm -f '$path' /data/user_de/0/android/files/veilguard-fingerprint-request.tsv", timeoutSeconds = 5)
        return id
    }

    fun clearFingerprintCapture() {
        execute("rm -f /data/user_de/0/android/files/veilguard-fingerprint-request.tsv " +
            "/data/user_de/0/android/files/veilguard-fingerprint-result.tsv", timeoutSeconds = 5)
    }

    fun lastFingerprintCapture(): Pair<Int, Long>? {
        val path = "/data/user_de/0/android/files/veilguard-fingerprint-last.tsv"
        val result = execute("cat '$path'", timeoutSeconds = 5)
        if (!result.ok) return null
        val fields = result.output.trim().split('\t')
        val id = fields.getOrNull(0)?.toIntOrNull()?.takeIf { it > 0 } ?: return null
        val timestamp = fields.getOrNull(1)?.toLongOrNull() ?: return null
        return id to timestamp
    }

    /** Current home app and input method of the user; freezing either breaks the device UI. */
    private fun activeSystemPackages(userId: Int): Set<String> {
        val result = execute(
            "cmd package resolve-activity --brief --user $userId -a android.intent.action.MAIN " +
                "-c android.intent.category.HOME 2>/dev/null | tail -n 1; " +
                "settings get --user $userId secure default_input_method 2>/dev/null",
            timeoutSeconds = 8
        )
        val component = Regex("([A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+)/")
        return result.output.lineSequence().mapNotNull { component.find(it)?.groupValues?.get(1) }.toSet()
    }

    private val criticalPackages = setOf(
        "android", "com.android.systemui", "com.android.settings", "com.android.phone",
        "com.android.packageinstaller", "com.android.permissioncontroller",
        "com.google.android.permissioncontroller", "com.android.launcher3",
        "com.google.android.apps.nexuslauncher", "com.miui.home", "com.sec.android.app.launcher",
        "com.huawei.android.launcher", "com.android.shell", "com.android.providers.settings",
        "com.android.providers.contacts", "com.android.providers.telephony", "com.android.server.telecom",
        "com.google.android.gms", "com.google.android.gsf", "com.android.inputmethod.latin",
        "com.google.android.inputmethod.latin", "com.google.android.webview", "com.android.webview"
    )

    private fun validateTarget(userId: Int, packageName: String) {
        require(userId >= 0) { "Invalid Android user ID" }
        require(packageNamePattern.matches(packageName)) { "Invalid package name" }
        require(packageName != "dev.lunyx.veilguard" && packageName != "dev.lunyx.veilguard.debug") {
            "VeilGuard cannot freeze itself"
        }
    }
}
