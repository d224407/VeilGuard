package dev.lunyx.veilguard

import android.os.Bundle
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import dev.lunyx.veilguard.core.AppRule
import dev.lunyx.veilguard.core.ConfigStore
import dev.lunyx.veilguard.core.NotificationProfile
import dev.lunyx.veilguard.ui.Hint
import dev.lunyx.veilguard.ui.ScreenScaffold
import dev.lunyx.veilguard.ui.SegmentedGroup
import dev.lunyx.veilguard.ui.SwitchRow
import dev.lunyx.veilguard.ui.VeilButton
import dev.lunyx.veilguard.ui.VeilOutlinedButton
import kotlinx.coroutines.launch

/** Per-app notification disguise settings. Configuration is published to system_server. */
class NotificationSettingsActivity : GatedActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pkg = intent.getStringExtra(EXTRA_PACKAGE).orEmpty()
        val userId = intent.getIntExtra(EXTRA_USER, -1)
        val rule = if (pkg.isBlank() || userId < 0) null else runCatching { AppRule(userId, pkg) }.getOrNull()
        if (rule == null) { finish(); return }
        val label = intent.getStringExtra(EXTRA_LABEL).orEmpty()
        setGatedContent { NotificationScreen(rule, label, onClose = { finish() }) }
    }

    companion object {
        const val EXTRA_PACKAGE = "dev.lunyx.veilguard.extra.NOTIFICATION_PACKAGE"
        const val EXTRA_LABEL = "dev.lunyx.veilguard.extra.NOTIFICATION_LABEL"
        const val EXTRA_USER = "dev.lunyx.veilguard.extra.NOTIFICATION_USER"
    }
}

@Composable
private fun NotificationScreen(rule: AppRule, label: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var maskOn by remember { mutableStateOf(false) }
    var displayName by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var useIcon by remember { mutableStateOf(false) }
    var blockActions by remember { mutableStateOf(true) }
    var hideLock by remember { mutableStateOf(true) }
    var headsUp by remember { mutableStateOf(true) }
    var mute by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(rule) {
        val config = ConfigStore.reload()
        val profile = config.notificationProfiles[rule] ?: NotificationProfile()
        displayName = profile.displayName
        title = profile.title
        body = profile.body
        useIcon = profile.useVeilGuardIcon
        blockActions = profile.blockActions
        hideLock = profile.hideOnLockScreen
        headsUp = profile.suppressHeadsUp
        mute = rule in config.silentNotificationRules
        maskOn = rule in config.notificationPrivacyRules
        loaded = true
    }

    fun persist(success: String, transform: (dev.lunyx.veilguard.core.GuardConfig) -> dev.lunyx.veilguard.core.GuardConfig) {
        busy = true
        scope.launch {
            if (ConfigStore.update(transform)) {
                Toast.makeText(context, success, Toast.LENGTH_LONG).show()
                onClose()
            } else {
                busy = false
                Toast.makeText(context, "Root sync failed. Retry after granting su access.", Toast.LENGTH_LONG).show()
            }
        }
    }

    ScreenScaffold("Notification disguise", onBack = onClose) {
        Hint("$label · ${rule.packageName} · profile ${rule.userId}")
        if (!loaded) Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }
        OutlinedTextField(displayName, { displayName = it.take(80) }, label = { Text("Replacement app name") }, singleLine = true, enabled = loaded, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(title, { title = it.take(120) }, label = { Text("Replacement title") }, singleLine = true, enabled = loaded, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(body, { body = it.take(240) }, label = { Text("Replacement body") }, minLines = 3, enabled = loaded, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth())
        SegmentedGroup {
            item { SwitchRow("VeilGuard shield as notification icon", useIcon, { useIcon = it }, shape = it) }
            item { SwitchRow("Remove action buttons", blockActions, { blockActions = it }, shape = it) }
            item { SwitchRow("Hide content on lock screen", hideLock, { hideLock = it }, shape = it) }
            item { SwitchRow("Reduce heads-up presentation", headsUp, { headsUp = it }, shape = it) }
            item { SwitchRow("Silence sound and vibration", mute, { mute = it }, shape = it) }
        }
        VeilButton(
            enabled = loaded && !busy,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val profile = NotificationProfile(
                    displayName = displayName.trim().take(80),
                    title = title.trim().take(120).ifBlank { "Protected notification" },
                    body = body.trim().take(240).ifBlank { "Content hidden by VeilGuard" },
                    useVeilGuardIcon = useIcon,
                    blockActions = blockActions,
                    hideOnLockScreen = hideLock,
                    suppressHeadsUp = headsUp
                )
                persist("Notification profile saved.") { cfg ->
                    cfg.copy(
                        notificationPrivacyRules = cfg.notificationPrivacyRules + rule,
                        silentNotificationRules = if (mute) cfg.silentNotificationRules + rule else cfg.silentNotificationRules - rule,
                        notificationProfiles = cfg.notificationProfiles + (rule to profile)
                    )
                }
            }
        ) { Text("Save profile") }
        VeilOutlinedButton(
            enabled = loaded && !busy,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                persist("Notification profile removed.") { cfg ->
                    cfg.copy(
                        notificationPrivacyRules = cfg.notificationPrivacyRules - rule,
                        silentNotificationRules = cfg.silentNotificationRules - rule,
                        notificationProfiles = cfg.notificationProfiles - rule
                    )
                }
            }
        ) { Text("Remove profile") }
    }
}
