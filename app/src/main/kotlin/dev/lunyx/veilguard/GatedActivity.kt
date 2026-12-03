package dev.lunyx.veilguard

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import dev.lunyx.veilguard.core.ConfigStore
import dev.lunyx.veilguard.ui.VeilGuardTheme
import kotlinx.coroutines.launch

/** Manager screens: content is composed only after the manager session is authenticated. */
abstract class GatedActivity : ComponentActivity() {
    private var unlocked by mutableStateOf(false)
    private var gateBusy = false

    private val gateLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        gateBusy = false
        if (result.resultCode == RESULT_OK && ManagerAuth.isUnlocked()) unlocked = true else finish()
    }

    protected fun setGatedContent(content: @Composable () -> Unit) {
        enableEdgeToEdge()
        ConfigStore.attach(this)
        setContent {
            VeilGuardTheme {
                Surface(Modifier.fillMaxSize()) { if (unlocked) content() }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (isFinishing) return
        if (ManagerAuth.isUnlocked()) {
            unlocked = true
            return
        }
        unlocked = false
        if (gateBusy) return
        gateBusy = true
        lifecycleScope.launch {
            val config = ConfigStore.reload()
            if (!config.hasPin || !config.managerLock) {
                gateBusy = false
                unlocked = true
            } else {
                gateLauncher.launch(Intent(this@GatedActivity, LockActivity::class.java).putExtra(LockActivity.EXTRA_MANAGER, true))
            }
        }
    }
}
