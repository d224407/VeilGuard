package dev.lunyx.veilguard

import android.content.Context
import android.os.Bundle
import android.os.Process
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.lunyx.veilguard.core.AppRule
import dev.lunyx.veilguard.core.ConfigStore
import dev.lunyx.veilguard.core.RootShell
import dev.lunyx.veilguard.ui.AppIconImage
import dev.lunyx.veilguard.ui.Hint
import dev.lunyx.veilguard.ui.ScreenScaffold
import dev.lunyx.veilguard.ui.SegmentCard
import dev.lunyx.veilguard.ui.SegmentedGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppDrawerActivity : GatedActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mode = intent.getStringExtra(EXTRA_MODE).orEmpty().takeIf { it == "frozen" } ?: "hidden"
        setGatedContent { DrawerScreen(mode, onClose = { finish() }) }
    }

    companion object {
        const val EXTRA_MODE = "dev.lunyx.veilguard.extra.DRAWER_MODE"
    }
}

@Composable
private fun DrawerScreen(mode: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val userId = Process.myUid() / 100000
    var rules by remember { mutableStateOf<List<AppRule>?>(null) }
    LaunchedEffect(mode) {
        val config = ConfigStore.reload()
        val source = if (mode == "frozen") config.frozenRules else config.hiddenRules
        rules = source.filter { it.userId == userId }.sortedBy { it.packageName }
    }

    fun open(rule: AppRule) {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                val now = ConfigStore.reload()
                if (mode != "frozen") return@withContext RootShell.launchPackage(rule.userId, rule.packageName)
                if (rule in now.freezeOriginallyDisabledRules) {
                    val synced = ConfigStore.update {
                        it.copy(
                            frozenRules = it.frozenRules - rule,
                            freezeOriginallyDisabledRules = it.freezeOriginallyDisabledRules - rule
                        )
                    }
                    return@withContext if (synced) {
                        RootShell.Result(2, "This app was already disabled before VeilGuard managed it. Its disabled state was preserved; enable it in Android Settings to use it.")
                    } else RootShell.Result(127, "Could not synchronize the configuration. The existing disabled state was left untouched.")
                }
                val restored = RootShell.unfreeze(rule.userId, rule.packageName)
                if (!restored.ok) return@withContext restored
                if (ConfigStore.update { it.copy(frozenRules = it.frozenRules - rule) }) {
                    RootShell.launchPackage(rule.userId, rule.packageName)
                } else {
                    val rollback = RootShell.freeze(rule.userId, rule.packageName)
                    ConfigStore.update { now }
                    RootShell.Result(127, "Could not synchronize the config; app re-freeze ${if (rollback.ok) "succeeded" else "failed"}.")
                }
            }
            if (!result.ok) Toast.makeText(context, result.output, Toast.LENGTH_LONG).show() else onClose()
        }
    }

    ScreenScaffold(if (mode == "frozen") "Frozen applications" else "Hidden applications", onBack = onClose) {
        val list = rules
        when {
            list == null -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }
            list.isEmpty() -> Hint("No applications in this drawer.")
            else -> SegmentedGroup {
                list.forEach { rule ->
                    item { shape ->
                        val label = remember(rule.packageName) { appLabel(context, rule.packageName) }
                        SegmentCard(shape = shape, onClick = { open(rule) }) {
                            Row(
                                Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                AppIconImage(rule.packageName)
                                Column(Modifier.weight(1f)) {
                                    Text(label, style = MaterialTheme.typography.titleMediumEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (label != rule.packageName) {
                                        Text(
                                            rule.packageName,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Suppress("DEPRECATION")
private fun appLabel(context: Context, packageName: String): String = runCatching {
    val pm = context.packageManager
    pm.getApplicationInfo(packageName, 0).loadLabel(pm).toString()
}.getOrDefault(packageName)
