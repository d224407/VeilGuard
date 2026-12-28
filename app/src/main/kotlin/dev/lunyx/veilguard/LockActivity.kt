package dev.lunyx.veilguard

import dev.lunyx.veilguard.ui.VeilTextButton
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.lunyx.veilguard.core.ConfigRepository
import dev.lunyx.veilguard.core.GuardConfig
import dev.lunyx.veilguard.core.GuardConfigCodec
import dev.lunyx.veilguard.core.PatternHasher
import dev.lunyx.veilguard.core.PinHasher
import dev.lunyx.veilguard.core.RootShell
import dev.lunyx.veilguard.ui.PatternPad
import dev.lunyx.veilguard.ui.PinField
import dev.lunyx.veilguard.ui.ShapeBadge
import dev.lunyx.veilguard.ui.VeilButton
import dev.lunyx.veilguard.ui.VeilTonalButton
import dev.lunyx.veilguard.ui.VeilGuardTheme
import java.util.UUID
import java.util.concurrent.Executors

class LockActivity : ComponentActivity() {
    private val executor = Executors.newSingleThreadExecutor()
    private var challenge: String = ""
    private var targetPackage: String = ""
    private var recoveryMode = false
    private var managerMode = false
    private var loadedConfig: GuardConfig? = null
    private var configReady by mutableStateOf(false)
    private var detail by mutableStateOf("Authentication required")
    private var hasPattern by mutableStateOf(false)
    private var biometricVisible by mutableStateOf(false)
    private var inputEnabled by mutableStateOf(true)
    private var resetKey by mutableIntStateOf(0)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val authPreferences by lazy { getSharedPreferences("veilguard_auth", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        setContent {
            VeilGuardTheme {
                Surface(Modifier.fillMaxSize()) {
                    LockScreen(
                        detail = detail,
                        hasPattern = hasPattern,
                        biometricVisible = biometricVisible,
                        enabled = configReady && inputEnabled,
                        resetKey = resetKey,
                        onPin = ::authenticatePin,
                        onPattern = ::authenticatePattern,
                        onBiometric = ::authenticateBiometric
                    )
                }
            }
        }
        applyChallenge(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyChallenge(intent)
    }

    private fun idleMessage(label: String = targetPackage): String = when {
        recoveryMode -> "Enter your VeilGuard PIN to restore the launcher icon"
        managerMode -> "Authenticate to open VeilGuard"
        else -> "Unlock $label to continue"
    }

    private fun applyChallenge(challengeIntent: Intent) {
        recoveryMode = challengeIntent.getBooleanExtra(EXTRA_RECOVERY, false)
        managerMode = challengeIntent.getBooleanExtra(EXTRA_MANAGER, false)
        challenge = challengeIntent.getStringExtra(EXTRA_CHALLENGE).orEmpty()
        targetPackage = challengeIntent.getStringExtra(EXTRA_PACKAGE).orEmpty()
        val label = challengeIntent.getStringExtra(EXTRA_LABEL).orEmpty().ifBlank { targetPackage }
        if (!recoveryMode && !managerMode && (challenge.isBlank() || targetPackage.isBlank())) {
            finish()
            return
        }
        configReady = false
        inputEnabled = true
        resetKey++
        detail = idleMessage(label)
        executor.execute {
            val config = if (managerMode) runCatching { ConfigRepository(applicationContext).load() }.getOrNull()
            else RootShell.readConfig()?.let { runCatching { GuardConfigCodec.decode(it) }.getOrNull() }
            runOnUiThread {
                loadedConfig = config
                configReady = config?.hasPin == true
                hasPattern = config?.hasPattern == true
                biometricVisible = config?.biometricEnabled == true && Build.VERSION.SDK_INT >= 28
                if (!configReady) detail = "VeilGuard has no synchronized PIN. Open the manager and configure one."
            }
        }
    }

    private fun authenticatePin(entered: String) {
        if (!configReady || !canAttempt()) return
        executor.execute {
            val config = loadedConfig
            val valid = config?.let { it.hasPin && PinHasher.verify(entered, it.pinSalt, it.pinHash) } == true
            runOnUiThread { if (valid) completeAuthentication() else failedAttempt() }
        }
    }

    private fun authenticatePattern(pattern: List<Int>) {
        if (!configReady) return
        val config = loadedConfig ?: return
        if (!config.hasPattern) {
            detail = "No pattern is configured. Use your PIN."
            return
        }
        if (pattern.size < 4) {
            detail = "Connect at least four points"
            resetKey++
            return
        }
        if (!canAttempt()) return
        executor.execute {
            val valid = PatternHasher.verify(pattern, config.patternSalt, config.patternHash)
            runOnUiThread { if (valid) completeAuthentication() else failedAttempt() }
        }
    }

    private fun authenticateBiometric() {
        val config = loadedConfig
        if (!configReady || config?.biometricEnabled != true) {
            detail = "Enable device biometric unlock in VeilGuard settings first."
            return
        }
        if (Build.VERSION.SDK_INT < 28) {
            detail = "BiometricPrompt requires Android 9 or newer."
            return
        }
        if (!canAttempt()) return

        val captureToken = UUID.randomUUID().toString().replace("-", "")
        val allowedIds = setOf(config.allowedFingerprintId1, config.allowedFingerprintId2).filter { it > 0 }.toSet()
        executor.execute {
            val armed = RootShell.armFingerprintCapture(captureToken).ok
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (allowedIds.isNotEmpty() && !armed) {
                    detail = "Cannot arm fingerprint-ID verification on this device. Use your PIN."
                    return@runOnUiThread
                }
                showBiometricPrompt(captureToken, allowedIds)
            }
        }
    }

    private fun showBiometricPrompt(captureToken: String, allowedIds: Set<Int>) {
        runCatching {
            @Suppress("NewApi")
            val prompt = android.hardware.biometrics.BiometricPrompt.Builder(this)
                .setTitle("VeilGuard")
                .setSubtitle("Authenticate to continue")
                .setDescription(
                    if (allowedIds.isEmpty()) "Use an enrolled device biometric. PIN remains available as fallback."
                    else "Only designated fingerprints are accepted. PIN remains available as fallback."
                )
                .setNegativeButton("Use PIN", mainExecutor) { _, _ ->
                    executor.execute { RootShell.clearFingerprintCapture() }
                    
                }
                .build()
            @Suppress("NewApi")
            prompt.authenticate(CancellationSignal(), mainExecutor,
                object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: android.hardware.biometrics.BiometricPrompt.AuthenticationResult) {
                        executor.execute {
                            val fingerprintId = RootShell.readFingerprintCapture(captureToken)
                            runOnUiThread {
                                if (allowedIds.isEmpty()) {
                                    completeAuthentication()
                                } else if (fingerprintId == null) {
                                    detail = "This ROM did not expose the matched fingerprint ID. Use your PIN."
                                } else if (fingerprintId in allowedIds) {
                                    completeAuthentication()
                                } else {
                                    failedAttempt()
                                    detail = "Fingerprint ID $fingerprintId is not designated for VeilGuard. Use an allowed finger or your PIN."
                                }
                            }
                        }
                    }
                    override fun onAuthenticationFailed() {
                        detail = "Biometric not recognized. Try again or use your PIN."
                    }
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        executor.execute { RootShell.clearFingerprintCapture() }
                        detail = errString.toString()
                    }
                })
        }.onFailure {
            executor.execute { RootShell.clearFingerprintCapture() }
            detail = "Biometric authentication unavailable: ${it.message ?: "unknown error"}"
        }
    }

    private fun canAttempt(): Boolean {
        val blockedUntil = authPreferences.getLong("blocked_until", 0L)
        if (System.currentTimeMillis() < blockedUntil) {
            detail = "Too many attempts. Wait before trying again."
            return false
        }
        return true
    }

    private fun failedAttempt() {
        resetKey++
        val attempts = authPreferences.getInt("attempts", 0) + 1
        if (attempts >= 5) {
            val lockouts = authPreferences.getInt("lockouts", 0)
            val waitMs = (30_000L shl lockouts.coerceAtMost(6)).coerceAtMost(30L * 60_000L)
            val until = System.currentTimeMillis() + waitMs
            authPreferences.edit().putInt("attempts", 0).putInt("lockouts", lockouts + 1).putLong("blocked_until", until).apply()
            detail = "Too many attempts. Authentication paused for ${waitMs / 1000} seconds."
            inputEnabled = false
            mainHandler.postDelayed({
                if (!isFinishing) {
                    inputEnabled = true
                    detail = idleMessage()
                }
            }, waitMs)
        } else {
            authPreferences.edit().putInt("attempts", attempts).apply()
            detail = "Incorrect credential · ${5 - attempts} attempts before cooldown"
        }
    }

    private fun completeAuthentication() {
        authPreferences.edit().remove("attempts").remove("lockouts").remove("blocked_until").apply()
        if (managerMode) {
            ManagerAuth.unlock()
            setResult(RESULT_OK)
            finish()
            return
        }
        if (recoveryMode) {
            ManagerAuth.unlock()
            val config = loadedConfig ?: GuardConfig()
            val restored = config.copy(selfHidden = false)
            executor.execute {
                val sync = RootShell.writeConfig(GuardConfigCodec.encode(restored)).ok
                runOnUiThread {
                    packageManager.setComponentEnabledSetting(
                        ComponentName(this, MainActivity::class.java),
                        android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                        android.content.pm.PackageManager.DONT_KILL_APP
                    )
                    Toast.makeText(this, if (sync) "VeilGuard restored." else "Launcher icon restored; config sync failed.", Toast.LENGTH_LONG).show()
                    startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
                    finish()
                }
            }
            return
        }
        val unlock = Intent(ACTION_UNLOCK).apply {
            setPackage("android")
            putExtra(EXTRA_CHALLENGE, challenge)
        }
        sendBroadcast(unlock)
        finish()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        executor.shutdownNow()
        super.onDestroy()
    }

    companion object {
        const val ACTION_UNLOCK = "dev.lunyx.veilguard.action.UNLOCK"
        const val EXTRA_CHALLENGE = "dev.lunyx.veilguard.extra.CHALLENGE"
        const val EXTRA_PACKAGE = "dev.lunyx.veilguard.extra.PACKAGE"
        const val EXTRA_LABEL = "dev.lunyx.veilguard.extra.LABEL"
        const val EXTRA_RECOVERY = "dev.lunyx.veilguard.extra.RECOVERY"
        const val EXTRA_MANAGER = "dev.lunyx.veilguard.extra.MANAGER"
    }
}

@Composable
private fun LockScreen(
    detail: String,
    hasPattern: Boolean,
    biometricVisible: Boolean,
    enabled: Boolean,
    resetKey: Int,
    onPin: (String) -> Unit,
    onPattern: (List<Int>) -> Unit,
    onBiometric: () -> Unit
) {
    var pin by remember(resetKey) { mutableStateOf("") }
    var usePin by remember { mutableStateOf(false) }
    val showPattern = hasPattern && !usePin
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        ShapeBadge(size = 80.dp) {
            Icon(Icons.Filled.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(36.dp))
        }
        Text("VeilGuard", style = MaterialTheme.typography.headlineMediumEmphasized, modifier = Modifier.padding(top = 16.dp))
        Text(
            detail,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(vertical = 12.dp).animateContentSize()
        )
        if (showPattern) {
            PatternPad(Modifier.fillMaxWidth(0.8f), enabled = enabled, resetKey = resetKey, onComplete = onPattern)
        }
        if (!showPattern) {
            PinField(pin, { pin = it }, "PIN", modifier = Modifier.padding(top = 12.dp))
            VeilButton(enabled = enabled && pin.length >= 4, onClick = { onPin(pin) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Text("Unlock")
            }
        }
        if (hasPattern) {
            VeilTextButton(onClick = { usePin = !usePin }) { Text(if (usePin) "Use pattern" else "Use PIN") }
        }
        if (biometricVisible) {
            VeilTonalButton(enabled = enabled, onClick = onBiometric, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Text("Use biometrics")
            }
        }
    }
}
