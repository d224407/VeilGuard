package dev.lunyx.veilguard

import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import dev.lunyx.veilguard.core.ConfigRepository
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import dev.lunyx.veilguard.core.GuardConfig
import dev.lunyx.veilguard.core.GuardConfigCodec
import dev.lunyx.veilguard.core.PatternHasher
import dev.lunyx.veilguard.core.PinHasher
import dev.lunyx.veilguard.core.RootShell
import java.util.concurrent.Executors
import java.util.UUID

class LockActivity : BaseActivity() {
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var pinInput: EditText
    private lateinit var titleText: TextView
    private lateinit var detailText: TextView
    private lateinit var patternView: PatternView
    private lateinit var pinButton: Button
    private lateinit var biometricButton: Button
    private var challenge: String = ""
    private var targetPackage: String = ""
    private var recoveryMode = false
    private var managerMode = false
    private var configReady = false
    private var loadedConfig: GuardConfig? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val authPreferences by lazy { getSharedPreferences("veilguard_auth", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(24), dp(28), dp(24))
            setBackgroundColor(0xFFF5F6FA.toInt())
        }
        titleText = TextView(this).apply {
            text = "VeilGuard"
            textSize = 29f
            setTextColor(0xFF1B2031.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        detailText = TextView(this).apply {
            text = "Authentication required"
            textSize = 15f
            setTextColor(0xFF687087.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(14))
        }
        patternView = PatternView(this)
        pinInput = EditText(this).apply {
            hint = "Enter PIN"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            textSize = 19f
            gravity = Gravity.CENTER
            setSingleLine(true)
            setPadding(dp(14), 0, dp(14), 0)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(android.graphics.Color.WHITE)
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), 0xFFE1E4ED.toInt())
            }
        }
        pinButton = Button(this).apply {
            text = "Unlock with PIN"
            setOnClickListener { authenticatePin() }
        }
        val patternButton = Button(this).apply {
            text = "Unlock with pattern"
            setOnClickListener { authenticatePattern() }
        }
        patternView.onPatternComplete = { pattern ->
            if (pattern.size >= 4) detailText.text = "Pattern captured · tap Unlock with pattern"
            else detailText.text = "Connect at least four points"
        }
        page.addView(titleText, fieldParams(height = 48))
        page.addView(detailText, fieldParams(height = -2, top = 6))
        page.addView(patternView, LinearLayout.LayoutParams(-1, dp(220)))
        page.addView(patternButton, fieldParams(height = 50, top = 6))
        page.addView(pinInput, fieldParams(height = 54, top = 16))
        page.addView(pinButton, fieldParams(height = 50, top = 8))
        biometricButton = Button(this).apply {
            text = "Use device biometrics"
            visibility = View.GONE
            setOnClickListener { authenticateBiometric() }
        }
        page.addView(biometricButton, fieldParams(height = 48, top = 8))
        page.addView(TextView(this).apply {
            text = "Authentication is verified locally on this device."
            textSize = 11f
            setTextColor(0xFF9298AA.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, 0)
        }, fieldParams(height = -2, top = 8))
        setContentView(page)
        applyChallenge(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyChallenge(intent)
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
        pinInput.isEnabled = true
        pinInput.text?.clear()
        patternView.clearPattern()
        detailText.text = when {
            recoveryMode -> "Enter your VeilGuard PIN to restore the launcher icon"
            managerMode -> "Authenticate to open VeilGuard"
            else -> "Unlock $label to continue"
        }
        executor.execute {
            val config = if (managerMode) runCatching { ConfigRepository(applicationContext).load() }.getOrNull()
            else RootShell.readConfig()?.let { runCatching { GuardConfigCodec.decode(it) }.getOrNull() }
            runOnUiThread {
                loadedConfig = config
                configReady = config?.hasPin == true
                val configured = configReady
                patternView.visibility = if (config?.hasPattern == true) View.VISIBLE else View.GONE
                pageButtonVisibility(patternView, config?.hasPattern == true)
                biometricButton.visibility = if (config?.biometricEnabled == true && Build.VERSION.SDK_INT >= 28) View.VISIBLE else View.GONE
                pinInput.visibility = View.VISIBLE
                pinButton.visibility = View.VISIBLE
                if (!configured) {
                    detailText.text = "VeilGuard has no synchronized PIN. Open the manager and configure one."
                    pinInput.isEnabled = false
                    pinButton.isEnabled = false
                } else {
                    pinButton.isEnabled = true
                }
            }
        }
    }

    private fun pageButtonVisibility(view: View, visible: Boolean) {
        // The pattern action is the first button immediately following PatternView.
        val parent = view.parent as? ViewGroup ?: return
        val index = parent.indexOfChild(view)
        if (index >= 0 && index + 1 < parent.childCount) parent.getChildAt(index + 1).visibility = if (visible) View.VISIBLE else View.GONE
    }

    private fun authenticatePin() {
        if (!configReady) return
        if (!canAttempt()) return
        val entered = pinInput.text.toString()
        executor.execute {
            val config = loadedConfig
            val valid = config?.let { it.hasPin && PinHasher.verify(entered, it.pinSalt, it.pinHash) } == true
            runOnUiThread { if (valid) completeAuthentication() else failedAttempt() }
        }
    }

    private fun authenticatePattern() {
        if (!configReady) return
        val config = loadedConfig ?: return
        if (!config.hasPattern) {
            detailText.text = "No pattern is configured. Use your PIN."
            return
        }
        if (!canAttempt()) return
        val pattern = patternView.pattern()
        executor.execute {
            val valid = PatternHasher.verify(pattern, config.patternSalt, config.patternHash)
            runOnUiThread { if (valid) completeAuthentication() else failedAttempt() }
        }
    }

    private fun authenticateBiometric() {
        val config = loadedConfig
        if (!configReady || config?.biometricEnabled != true) {
            detailText.text = "Enable device biometric unlock in VeilGuard settings first."
            return
        }
        if (Build.VERSION.SDK_INT < 28) {
            detailText.text = "BiometricPrompt requires Android 9 or newer."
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
                    detailText.text = "Cannot arm fingerprint-ID verification on this device. Use your PIN."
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
                    pinInput.requestFocus()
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
                                    detailText.text = "This ROM did not expose the matched fingerprint ID. Use your PIN."
                                } else if (fingerprintId in allowedIds) {
                                    completeAuthentication()
                                } else {
                                    failedAttempt()
                                    detailText.text = "Fingerprint ID $fingerprintId is not designated for VeilGuard. Use an allowed finger or your PIN."
                                }
                            }
                        }
                    }
                    override fun onAuthenticationFailed() {
                        detailText.text = "Biometric not recognized. Try again or use your PIN."
                    }
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        executor.execute { RootShell.clearFingerprintCapture() }
                        detailText.text = errString
                    }
                })
        }.onFailure {
            executor.execute { RootShell.clearFingerprintCapture() }
            detailText.text = "Biometric authentication unavailable: ${it.message ?: "unknown error"}"
        }
    }

    private fun canAttempt(): Boolean {
        val blockedUntil = authPreferences.getLong("blocked_until", 0L)
        if (System.currentTimeMillis() < blockedUntil) {
            detailText.text = "Too many attempts. Wait before trying again."
            return false
        }
        return true
    }

    private fun failedAttempt() {
        patternView.clearPattern()
        pinInput.text?.clear()
        val attempts = authPreferences.getInt("attempts", 0) + 1
        if (attempts >= 5) {
            val lockouts = authPreferences.getInt("lockouts", 0)
            val waitMs = (30_000L shl lockouts.coerceAtMost(6)).coerceAtMost(30L * 60_000L)
            val until = System.currentTimeMillis() + waitMs
            authPreferences.edit().putInt("attempts", 0).putInt("lockouts", lockouts + 1).putLong("blocked_until", until).apply()
            detailText.text = "Too many attempts. Authentication paused for ${waitMs / 1000} seconds."
            pinInput.isEnabled = false
            pinButton.isEnabled = false
            mainHandler.postDelayed({
                if (!isFinishing) {
                    pinInput.isEnabled = true
                    pinButton.isEnabled = true
                    detailText.text = when {
                        recoveryMode -> "Enter your VeilGuard PIN to restore the launcher icon"
                        managerMode -> "Authenticate to open VeilGuard"
                        else -> "Unlock $targetPackage to continue"
                    }
                }
            }, waitMs)
        } else {
            authPreferences.edit().putInt("attempts", attempts).apply()
            detailText.text = "Incorrect credential · ${5 - attempts} attempts before cooldown"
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

    private fun fieldParams(height: Int, top: Int = 0) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        if (height == -2) ViewGroup.LayoutParams.WRAP_CONTENT else dp(height)
    ).apply { if (top > 0) topMargin = dp(top) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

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
