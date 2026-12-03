package dev.lunyx.veilguard.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lunyx.veilguard.core.AppRule
import dev.lunyx.veilguard.core.ConfigStore
import dev.lunyx.veilguard.core.GuardConfig

@Composable
fun MainScreen(
    vm: MainViewModel,
    versionName: String,
    onOpenPin: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDrawer: (String) -> Unit,
    onOpenNotification: (userId: Int, packageName: String, label: String) -> Unit
) {
    val ui by vm.state.collectAsStateWithLifecycle()
    val config by ConfigStore.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var confirmRestore by remember { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.onResumed() }

    val visible = remember(ui.apps, ui.query, ui.showSystem) {
        val q = ui.query.trim().lowercase()
        ui.apps.filter { entry ->
            (ui.showSystem || !entry.isSystem) &&
                (q.isEmpty() || entry.label.lowercase().contains(q) || entry.packageName.contains(q))
        }
    }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text("VeilGuard", fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = vm::refreshAll) { Icon(Icons.Filled.Refresh, contentDescription = "Reload apps") }
                    IconButton(onClick = onOpenSettings) { Icon(Icons.Filled.Settings, contentDescription = "Settings") }
                },
                scrollBehavior = scrollBehavior
            )
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item(key = "status") { StatusCard(ui, config, onOpenPin) }
            item(key = "actions") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilledTonalButton(onClick = vm::syncRules) { Text("Sync rules") }
                    OutlinedButton(onClick = { onOpenDrawer("hidden") }) { Text("Hidden apps") }
                    OutlinedButton(onClick = { onOpenDrawer("frozen") }) { Text("Frozen apps") }
                    TextButton(onClick = { confirmRestore = true }) { Text("Restore frozen") }
                }
            }
            if (ui.users.size > 1) {
                item(key = "profiles") {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(ui.users, key = { it.id }) { user ->
                            FilterChip(
                                selected = user.id == ui.userId,
                                onClick = { vm.selectUser(user.id) },
                                label = { Text(user.toString()) }
                            )
                        }
                    }
                }
            }
            item(key = "search") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedTextField(
                        value = ui.query,
                        onValueChange = vm::setQuery,
                        placeholder = { Text("Search by app or package") },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        trailingIcon = {
                            if (ui.query.isNotEmpty()) {
                                IconButton(onClick = { vm.setQuery("") }) { Icon(Icons.Filled.Close, contentDescription = "Clear") }
                            }
                        },
                        singleLine = true,
                        shape = MaterialTheme.shapes.extraLarge,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FilterChip(
                            selected = ui.showSystem,
                            onClick = { vm.setShowSystem(!ui.showSystem) },
                            label = { Text("Show system apps") }
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            "${visible.size} apps",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            if (ui.loadingApps && ui.apps.isEmpty()) {
                item(key = "loading") {
                    Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center) { CircularProgressIndicator() }
                }
            } else if (visible.isEmpty()) {
                item(key = "empty") { Hint("No applications found for this profile.") }
            }
            items(visible, key = { it.packageName }) { entry ->
                val rule = remember(ui.userId, entry.packageName) { AppRule(ui.userId, entry.packageName) }
                AppRow(
                    entry = entry,
                    config = config,
                    rule = rule,
                    expanded = expanded == entry.packageName,
                    onToggleExpand = { expanded = if (expanded == entry.packageName) null else entry.packageName },
                    onRule = { type, enabled ->
                        if (type == RuleType.LOCK && enabled && !config.hasPin) {
                            onOpenPin()
                        } else vm.setRule(entry.packageName, type, enabled)
                    },
                    onNotification = { onOpenNotification(ui.userId, entry.packageName, entry.label) }
                )
            }
            item(key = "footer") {
                Text(
                    "VeilGuard $versionName · LSPosed / Xposed API 82 · Android 8.0+",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp)
                )
            }
        }
    }
    if (confirmRestore) {
        AlertDialog(
            onDismissRequest = { confirmRestore = false },
            title = { Text("Restore frozen apps?") },
            text = { Text("Every package VeilGuard disabled will be enabled again. Packages that were disabled before VeilGuard stay disabled.") },
            confirmButton = { TextButton(onClick = { confirmRestore = false; vm.restoreAllFrozen() }) { Text("Restore") } },
            dismissButton = { TextButton(onClick = { confirmRestore = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun StatusCard(ui: MainUiState, config: GuardConfig, onOpenPin: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (ui.rootOk == null) CircularProgressIndicator(Modifier.size(36.dp))
                Column {
                    Text(
                        when {
                            ui.rootOk == null -> "Checking root access…"
                            ui.rootOk == false -> "Root unavailable"
                            !config.hasPin -> "PIN not set"
                            else -> "Protection active"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        when {
                            ui.rootOk == false -> "Grant su access to publish and manage rules."
                            !config.hasPin -> "Set an authentication PIN to activate app locking."
                            else -> "${config.lockRules.size} locked · ${config.hiddenRules.size} hidden · ${config.frozenRules.size} frozen · " +
                                "${config.notificationPrivacyRules.size} masked"
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            Button(onClick = onOpenPin) { Text(if (config.hasPin) "Change PIN" else "Set PIN") }
        }
    }
}

@Composable
private fun AppRow(
    entry: AppEntry,
    config: GuardConfig,
    rule: AppRule,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onRule: (RuleType, Boolean) -> Unit,
    onNotification: () -> Unit
) {
    val tags = buildList {
        if (rule in config.hiddenRules) add("Hidden")
        if (rule in config.frozenRules) add("Frozen")
        if (rule in config.screenOffFreezeRules) add("Screen freeze")
        if (rule in config.notificationPrivacyRules) add("Masked")
        if (rule in config.silentNotificationRules) add("Silent")
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                Modifier.clickable(onClick = onToggleExpand).padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AppIconImage(entry.packageName)
                Column(Modifier.weight(1f)) {
                    Text(entry.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (tags.isEmpty()) entry.packageName else tags.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (tags.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text("Lock", style = MaterialTheme.typography.labelMedium)
                Switch(checked = rule in config.lockRules, onCheckedChange = { onRule(RuleType.LOCK, it) })
            }
            AnimatedVisibility(expanded) {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                    Text(entry.packageName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                    RuleSwitch("Hide from launcher", rule in config.hiddenRules) { onRule(RuleType.HIDE, it) }
                    RuleSwitch("Freeze (disable package)", rule in config.frozenRules) { onRule(RuleType.FREEZE, it) }
                    RuleSwitch("Freeze while screen is off", rule in config.screenOffFreezeRules) { onRule(RuleType.SCREEN_FREEZE, it) }
                    RuleSwitch("Mask notifications", rule in config.notificationPrivacyRules) { onRule(RuleType.NOTIFICATION_PRIVACY, it) }
                    RuleSwitch("Silent notifications", rule in config.silentNotificationRules) { onRule(RuleType.SILENT_NOTIFICATION, it) }
                    TextButton(onClick = onNotification) { Text("Customize notification disguise") }
                }
            }
        }
    }
}

@Composable
private fun RuleSwitch(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
