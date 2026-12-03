package dev.lunyx.veilguard.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.lunyx.veilguard.core.ConfigStore

/** Edge-to-edge Compose host for screens that do their own authentication. */
fun ComponentActivity.setVeilContent(content: @Composable () -> Unit) {
    enableEdgeToEdge()
    ConfigStore.attach(this)
    setContent {
        VeilGuardTheme {
            Surface(Modifier.fillMaxSize()) { content() }
        }
    }
}
