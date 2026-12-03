package dev.lunyx.veilguard

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lunyx.veilguard.core.ConfigStore
import dev.lunyx.veilguard.core.PinHasher
import dev.lunyx.veilguard.ui.Hint
import dev.lunyx.veilguard.ui.PinField
import dev.lunyx.veilguard.ui.ScreenScaffold
import dev.lunyx.veilguard.ui.setVeilContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PinSetupActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setVeilContent { PinSetupScreen(onClose = { finish() }) }
    }
}

@Composable
private fun PinSetupScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val config by ConfigStore.state.collectAsStateWithLifecycle()
    var old by remember { mutableStateOf("") }
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    var oldError by remember { mutableStateOf<String?>(null) }
    var firstError by remember { mutableStateOf<String?>(null) }
    var secondError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { ConfigStore.reload() }

    ScreenScaffold("Authentication PIN", onBack = onClose) {
        Hint("Choose a numeric PIN between 4 and 12 digits. A salted PBKDF2-HMAC-SHA256 hash is stored in the root-owned system configuration; the PIN itself is never written to disk.")
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (config.hasPin) PinField(old, { old = it; oldError = null }, "Current PIN", oldError)
            PinField(first, { first = it; firstError = null }, "New PIN", firstError)
            PinField(second, { second = it; secondError = null }, "Confirm new PIN", secondError)
            Button(
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    if (first.length !in 4..12) { firstError = "Use 4–12 digits"; return@Button }
                    if (first != second) { secondError = "PINs do not match"; return@Button }
                    busy = true
                    scope.launch {
                        val current = ConfigStore.reload()
                        val valid = !current.hasPin || withContext(Dispatchers.Default) {
                            PinHasher.verify(old, current.pinSalt, current.pinHash)
                        }
                        if (!valid) {
                            oldError = "Current PIN is incorrect"
                            busy = false
                            return@launch
                        }
                        val (salt, hash) = withContext(Dispatchers.Default) { PinHasher.create(first) }
                        val synced = ConfigStore.update { it.copy(pinSalt = salt, pinHash = hash) }
                        Toast.makeText(
                            context,
                            if (synced) "PIN saved and synced." else "PIN saved locally, but root config sync failed.",
                            Toast.LENGTH_LONG
                        ).show()
                        busy = false
                        if (synced) onClose()
                    }
                }
            ) { Text("Save PIN") }
        }
    }
}
