package dev.lunyx.veilguard

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.lunyx.veilguard.core.ConfigStore
import dev.lunyx.veilguard.core.PatternHasher
import dev.lunyx.veilguard.core.PinHasher
import dev.lunyx.veilguard.ui.Hint
import dev.lunyx.veilguard.ui.PatternPad
import dev.lunyx.veilguard.ui.PinField
import dev.lunyx.veilguard.ui.ScreenScaffold
import dev.lunyx.veilguard.ui.setVeilContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PatternSetupActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setVeilContent { PatternSetupScreen(onClose = { finish() }) }
    }
}

@Composable
private fun PatternSetupScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var pinError by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("Draw a new pattern") }
    var first by remember { mutableStateOf<List<Int>?>(null) }
    var second by remember { mutableStateOf<List<Int>>(emptyList()) }
    var secondReset by remember { mutableIntStateOf(0) }

    fun finishWith(message: String, synced: Boolean) {
        Toast.makeText(context, if (synced) message else "Saved locally; root sync failed.", Toast.LENGTH_LONG).show()
        if (synced) onClose()
    }

    suspend fun pinValid(): Boolean {
        val current = ConfigStore.reload()
        val ok = current.hasPin && withContext(Dispatchers.Default) { PinHasher.verify(pin, current.pinSalt, current.pinHash) }
        if (!ok) pinError = "Current PIN is incorrect"
        return ok
    }

    ScreenScaffold("Pattern unlock", onBack = onClose) {
        Hint("Verify your PIN, then draw the same pattern twice. At least four points are required. The pattern is stored as a salted PBKDF2 hash. The PIN remains available as recovery authentication.")
        PinField(pin, { pin = it; pinError = null }, "Current manager PIN", pinError)
        Text(status, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("New pattern", style = MaterialTheme.typography.labelLarge)
            PatternPad(Modifier.fillMaxWidth()) { pattern ->
                if (pattern.size < 4) status = "Use at least four points"
                else {
                    first = pattern
                    second = emptyList()
                    secondReset++
                    status = "Pattern recorded. Confirm it below."
                }
            }
            Text("Confirm pattern", style = MaterialTheme.typography.labelLarge)
            PatternPad(Modifier.fillMaxWidth(), resetKey = secondReset) { pattern ->
                second = pattern
                status = if (pattern == first) "Patterns match. Save to enable pattern unlock." else "Patterns do not match. Draw again."
            }
        }
        Button(
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val recorded = first
                if (recorded == null || recorded.size < 4 || second != recorded) {
                    status = "Draw and confirm the same pattern first."
                    return@Button
                }
                scope.launch {
                    if (!pinValid()) return@launch
                    val (salt, hash) = withContext(Dispatchers.Default) { PatternHasher.create(recorded) }
                    finishWith("Pattern saved.", ConfigStore.update { it.copy(patternSalt = salt, patternHash = hash) })
                }
            }
        ) { Text("Save pattern") }
        OutlinedButton(
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                scope.launch {
                    if (!pinValid()) return@launch
                    finishWith("Pattern removed.", ConfigStore.update { it.copy(patternSalt = "", patternHash = "") })
                }
            }
        ) { Text("Remove pattern") }
    }
}
