package dev.lunyx.veilguard

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import dev.lunyx.veilguard.core.ConfigStore
import dev.lunyx.veilguard.core.PinHasher
import dev.lunyx.veilguard.ui.Hint
import dev.lunyx.veilguard.ui.PinField
import dev.lunyx.veilguard.ui.ScreenScaffold
import dev.lunyx.veilguard.ui.setVeilContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class UninstallProtectionActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setVeilContent { UninstallScreen(onClose = { finish() }) }
    }
}

@Composable
private fun UninstallScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    ScreenScaffold("Allow uninstall", onBack = onClose) {
        Hint("Verify the manager PIN to open a two-minute uninstall window. Device-admin protection is removed first; the system hook then permits VeilGuard's package deletion only until the window closes.")
        PinField(pin, { pin = it; error = null }, "VeilGuard PIN", error)
        Button(
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                scope.launch {
                    val config = ConfigStore.reload()
                    val valid = config.hasPin && withContext(Dispatchers.Default) {
                        PinHasher.verify(pin, config.pinSalt, config.pinHash)
                    }
                    if (!valid) { error = "Incorrect PIN"; return@launch }
                    val synced = ConfigStore.update { it.copy(uninstallAllowUntil = System.currentTimeMillis() + 120_000L) }
                    if (!synced) {
                        Toast.makeText(context, "Could not sync uninstall authorization to system config.", Toast.LENGTH_LONG).show()
                        return@launch
                    }
                    val manager = context.getSystemService(android.content.Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
                    val admin = ComponentName(context, VeilGuardAdminReceiver::class.java)
                    if (manager.isAdminActive(admin)) manager.removeActiveAdmin(admin)
                    Toast.makeText(context, "Uninstall window open for 2 minutes.", Toast.LENGTH_LONG).show()
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                    )
                    onClose()
                }
            }
        ) { Text("Allow uninstall for 2 minutes") }
    }
}
