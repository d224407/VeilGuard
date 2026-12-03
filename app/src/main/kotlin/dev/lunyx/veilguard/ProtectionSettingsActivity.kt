package dev.lunyx.veilguard

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lunyx.veilguard.core.ConfigStore
import dev.lunyx.veilguard.core.GuardConfig
import dev.lunyx.veilguard.ui.Hint
import dev.lunyx.veilguard.ui.ScreenScaffold
import dev.lunyx.veilguard.ui.SectionHeader
import dev.lunyx.veilguard.ui.SwitchRow
import kotlinx.coroutines.launch

class ProtectionSettingsActivity : GatedActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
        setGatedContent { SettingsScreen(version, onClose = { finish() }) }
    }
}

private fun Context.syncAutomationServices(next: GuardConfig) {
    val freeze = Intent(this, ScreenOffFreezeService::class.java)
    if (next.freezeOnScreenOff) startForegroundService(freeze) else stopService(freeze)
    val edge = Intent(this, EdgeGestureService::class.java)
    if (next.edgeGesturesEnabled) startForegroundService(edge) else stopService(edge)
}

@Composable
private fun SettingsScreen(version: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val config by ConfigStore.state.collectAsStateWithLifecycle()
    var fp1 by remember(config.allowedFingerprintId1) { mutableStateOf(if (config.allowedFingerprintId1 == 0) "" else config.allowedFingerprintId1.toString()) }
    var fp2 by remember(config.allowedFingerprintId2) { mutableStateOf(if (config.allowedFingerprintId2 == 0) "" else config.allowedFingerprintId2.toString()) }

    fun toast(message: String) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()

    fun save(after: ((GuardConfig) -> Unit)? = null, transform: (GuardConfig) -> GuardConfig) {
        ConfigStore.applyLocal(transform)
        scope.launch {
            val synced = ConfigStore.update(transform)
            if (!synced) toast("Saved locally, but the root config could not be updated.")
            after?.invoke(ConfigStore.current())
        }
    }

    val component = ComponentName(context, VeilGuardAdminReceiver::class.java)
    val adminLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val manager = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (manager.isAdminActive(component)) save { it.copy(preventUninstall = true) }
        else toast("Device Admin was not enabled.")
    }

    fun openPin() = context.startActivity(Intent(context, PinSetupActivity::class.java))

    ScreenScaffold("Protection settings", onBack = onClose) {
        Hint("Free features only. No account, subscription, license server, or remote activation.")

        SectionHeader("Authentication")
        FilledTonalButton(onClick = { openPin() }, modifier = Modifier.fillMaxWidth()) { Text("Change manager PIN") }
        FilledTonalButton(
            onClick = { context.startActivity(Intent(context, PatternSetupActivity::class.java)) },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Set or remove unlock pattern") }
        SwitchRow("Use enrolled device biometrics", config.biometricEnabled, { enabled ->
            if (enabled && Build.VERSION.SDK_INT < 28) toast("BiometricPrompt requires Android 9 or newer.")
            else save { it.copy(biometricEnabled = enabled) }
        })
        Hint("Designated fingerprint IDs (optional). Use diagnostics after authenticating with each finger to read its ID. Leave both empty to accept any device biometric.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                fp1, { fp1 = it.filter(Char::isDigit).take(9) }, label = { Text("ID 1") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                fp2, { fp2 = it.filter(Char::isDigit).take(9) }, label = { Text("ID 2") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f)
            )
        }
        OutlinedButton(
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val first = if (fp1.isBlank()) 0 else fp1.toIntOrNull()
                val second = if (fp2.isBlank()) 0 else fp2.toIntOrNull()
                if (first == null || second == null) toast("Fingerprint IDs must be non-negative integers.")
                else save { it.copy(allowedFingerprintId1 = first, allowedFingerprintId2 = second) }
            }
        ) { Text("Save designated fingerprint IDs") }
        SwitchRow("Require authentication to open VeilGuard", config.managerLock, { enabled -> save { it.copy(managerLock = enabled) } })
        SwitchRow("Relock protected apps when screen turns off", config.relockOnScreenOff, { enabled -> save { it.copy(relockOnScreenOff = enabled) } })
        SwitchRow(
            "Lock immediately when leaving an app", config.relockOnExit,
            { enabled -> save { it.copy(relockOnExit = enabled) } },
            subtitle = "Requires authentication again as soon as another app comes to the foreground."
        )

        SectionHeader("Application visibility")
        SwitchRow("Hide protected apps from supported Settings, usage, battery and network pages", config.hideFromSettings, { enabled -> save { it.copy(hideFromSettings = enabled) } })
        SwitchRow("Hide protected apps from share/open-with targets", config.hideFromShare, { enabled -> save { it.copy(hideFromShare = enabled) } })
        SwitchRow("Hide protected apps from Recents", config.hideRecents, { enabled -> save { it.copy(hideRecents = enabled) } })
        SwitchRow("Hide VeilGuard launcher icon", config.selfHidden, { enabled ->
            if (enabled && !config.hasPin) {
                toast("Set a PIN before hiding the launcher icon.")
                openPin()
            } else {
                save({
                    context.packageManager.setComponentEnabledSetting(
                        ComponentName(context, MainActivity::class.java),
                        if (enabled) PackageManager.COMPONENT_ENABLED_STATE_DISABLED else PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                        PackageManager.DONT_KILL_APP
                    )
                    if (enabled) toast("Launcher icon hidden. Dial *#*#6688#*#* or open veilguard://recover to restore it.")
                }) { it.copy(selfHidden = enabled) }
            }
        })
        Hint("Recovery: dial *#*#6688#*#* (where supported), or open veilguard://recover. Authenticate to restore the VeilGuard launcher icon.")

        SectionHeader("Screen-off automation")
        SwitchRow("Freeze selected apps while the screen is off", config.freezeOnScreenOff, { enabled ->
            if (enabled && config.screenOffFreezeRules.isEmpty()) toast("First select Screen Freeze on one or more apps.")
            else save({ context.syncAutomationServices(it) }) { it.copy(freezeOnScreenOff = enabled) }
        })
        Hint("Freeze delay")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0, 1, 3, 5, 10, 15, 30, 60).forEach { delay ->
                FilterChip(
                    selected = config.freezeDelayMinutes == delay,
                    onClick = { save { it.copy(freezeDelayMinutes = delay) } },
                    label = { Text(if (delay == 0) "Now" else "${delay}m") }
                )
            }
        }
        Hint("Only packages selected with Screen Freeze are affected. VeilGuard records which packages it disabled and restores only those packages when the screen wakes.")

        SectionHeader("Edge drawers")
        SwitchRow("Enable bottom-corner edge gestures", config.edgeGesturesEnabled, { enabled ->
            if (enabled && !Settings.canDrawOverlays(context)) {
                context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
                toast("Grant VeilGuard display-over-other-apps permission, then enable gestures again.")
            } else save({ context.syncAutomationServices(it) }) { it.copy(edgeGesturesEnabled = enabled) }
        })
        Hint("Swipe inward from the lower-left corner for hidden apps, or from the lower-right corner for frozen apps.")

        SectionHeader("Uninstall protection")
        SwitchRow("Require authentication before removing VeilGuard", config.preventUninstall, { enabled ->
            val manager = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            when {
                !enabled -> {
                    if (manager.isAdminActive(component)) manager.removeActiveAdmin(component)
                    save { it.copy(preventUninstall = false, uninstallAllowUntil = 0L) }
                }
                !config.hasPin -> {
                    toast("Set a PIN before enabling uninstall protection.")
                    openPin()
                }
                manager.isAdminActive(component) -> save { it.copy(preventUninstall = true) }
                else -> adminLauncher.launch(
                    Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                        putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, component)
                        putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Protect VeilGuard from accidental uninstall. A two-minute authenticated removal window remains available.")
                    }
                )
            }
        })
        FilledTonalButton(
            onClick = { context.startActivity(Intent(context, UninstallProtectionActivity::class.java)) },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Temporarily allow uninstall (2 minutes)") }
        Hint("Protection combines Android Device Admin with a system-process package-manager hook. An administrator can still recover the app through the authenticated uninstall window.")

        SectionHeader("Diagnostics")
        FilledTonalButton(
            onClick = { context.startActivity(Intent(context, DiagnosticsActivity::class.java)) },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Open diagnostics dashboard") }

        SectionHeader("About")
        Hint("VeilGuard $version · LSPosed / Xposed API 82 · Android 8.0+. The system hooks are ROM- and Android-version-dependent; missing internal methods are skipped independently.")
    }
}
