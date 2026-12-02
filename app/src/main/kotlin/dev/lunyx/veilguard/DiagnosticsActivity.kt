package dev.lunyx.veilguard

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.lunyx.veilguard.core.ConfigRepository
import dev.lunyx.veilguard.core.RootShell
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors

class DiagnosticsActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var output: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(22), dp(20), dp(24)); setBackgroundColor(0xFFF5F6FA.toInt()) }
        page.addView(TextView(this).apply { text = "Diagnostics"; textSize = 26f; setTextColor(0xFF1B2031.toInt()); setTypeface(typeface, android.graphics.Typeface.BOLD) })
        page.addView(TextView(this).apply { text = "Local checks only. Nothing is uploaded."; textSize = 13f; setTextColor(0xFF687087.toInt()); setPadding(0, dp(6), 0, dp(12)) })
        output = TextView(this).apply { textSize = 13f; setTextColor(0xFF31384F.toInt()); setPadding(dp(14), dp(14), dp(14), dp(14)); background = android.graphics.drawable.GradientDrawable().apply { setColor(-1); cornerRadius = dp(14).toFloat() } }
        page.addView(output, LinearLayout.LayoutParams(-1, -2))
        page.addView(Button(this).apply { text = "Run checks"; setOnClickListener { runChecks() } }, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(14) })
        setContentView(ScrollView(this).apply { addView(page) })
        runChecks()
    }

    private fun runChecks() {
        output.text = "Checking root, config, users and Xposed heartbeat…"
        executor.execute {
            val rooted = RootShell.hasRoot()
            val config = ConfigRepository(this).load()
            val users = RootShell.listUsers()
            val heartbeat = RootShell.execute("cat /data/user_de/0/android/files/veilguard-framework-heartbeat.tsv", 6)
            val lastFingerprint = RootShell.lastFingerprintCapture()
            val enforcing = RootShell.execute("getenforce", 6)
            val packages = RootShell.execute("pm list packages | wc -l", 6)
            val heartbeatLine = heartbeat.output.lineSequence().lastOrNull()?.trim().orEmpty()
            val heartbeatParts = heartbeatLine.split('\t')
            val heartbeatTime = heartbeatParts.firstOrNull()?.toLongOrNull()
            val heartbeatStatus = heartbeatTime?.let {
                val age = (System.currentTimeMillis() - it).coerceAtLeast(0) / 1000
                "Present · ${age}s old · ${heartbeatParts.getOrNull(1) ?: "android"}"
            } ?: "Not found — module may be disabled, not rebooted, or blocked from writing its heartbeat"
            val result = buildString {
                appendLine("ROOT: ${if (rooted) "available" else "not available"}")
                appendLine("CONFIG: ${if (config.hasPin) "PIN configured" else "PIN missing"}")
                appendLine("Rules: lock ${config.lockRules.size}, hide ${config.hiddenRules.size}, freeze ${config.frozenRules.size}")
                appendLine("Screen-off freeze rules: ${config.screenOffFreezeRules.size}")
                appendLine("Notification masking: ${config.notificationPrivacyRules.size}; silent: ${config.silentNotificationRules.size}")
                appendLine("Android users: ${users.joinToString { "${it.id}:${it.name}" }.ifBlank { "unavailable" }}")
                appendLine("Installed package count (primary profile): ${packages.output.trim().ifBlank { "unknown" }}")
                appendLine("SELinux: ${enforcing.output.ifBlank { "unknown" }}")
                appendLine("XPOSED HEARTBEAT: $heartbeatStatus")
                appendLine("Last captured fingerprint ID: ${lastFingerprint?.let { "${it.first} · ${DateFormat.getDateTimeInstance().format(Date(it.second))}" } ?: "not captured on this ROM yet"}")
                appendLine("\nModule scope required: android + system")
                appendLine("Restart after changing LSPosed scope or updating the module.")
            }
            runOnUiThread { output.text = result }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    override fun onDestroy() { executor.shutdownNow(); super.onDestroy() }
}
