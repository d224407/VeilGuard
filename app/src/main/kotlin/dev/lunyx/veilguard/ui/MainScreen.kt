package dev.lunyx.veilguard.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.TopAppBar
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lunyx.veilguard.core.AppRule
import dev.lunyx.veilguard.core.ConfigStore
import dev.lunyx.veilguard.core.GuardConfig

private enum class AppFilter(val label: String) { ALL("All"), LOCKED("Locked"), HIDDEN("Hidden"), FROZEN("Frozen") }

private fun GuardConfig.rulesFor(filter: AppFilter): Set<AppRule> = when (filter) {
    AppFilter.ALL -> emptySet()
    AppFilter.LOCKED -> lockRules
    AppFilter.HIDDEN -> hiddenRules
    AppFilter.FROZEN -> frozenRules
}

@Composable
fun MainScreen(
    vm: MainViewModel,
    onOpenPin: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDrawer: (String) -> Unit,
    onOpenNotification: (userId: Int, packageName: String, label: String) -> Unit
) {
    val ui by vm.state.collectAsStateWithLifecycle()
    val config by ConfigStore.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var filter by rememberSaveable { mutableStateOf(AppFilter.ALL) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.onResumed() }

    // Rule filters include system apps so every managed app stays reachable
    val visible = remember(ui.apps, ui.query, ui.showSystem, ui.userId, filter, config) {
        val q = ui.query.trim().lowercase()
        val managed = config.rulesFor(filter).filter { it.userId == ui.userId }.map { it.packageName }.toSet()
        ui.apps.filter { entry ->
            val inFilter = if (filter == AppFilter.ALL) ui.showSystem || !entry.isSystem else entry.packageName in managed
            inFilter && (q.isEmpty() || entry.label.lowercase().contains(q) || entry.packageName.lowercase().contains(q))
        }
    }

    fun setRule(packageName: String, type: RuleType, enabled: Boolean) {
        if (type == RuleType.LOCK && enabled && !config.hasPin) onOpenPin()
        else vm.setRule(packageName, type, enabled)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("VeilGuard") },
                actions = {
                    IconButton(onClick = onOpenSettings) { Icon(Icons.Filled.Settings, contentDescription = "Settings") }
                    MainMenu(vm, ui.showSystem, onOpenDrawer)
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            if (ui.rootOk == false) {
                item(key = "root") { Banner("Root unavailable", "Retry", vm::refreshAll) }
            } else if (ui.rootOk == true && !config.hasPin) {
                item(key = "pin") { Banner("PIN not set", "Set PIN", onOpenPin) }
            }
            item(key = "search") { SearchBar(ui.query, vm::setQuery) }
            item(key = "filters") {
                LazyRow(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(AppFilter.entries, key = { it.name }) { option ->
                        val count = config.rulesFor(option).count { it.userId == ui.userId }
                        FilterChip(
                            selected = filter == option,
                            onClick = { filter = option },
                            label = { Text(if (option == AppFilter.ALL) option.label else "${option.label} $count") }
                        )
                    }
                }
            }
            if (ui.users.size > 1) {
                item(key = "profiles") {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(ui.users, key = { it.id }) { user ->
                            FilterChip(selected = user.id == ui.userId, onClick = { vm.selectUser(user.id) }, label = { Text(user.toString()) })
                        }
                    }
                }
            }
            if (ui.loadingApps && ui.apps.isEmpty()) {
                item(key = "loading") {
                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }
                }
            } else if (visible.isEmpty()) {
                item(key = "empty") { Hint("No apps") }
            }
            itemsIndexed(visible, key = { _, entry -> entry.packageName }) { index, entry ->
                val rule = remember(ui.userId, entry.packageName) { AppRule(ui.userId, entry.packageName) }
                AppRow(
                    entry = entry,
                    tags = ruleTags(config, rule),
                    locked = rule in config.lockRules,
                    shape = segmentShape(index, visible.size),
                    onClick = { selected = entry.packageName },
                    onLock = { setRule(entry.packageName, RuleType.LOCK, it) }
                )
            }
        }
    }

    ui.apps.firstOrNull { it.packageName == selected }?.let { entry ->
        AppSheet(
            entry = entry,
            config = config,
            rule = AppRule(ui.userId, entry.packageName),
            onDismiss = { selected = null },
            onRule = { type, enabled -> setRule(entry.packageName, type, enabled) },
            onNotification = {
                selected = null
                onOpenNotification(ui.userId, entry.packageName, entry.label)
            }
        )
    }
}

@Composable
private fun MainMenu(vm: MainViewModel, showSystem: Boolean, onOpenDrawer: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "More") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            fun pick(action: () -> Unit) { open = false; action() }
            DropdownMenuItem(
                text = { Text("System apps") },
                onClick = { pick { vm.setShowSystem(!showSystem) } },
                trailingIcon = if (showSystem) ({ Icon(Icons.Filled.Check, contentDescription = null) }) else null
            )
            DropdownMenuItem(text = { Text("Reload") }, onClick = { pick(vm::refreshAll) })
            DropdownMenuItem(text = { Text("Sync rules") }, onClick = { pick(vm::syncRules) })
            DropdownMenuItem(text = { Text("Hidden drawer") }, onClick = { pick { onOpenDrawer("hidden") } })
            DropdownMenuItem(text = { Text("Frozen drawer") }, onClick = { pick { onOpenDrawer("frozen") } })
            DropdownMenuItem(text = { Text("Unfreeze all") }, onClick = { pick(vm::restoreAllFrozen) })
        }
    }
}

@Composable
private fun Banner(title: String, action: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.errorContainer,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
    ) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Text(action, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun SearchBar(query: String, onChange: (String) -> Unit) {
    TextField(
        value = query,
        onValueChange = onChange,
        placeholder = { Text("Search apps") },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onChange("") }) { Icon(Icons.Filled.Close, contentDescription = "Clear") }
            }
        },
        singleLine = true,
        shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent
        ),
        modifier = Modifier.fillMaxWidth()
    )
}

private fun ruleTags(config: GuardConfig, rule: AppRule): List<String> = buildList {
    if (rule in config.hiddenRules) add("Hidden")
    if (rule in config.frozenRules) add("Frozen")
    if (rule in config.screenOffFreezeRules) add("Auto freeze")
    if (rule in config.notificationPrivacyRules) add("Masked")
    if (rule in config.silentNotificationRules) add("Silent")
}

@Composable
private fun AppRow(
    entry: AppEntry,
    tags: List<String>,
    locked: Boolean,
    shape: Shape,
    onClick: () -> Unit,
    onLock: (Boolean) -> Unit
) {
    SegmentCard(shape = shape, onClick = onClick) {
        Row(
            Modifier.padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            AppIconImage(entry.packageName, Modifier.size(40.dp))
            Column(Modifier.weight(1f)) {
                Text(entry.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (tags.isEmpty()) entry.packageName else tags.joinToString(" \u00b7 "),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (tags.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconToggleButton(checked = locked, onCheckedChange = onLock) {
                Icon(
                    Icons.Filled.Lock,
                    contentDescription = "Lock ${entry.label}",
                    tint = if (locked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                )
            }
        }
    }
}

@Composable
private fun AppSheet(
    entry: AppEntry,
    config: GuardConfig,
    rule: AppRule,
    onDismiss: () -> Unit,
    onRule: (RuleType, Boolean) -> Unit,
    onNotification: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            AppHeader(entry.packageName, entry.label)
            SegmentedGroup {
                fun toggle(title: String, type: RuleType, rules: Set<AppRule>) {
                    item { SwitchRow(title, rule in rules, { onRule(type, it) }, shape = it) }
                }
                toggle("Lock", RuleType.LOCK, config.lockRules)
                toggle("Hide", RuleType.HIDE, config.hiddenRules)
                toggle("Freeze", RuleType.FREEZE, config.frozenRules)
                toggle("Freeze on screen off", RuleType.SCREEN_FREEZE, config.screenOffFreezeRules)
                toggle("Mask notifications", RuleType.NOTIFICATION_PRIVACY, config.notificationPrivacyRules)
                toggle("Silent notifications", RuleType.SILENT_NOTIFICATION, config.silentNotificationRules)
                item { ActionRow("Notification disguise", onNotification, shape = it) }
            }
        }
    }
}
