package dev.lunyx.veilguard.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.nestedscroll.nestedScroll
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
            LargeFlexibleTopAppBar(
                title = { Text("VeilGuard") },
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
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            item(key = "status") { StatusCard(ui, config, onOpenPin) }
            item(key = "actions") {
                FlowRow(
                    Modifier.padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    VeilTonalButton(onClick = vm::syncRules) { Text("Sync rules") }
                    VeilOutlinedButton(onClick = { onOpenDrawer("hidden") }) { Text("Hidden apps") }
                    VeilOutlinedButton(onClick = { onOpenDrawer("frozen") }) { Text("Frozen apps") }
                    VeilTextButton(onClick = { confirmRestore = true }) { Text("Restore frozen") }
                }
            }
            if (ui.users.size > 1) {
                item(key = "profiles") {
                    LazyRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                Column(Modifier.padding(top = 10.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextField(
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
                        shape = CircleShape,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            disabledIndicatorColor = Color.Transparent,
                            errorIndicatorColor = Color.Transparent
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        FilterChip(
                            selected = ui.showSystem,
                            onClick = { vm.setShowSystem(!ui.showSystem) },
                            label = { Text("Show system apps") },
                            leadingIcon = if (ui.showSystem) ({ Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }) else null
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            "${visible.size} apps",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            if (ui.loadingApps && ui.apps.isEmpty()) {
                item(key = "loading") {
                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }
                }
            } else if (visible.isEmpty()) {
                item(key = "empty") { Hint("No applications found for this profile.") }
            }
            itemsIndexed(visible, key = { _, entry -> entry.packageName }) { index, entry ->
                val rule = remember(ui.userId, entry.packageName) { AppRule(ui.userId, entry.packageName) }
                AppRow(
                    entry = entry,
                    config = config,
                    rule = rule,
                    shape = segmentShape(index, visible.size),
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
    val problem = ui.rootOk == false
    val container = if (problem) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer
    val onContainer = if (problem) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer
    Surface(
        color = container,
        contentColor = onContainer,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (ui.rootOk == null) {
                    LoadingIndicator(Modifier.size(64.dp))
                } else {
                    ShapeBadge(
                        size = 64.dp,
                        container = if (problem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    ) {
                        Icon(
                            if (problem) Icons.Filled.Warning else Icons.Filled.Lock,
                            contentDescription = null,
                            tint = if (problem) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        when {
                            ui.rootOk == null -> "Checking root access…"
                            problem -> "Root unavailable"
                            !config.hasPin -> "PIN not set"
                            else -> "Protection active"
                        },
                        style = MaterialTheme.typography.titleLargeEmphasized
                    )
                    Text(
                        when {
                            problem -> "Grant su access to publish and manage rules."
                            !config.hasPin -> "Set a PIN to activate app locking."
                            else -> "${config.lockRules.size} locked · ${config.hiddenRules.size} hidden · ${config.frozenRules.size} frozen · " +
                                "${config.notificationPrivacyRules.size} masked"
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            VeilButton(onClick = onOpenPin) { Text(if (config.hasPin) "Change PIN" else "Set PIN") }
        }
    }
}

@Composable
private fun AppRow(
    entry: AppEntry,
    config: GuardConfig,
    rule: AppRule,
    shape: Shape,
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
    val motion = MaterialTheme.motionScheme
    SegmentCard(shape = shape, onClick = onToggleExpand) {
        Column {
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                AppIconImage(entry.packageName)
                Column(Modifier.weight(1f)) {
                    Text(entry.label, style = MaterialTheme.typography.titleMediumEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (tags.isEmpty()) entry.packageName else tags.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (tags.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                VeilSwitch(rule in config.lockRules) { onRule(RuleType.LOCK, it) }
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(motion.defaultSpatialSpec()) + fadeIn(motion.defaultEffectsSpec()),
                exit = shrinkVertically(motion.defaultSpatialSpec()) + fadeOut(motion.defaultEffectsSpec())
            ) {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RuleChip("Hide", rule in config.hiddenRules) { onRule(RuleType.HIDE, it) }
                        RuleChip("Freeze", rule in config.frozenRules) { onRule(RuleType.FREEZE, it) }
                        RuleChip("Freeze when screen off", rule in config.screenOffFreezeRules) { onRule(RuleType.SCREEN_FREEZE, it) }
                        RuleChip("Mask notifications", rule in config.notificationPrivacyRules) { onRule(RuleType.NOTIFICATION_PRIVACY, it) }
                        RuleChip("Silent", rule in config.silentNotificationRules) { onRule(RuleType.SILENT_NOTIFICATION, it) }
                    }
                    VeilTextButton(onClick = onNotification) { Text("Notification disguise") }
                }
            }
        }
    }
}

@Composable
private fun RuleChip(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    FilterChip(
        selected = checked,
        onClick = { onChange(!checked) },
        label = { Text(title) },
        leadingIcon = if (checked) ({ Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }) else null
    )
}
