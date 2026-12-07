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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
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
import dev.lunyx.veilguard.ui.ActionRow
import dev.lunyx.veilguard.ui.ScreenScaffold
import dev.lunyx.veilguard.ui.SectionHeader
import dev.lunyx.veilguard.ui.SegmentCard
import dev.lunyx.veilguard.ui.SegmentedGroup
import dev.lunyx.veilguard.ui.SwitchRow
import dev.lunyx.veilguard.ui.VeilTonalButton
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
        SectionHeader("Authentication")
        SegmentedGroup {
            item { ActionRow("Change manager PIN", { openPin() }, shape = it) }
            item { ActionRow("Set or remove unlock pattern", { context.startActivity(Intent(context, PatternSetupActivity::class.java)) }, shape = it) }
            item {
                SwitchRow("Use enrolled device biometrics", config.biometricEnabled, { enabled ->
                    if (enabled && Build.VERSION.SDK_INT < 28) toast("BiometricPrompt requires Android 9 or newer.")
                    else save { it.copy(biometricEnabled = enabled) }
                }, shape = it)
            }
            item { SwitchRow("Require authentication to open VeilGuard", config.managerLock, { enabled -> save { it.copy(managerLock = enabled) } }, shape = it) }
            item { SwitchRow("Relock apps when screen turns off", config.relockOnScreenOff, { enabled -> save { it.copy(relockOnScreenOff = enabled) } }, shape = it) }
            item {
                SwitchRow(
                    "Lock immediately when leaving an app", config.relockOnExit,
                    { enabled -> save { it.copy(relockOnExit = enabled) } },
                    subtitle = "Ask again as soon as another app comes to the foreground",
                    shape = it
                )
            }
        }

        SectionHeader("Designated fingerprints")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                fp1, { fp1 = it.filter(Char::isDigit).take(9) }, label = { Text("ID 1") }, singleLine = true,
                shape = MaterialTheme.shapes.large,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                fp2, { fp2 = it.filter(Char::isDigit).take(9) }, label = { Text("ID 2") }, singleLine = true,
                shape = MaterialTheme.shapes.large,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f)
            )
        }
        VeilTonalButton(
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val first = if (fp1.isBlank()) 0 else fp1.toIntOrNull()
                val second = if (fp2.isBlank()) 0 else fp2.toIntOrNull()
                if (first == null || second == null) toast("Fingerprint IDs must be non-negative integers.")
                else save { it.copy(allowedFingerprintId1 = first, allowedFingerprintId2 = second) }
            }
        ) { Text("Save fingerprint IDs") }

        SectionHeader("Application visibility")
        SegmentedGroup {
            item { SwitchRow("Hide from Settings, usage, battery and network pages", config.hideFromSettings, { enabled -> save { it.copy(hideFromSettings = enabled) } }, shape = it) }
            item { SwitchRow("Hide from share and open-with targets", config.hideFromShare, { enabled -> save { it.copy(hideFromShare = enabled) } }, shape = it) }
            item { SwitchRow("Hide from Recents", config.hideRecents, { enabled -> save { it.copy(hideRecents = enabled) } }, shape = it) }
            item {
                SwitchRow(
                    "Hide VeilGuard launcher icon", config.selfHidden,
                    { enabled ->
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
                            }) { it.copy(selfHidden = enabled) }
                        }
                    },
                    subtitle = "Restore: dial *#*#6688#*#* or open veilguard://recover",
                    shape = it
                )
            }
        }

        SectionHeader("Screen-off automation")
        SegmentedGroup {
            item {
                SwitchRow("Freeze selected apps while the screen is off", config.freezeOnScreenOff, { enabled ->
                    if (enabled && config.screenOffFreezeRules.isEmpty()) toast("First select Screen freeze on one or more apps.")
                    else save({ context.syncAutomationServices(it) }) { it.copy(freezeOnScreenOff = enabled) }
                }, shape = it)
            }
            item {
                SegmentCard(shape = it) {
                    Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Freeze delay", style = MaterialTheme.typography.bodyLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(0, 1, 3, 5, 10, 15, 30, 60).forEach { delay ->
                                ToggleButton(
                                    checked = config.freezeDelayMinutes == delay,
                                    onCheckedChange = { save { cfg -> cfg.copy(freezeDelayMinutes = delay) } },
                                    shapes = ToggleButtonDefaults.shapes()
                                ) { Text(if (delay == 0) "Now" else "${delay}m") }
                            }
                        }
                    }
                }
            }
        }

        SectionHeader("Edge drawers")
        SwitchRow(
            "Bottom-corner edge gestures", config.edgeGesturesEnabled,
            { enabled ->
                if (enabled && !Settings.canDrawOverlays(context)) {
                    context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
                    toast("Grant display-over-other-apps permission, then enable gestures again.")
                } else save({ context.syncAutomationServices(it) }) { it.copy(edgeGesturesEnabled = enabled) }
            },
            subtitle = "Swipe in from lower-left for hidden apps, lower-right for frozen apps"
        )

        SectionHeader("Uninstall protection")
        SegmentedGroup {
            item {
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
                }, shape = it)
            }
            item { ActionRow("Temporarily allow uninstall (2 minutes)", { context.startActivity(Intent(context, UninstallProtectionActivity::class.java)) }, shape = it) }
        }

        SectionHeader("Diagnostics")
        ActionRow("Open diagnostics", { context.startActivity(Intent(context, DiagnosticsActivity::class.java)) })

        Text(
            "VeilGuard $version",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 16.dp)
        )
    }
}
