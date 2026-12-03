package dev.lunyx.veilguard

import android.content.Intent
import android.os.Bundle
import androidx.activity.viewModels
import dev.lunyx.veilguard.ui.MainScreen
import dev.lunyx.veilguard.ui.MainViewModel

class MainActivity : GatedActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
        setGatedContent {
            MainScreen(
                vm = viewModel,
                versionName = version,
                onOpenPin = { startActivity(Intent(this, PinSetupActivity::class.java)) },
                onOpenSettings = { startActivity(Intent(this, ProtectionSettingsActivity::class.java)) },
                onOpenDrawer = { mode ->
                    startActivity(Intent(this, AppDrawerActivity::class.java).putExtra(AppDrawerActivity.EXTRA_MODE, mode))
                },
                onOpenNotification = { userId, pkg, label ->
                    startActivity(Intent(this, NotificationSettingsActivity::class.java).apply {
                        putExtra(NotificationSettingsActivity.EXTRA_PACKAGE, pkg)
                        putExtra(NotificationSettingsActivity.EXTRA_LABEL, label)
                        putExtra(NotificationSettingsActivity.EXTRA_USER, userId)
                    })
                }
            )
        }
    }
}
