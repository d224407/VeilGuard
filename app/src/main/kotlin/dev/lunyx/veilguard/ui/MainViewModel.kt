package dev.lunyx.veilguard.ui

import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Process
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.lunyx.veilguard.core.AndroidUser
import dev.lunyx.veilguard.core.AppRule
import dev.lunyx.veilguard.core.ConfigStore
import dev.lunyx.veilguard.core.GuardConfig
import dev.lunyx.veilguard.core.RootShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class RuleType { LOCK, HIDE, FREEZE, SCREEN_FREEZE, NOTIFICATION_PRIVACY, SILENT_NOTIFICATION }

data class AppEntry(val packageName: String, val label: String, val isSystem: Boolean)

data class MainUiState(
    val loadingApps: Boolean = true,
    val rootOk: Boolean? = null,
    val users: List<AndroidUser> = emptyList(),
    val userId: Int = 0,
    val apps: List<AppEntry> = emptyList(),
    val query: String = "",
    val showSystem: Boolean = false
)

/** Loads the app list once; later config changes flow through [ConfigStore] without reloading packages. */
class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app: Application get() = getApplication()
    private val prefs = app.getSharedPreferences("veilguard_ui", Context.MODE_PRIVATE)
    private val mutableState = MutableStateFlow(MainUiState(showSystem = prefs.getBoolean("show_system", false)))
    val state: StateFlow<MainUiState> = mutableState
    private val mutableMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = mutableMessages
    private var appsJob: Job? = null
    private val currentUser = Process.myUid() / 100000

    init {
        ConfigStore.attach(app)
        refreshAll()
    }

    fun refreshAll() {
        viewModelScope.launch {
            mutableState.update { it.copy(loadingApps = true) }
            val (rooted, users) = withContext(Dispatchers.IO) { RootShell.hasRoot() to RootShell.listUsers() }
            ConfigStore.reload()
            var list = users
            if (list.none { it.id == currentUser }) list = listOf(AndroidUser(currentUser, "Current user")) + list
            list = list.sortedBy { it.id }
            val selected = mutableState.value.userId.takeIf { id -> list.any { it.id == id } }
                ?: list.firstOrNull { it.id == currentUser }?.id ?: list.first().id
            mutableState.update { it.copy(rootOk = rooted, users = list, userId = selected) }
            loadApps(selected)
        }
    }

    /** Cheap: only the config is re-read, and not more often than every few seconds. */
    fun onResumed() {
        viewModelScope.launch { ConfigStore.reload(minIntervalMs = 3000) }
    }

    fun selectUser(userId: Int) {
        if (userId == mutableState.value.userId) return
        mutableState.update { it.copy(userId = userId, apps = emptyList()) }
        loadApps(userId)
    }

    fun setQuery(query: String) = mutableState.update { it.copy(query = query) }

    fun setShowSystem(show: Boolean) {
        prefs.edit().putBoolean("show_system", show).apply()
        mutableState.update { it.copy(showSystem = show) }
    }

    private fun loadApps(userId: Int) {
        appsJob?.cancel()
        appsJob = viewModelScope.launch {
            mutableState.update { it.copy(loadingApps = true) }
            val entries = withContext(Dispatchers.IO) {
                val pm = app.packageManager
                var (all, third) = RootShell.listPackagesWithKind(userId)
                if (all.isEmpty() && userId == currentUser) {
                    @Suppress("DEPRECATION")
                    val installed = runCatching { pm.getInstalledApplications(0) }.getOrDefault(emptyList())
                    all = installed.map { it.packageName }.distinct().sorted()
                    third = installed.filter { it.flags and ApplicationInfo.FLAG_SYSTEM == 0 }.map { it.packageName }.toSet()
                }
                all.filter { it != app.packageName && runCatching { AppRule(userId, it) }.isSuccess }
                    .map { pkg ->
                        val label = runCatching {
                            @Suppress("DEPRECATION")
                            pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString()
                        }.getOrDefault(pkg)
                        AppEntry(pkg, label, pkg !in third)
                    }
                    .sortedBy { it.label.lowercase() }
            }
            mutableState.update { if (it.userId == userId) it.copy(apps = entries, loadingApps = false) else it }
        }
    }

    private fun GuardConfig.withRule(type: RuleType, rule: AppRule, enabled: Boolean): GuardConfig {
        fun Set<AppRule>.toggled() = if (enabled) this + rule else this - rule
        return when (type) {
            RuleType.LOCK -> copy(lockRules = lockRules.toggled())
            RuleType.HIDE -> copy(hiddenRules = hiddenRules.toggled())
            RuleType.SCREEN_FREEZE -> copy(screenOffFreezeRules = screenOffFreezeRules.toggled())
            RuleType.NOTIFICATION_PRIVACY -> copy(notificationPrivacyRules = notificationPrivacyRules.toggled())
            RuleType.SILENT_NOTIFICATION -> copy(silentNotificationRules = silentNotificationRules.toggled())
            RuleType.FREEZE -> this
        }
    }

    fun setRule(packageName: String, type: RuleType, enabled: Boolean) {
        val rule = AppRule(mutableState.value.userId, packageName)
        if (type == RuleType.FREEZE) {
            viewModelScope.launch { setFreeze(rule, enabled) }
            return
        }
        ConfigStore.applyLocal { it.withRule(type, rule, enabled) }
        viewModelScope.launch {
            val synced = ConfigStore.update { it.withRule(type, rule, enabled) }
            if (!synced) mutableMessages.tryEmit("Saved locally, but root config sync failed.")
        }
    }

    private suspend fun setFreeze(rule: AppRule, enabled: Boolean) {
        val current = ConfigStore.reload()
        val wasDisabled = rule in current.freezeOriginallyDisabledRules ||
            (enabled && withContext(Dispatchers.IO) { RootShell.isPackageDisabled(rule.userId, rule.packageName) })
        val wasManagedFrozen = rule in current.frozenRules && rule !in current.freezeOriginallyDisabledRules
        val result = withContext(Dispatchers.IO) {
            when {
                enabled && wasDisabled -> RootShell.Result(0, "Package was already disabled; preserving its original state")
                enabled -> RootShell.freeze(rule.userId, rule.packageName)
                rule in current.freezeOriginallyDisabledRules -> RootShell.Result(0, "Preserved the package's pre-existing disabled state")
                else -> RootShell.unfreeze(rule.userId, rule.packageName)
            }
        }
        if (!result.ok) {
            mutableMessages.tryEmit("Package operation failed: ${result.output}")
            return
        }
        val frozeNow = enabled && !wasDisabled
        val unfrozeNow = !enabled && wasManagedFrozen
        val synced = ConfigStore.update { cfg ->
            cfg.copy(
                frozenRules = if (enabled) cfg.frozenRules + rule else cfg.frozenRules - rule,
                freezeOriginallyDisabledRules = when {
                    enabled && wasDisabled -> cfg.freezeOriginallyDisabledRules + rule
                    !enabled -> cfg.freezeOriginallyDisabledRules - rule
                    else -> cfg.freezeOriginallyDisabledRules
                }
            )
        }
        if (synced) return
        val message = withContext(Dispatchers.IO) {
            when {
                frozeNow -> "Config sync failed; freeze rollback ${if (RootShell.unfreeze(rule.userId, rule.packageName).ok) "succeeded" else "failed"}."
                unfrozeNow -> "Config sync failed; restore rollback ${if (RootShell.freeze(rule.userId, rule.packageName).ok) "succeeded" else "failed"}."
                else -> "Saved locally, but root config sync failed."
            }
        }
        if (frozeNow || unfrozeNow) ConfigStore.update { current }
        mutableMessages.tryEmit(message)
    }

    fun syncRules() {
        viewModelScope.launch {
            val synced = ConfigStore.update { it }
            mutableMessages.tryEmit(if (synced) "Rules synced to system config." else "Root config sync failed. Check su access.")
        }
    }

    fun restoreAllFrozen() {
        viewModelScope.launch {
            val current = ConfigStore.reload()
            val managed = current.frozenRules - current.freezeOriginallyDisabledRules
            val restored = mutableSetOf<AppRule>()
            val failed = mutableSetOf<AppRule>()
            withContext(Dispatchers.IO) {
                managed.forEach { rule ->
                    if (RootShell.unfreeze(rule.userId, rule.packageName).ok) restored += rule else failed += rule
                }
            }
            val synced = ConfigStore.update {
                it.copy(
                    frozenRules = failed,
                    freezeOriginallyDisabledRules = it.freezeOriginallyDisabledRules intersect failed
                )
            }
            if (!synced) {
                val rollbackFailures = withContext(Dispatchers.IO) {
                    restored.filterNot { RootShell.freeze(it.userId, it.packageName).ok }
                }
                ConfigStore.update { current }
                mutableMessages.tryEmit(
                    if (rollbackFailures.isEmpty()) "Config sync failed; restored packages were re-frozen."
                    else "Config sync failed; ${rollbackFailures.size} package(s) could not be re-frozen."
                )
                return@launch
            }
            mutableMessages.tryEmit(
                if (failed.isNotEmpty()) "Could not restore ${failed.size} package(s)."
                else "All tracked frozen apps restored. Previously disabled packages were left disabled."
            )
        }
    }
}
