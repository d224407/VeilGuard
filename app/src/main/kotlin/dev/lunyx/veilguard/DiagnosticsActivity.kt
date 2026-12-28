package dev.lunyx.veilguard

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import android.os.Bundle
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.lunyx.veilguard.core.ConfigStore
import dev.lunyx.veilguard.core.RootShell
import dev.lunyx.veilguard.ui.ScreenScaffold
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

class DiagnosticsActivity : GatedActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setGatedContent { DiagnosticsScreen(onClose = { finish() }) }
    }
}

private suspend fun collectDiagnostics(): String = withContext(Dispatchers.IO) {
    val rooted = RootShell.hasRoot()
    val config = ConfigStore.reload()
    val users = RootShell.listUsers()
    val heartbeat = RootShell.execute("cat /data/user_de/0/android/files/veilguard-framework-heartbeat.tsv", 6)
    val lastFingerprint = RootShell.lastFingerprintCapture()
    val enforcing = RootShell.execute("getenforce", 6)
    val packages = RootShell.execute("pm list packages | wc -l", 6)
    val heartbeatParts = heartbeat.output.lineSequence().lastOrNull()?.trim().orEmpty().split('\t')
    val heartbeatTime = heartbeatParts.firstOrNull()?.toLongOrNull()
    val heartbeatStatus = heartbeatTime?.let {
        val age = (System.currentTimeMillis() - it).coerceAtLeast(0) / 1000
        "Present · ${age}s old · ${heartbeatParts.getOrNull(1) ?: "android"}"
    } ?: "Not found — module may be disabled, not rebooted, or blocked from writing its heartbeat"
    buildString {
        appendLine("ROOT: ${if (rooted) "available" else "not available"}")
        appendLine("CONFIG: ${if (config.hasPin) "PIN configured" else "PIN missing"}")
        appendLine("Rules: lock ${config.lockRules.size}, hide ${config.hiddenRules.size}, freeze ${config.frozenRules.size}")
        appendLine("Screen-off freeze rules: ${config.screenOffFreezeRules.size}")
        appendLine("Notification masking: ${config.notificationPrivacyRules.size}; silent: ${config.silentNotificationRules.size}")
        appendLine("Android users: ${users.joinToString { "${it.id}:${it.name}" }.ifBlank { "unavailable" }}")
        appendLine("Installed package count (primary profile): ${packages.output.trim().ifBlank { "unknown" }}")
        appendLine("SELinux: ${enforcing.output.ifBlank { "unknown" }}")
        appendLine("XPOSED HEARTBEAT: $heartbeatStatus")
        appendLine(
            "Last captured fingerprint ID: " + (lastFingerprint?.let {
                "${it.first} · ${DateFormat.getDateTimeInstance().format(Date(it.second))}"
            } ?: "not captured on this ROM")
        )
    }
}

@Composable
private fun DiagnosticsScreen(onClose: () -> Unit) {
    var output by remember { mutableStateOf<String?>(null) }
    var run by remember { mutableIntStateOf(0) }
    LaunchedEffect(run) {
        output = null
        output = collectDiagnostics()
    }
    ScreenScaffold(
        "Diagnostics",
        onBack = onClose,
        actions = {
            IconButton(onClick = { run++ }, enabled = output != null) { Icon(Icons.Filled.Refresh, contentDescription = "Run checks") }
        }
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = MaterialTheme.shapes.extraLarge,
            modifier = Modifier.fillMaxWidth()
        ) {
            val text = output
            if (text == null) {
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }
            } else {
                SelectionContainer {
                    Text(text, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(20.dp))
                }
            }
        }
    }
}
