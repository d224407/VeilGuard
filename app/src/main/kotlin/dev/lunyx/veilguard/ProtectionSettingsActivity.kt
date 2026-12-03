package dev.lunyx.veilguard

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import dev.lunyx.veilguard.core.ConfigRepository
import dev.lunyx.veilguard.core.GuardConfig
import java.util.concurrent.Executors

class ProtectionSettingsActivity : GatedActivity() {
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var repository: ConfigRepository
    private lateinit var page: LinearLayout
    private var config = GuardConfig()
    private var refreshing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = ConfigRepository(this)
        page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(20), dp(20), dp(30)); setBackgroundColor(0xFFF5F6FA.toInt()) }
        setContentView(ScrollView(this).apply { addView(page) })
        loadAndRender()
    }

    private fun loadAndRender() {
        executor.execute {
            val loaded = repository.load()
            runOnUiThread { config = loaded; render() }
        }
    }

    private fun render() {
        refreshing = true
        page.removeAllViews()
        page.addView(label("Protection settings", 26, 0xFF1B2031.toInt(), true))
        page.addView(label("Free features only. No account, subscription, license server, or remote activation.", 13, 0xFF687087.toInt()).apply { setPadding(0, dp(7), 0, dp(14)) })
        page.addView(section("Authentication"))
        page.addView(action("Change manager PIN") { startActivity(Intent(this, PinSetupActivity::class.java)) })
        page.addView(action("Set or remove unlock pattern") { startActivity(Intent(this, PatternSetupActivity::class.java)) })
        page.addView(toggle("Use enrolled device biometrics", config.biometricEnabled) { enabled ->
            if (enabled && Build.VERSION.SDK_INT < 28) {
                Toast.makeText(this, "BiometricPrompt requires Android 9 or newer.", Toast.LENGTH_LONG).show(); render(); return@toggle
            }
            save(config.copy(biometricEnabled = enabled))
        })
        page.addView(label("Designated fingerprint IDs (optional)", 14, 0xFF31384F.toInt(), true).apply { setPadding(0, dp(10), 0, dp(5)) })
        page.addView(label("Use diagnostics after authenticating with each desired finger to read its ID. Enter one or two IDs below. Leave both at 0 to accept any device biometric.", 12, 0xFF777F94.toInt()).apply { setPadding(0, 0, 0, dp(8)) })
        val fingerprintIdFields = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val fingerprintIdOne = EditText(this).apply {
            hint = "Fingerprint ID 1"; textSize = 14f; setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(if (config.allowedFingerprintId1 == 0) "" else config.allowedFingerprintId1.toString())
            setPadding(dp(12), 0, dp(12), 0)
            background = android.graphics.drawable.GradientDrawable().apply { setColor(-1); cornerRadius = dp(10).toFloat(); setStroke(dp(1), 0xFFE2E5EE.toInt()) }
        }
        val fingerprintIdTwo = EditText(this).apply {
            hint = "Fingerprint ID 2"; textSize = 14f; setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(if (config.allowedFingerprintId2 == 0) "" else config.allowedFingerprintId2.toString())
            setPadding(dp(12), 0, dp(12), 0)
            background = android.graphics.drawable.GradientDrawable().apply { setColor(-1); cornerRadius = dp(10).toFloat(); setStroke(dp(1), 0xFFE2E5EE.toInt()) }
        }
        fingerprintIdFields.addView(fingerprintIdOne, LinearLayout.LayoutParams(0, dp(48), 1f))
        fingerprintIdFields.addView(fingerprintIdTwo, LinearLayout.LayoutParams(0, dp(48), 1f).apply { leftMargin = dp(8) })
        page.addView(fingerprintIdFields)
        page.addView(action("Save designated fingerprint IDs") {
            val firstText = fingerprintIdOne.text.toString().trim()
            val secondText = fingerprintIdTwo.text.toString().trim()
            val first = if (firstText.isBlank()) 0 else firstText.toIntOrNull()
            val second = if (secondText.isBlank()) 0 else secondText.toIntOrNull()
            if (first == null || second == null || first < 0 || second < 0) {
                Toast.makeText(this, "Fingerprint IDs must be non-negative integers.", Toast.LENGTH_LONG).show()
            } else {
                save(config.copy(allowedFingerprintId1 = first, allowedFingerprintId2 = second))
            }
        })
        page.addView(toggle("Require authentication to open VeilGuard", config.managerLock) { enabled -> save(config.copy(managerLock = enabled)) })
        page.addView(toggle("Relock protected apps when screen turns off", config.relockOnScreenOff) { enabled -> save(config.copy(relockOnScreenOff = enabled)) })

        page.addView(section("Application visibility"))
        page.addView(toggle("Hide protected apps from supported Settings, usage, battery and network pages", config.hideFromSettings) { enabled -> save(config.copy(hideFromSettings = enabled)) })
        page.addView(toggle("Hide protected apps from share/open-with targets", config.hideFromShare) { enabled -> save(config.copy(hideFromShare = enabled)) })
        page.addView(toggle("Hide protected apps from Recents", config.hideRecents) { enabled -> save(config.copy(hideRecents = enabled)) })
        page.addView(toggle("Hide VeilGuard launcher icon", config.selfHidden) { enabled -> setSelfHidden(enabled) })
        page.addView(label("Recovery: dial *#*#6688#*#* (where supported), or open veilguard://recover. Authenticate to restore the VeilGuard launcher icon.", 12, 0xFF777F94.toInt()).apply { setPadding(0, dp(5), 0, dp(10)) })

        page.addView(section("Screen-off automation"))
        page.addView(toggle("Freeze selected apps while the screen is off", config.freezeOnScreenOff) { enabled ->
            if (enabled && config.screenOffFreezeRules.isEmpty()) {
                Toast.makeText(this, "First select Screen Freeze on one or more app cards.", Toast.LENGTH_LONG).show(); render(); return@toggle
            }
            val next = config.copy(freezeOnScreenOff = enabled)
            save(next) { syncAutomationServices(next) }
        })
        page.addView(label("Delay: ${config.freezeDelayMinutes} minutes", 13, 0xFF687087.toInt()).apply { setPadding(0, dp(7), 0, dp(4)) })
        val delays = listOf(0, 1, 3, 5, 10, 15, 30, 60)
        val delayRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        delays.forEach { delay ->
            delayRow.addView(Button(this).apply {
                text = if (delay == 0) "Now" else "${delay}m"
                isAllCaps = false
                alpha = if (config.freezeDelayMinutes == delay) 1f else 0.55f
                setOnClickListener { save(config.copy(freezeDelayMinutes = delay)) }
            }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(3) })
        }
        page.addView(delayRow)
        page.addView(label("Only packages selected with Screen Freeze are affected. VeilGuard records which packages it disabled and restores only those packages when the screen wakes.", 12, 0xFF777F94.toInt()).apply { setPadding(0, dp(7), 0, dp(10)) })

        page.addView(section("Edge drawers"))
        page.addView(toggle("Enable bottom-corner edge gestures", config.edgeGesturesEnabled) { enabled ->
            if (enabled && !Settings.canDrawOverlays(this)) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                Toast.makeText(this, "Grant VeilGuard display-over-other-apps permission, then enable gestures again.", Toast.LENGTH_LONG).show()
                render(); return@toggle
            }
            val next = config.copy(edgeGesturesEnabled = enabled)
            save(next) { syncAutomationServices(next) }
        })
        page.addView(label("Swipe inward from the lower-left corner for hidden apps, or from the lower-right corner for frozen apps.", 12, 0xFF777F94.toInt()).apply { setPadding(0, dp(5), 0, dp(10)) })

        page.addView(section("Uninstall protection"))
        page.addView(toggle("Require authentication before removing VeilGuard", config.preventUninstall) { enabled ->
            if (enabled) requestDeviceAdmin() else disableDeviceAdminAndSave()
        })
        page.addView(action("Temporarily allow uninstall (2 minutes)") { startActivity(Intent(this, UninstallProtectionActivity::class.java)) })
        page.addView(label("Protection combines Android Device Admin with a system-process package-manager hook. An administrator can still recover the app through the authenticated uninstall window or by disabling device-admin protection manually.", 12, 0xFF777F94.toInt()).apply { setPadding(0, dp(6), 0, dp(10)) })

        page.addView(section("Diagnostics"))
        page.addView(action("Open diagnostics dashboard") { startActivity(Intent(this, DiagnosticsActivity::class.java)) })
        page.addView(section("About"))
        page.addView(label("VeilGuard ${versionName()} · LSPosed / Xposed API 82 · Android 8.0+\nThe system hooks are ROM- and Android-version-dependent. Missing internal methods are skipped independently; verify each enabled feature on the target device.", 12, 0xFF777F94.toInt()))
        refreshing = false
    }

    private fun setSelfHidden(enabled: Boolean) {
        if (enabled && !config.hasPin) {
            Toast.makeText(this, "Set a PIN before hiding the launcher icon.", Toast.LENGTH_LONG).show()
            render()
            startActivity(Intent(this, PinSetupActivity::class.java))
            return
        }
        val next = config.copy(selfHidden = enabled)
        save(next) {
            packageManager.setComponentEnabledSetting(
                ComponentName(this, MainActivity::class.java),
                if (enabled) android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                else android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                android.content.pm.PackageManager.DONT_KILL_APP
            )
            if (enabled) Toast.makeText(this, "Launcher icon hidden. Dial *#*#6688#*#* or open veilguard://recover to restore it.", Toast.LENGTH_LONG).show()
        }
    }

    private fun requestDeviceAdmin() {
        if (!config.hasPin) {
            Toast.makeText(this, "Set a PIN before enabling uninstall protection.", Toast.LENGTH_LONG).show()
            render()
            startActivity(Intent(this, PinSetupActivity::class.java))
            return
        }
        val component = ComponentName(this, VeilGuardAdminReceiver::class.java)
        val manager = getSystemService(DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (manager.isAdminActive(component)) {
            save(config.copy(preventUninstall = true)); return
        }
        val request = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
            putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, component)
            putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Protect VeilGuard from accidental uninstall. A two-minute authenticated removal window remains available.")
        }
        startActivityForResult(request, REQUEST_ADMIN)
    }

    @Deprecated("The Device Admin activity result API remains compatible with all supported Android versions.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_ADMIN) {
            val component = ComponentName(this, VeilGuardAdminReceiver::class.java)
            val active = (getSystemService(DEVICE_POLICY_SERVICE) as DevicePolicyManager).isAdminActive(component)
            if (active) save(config.copy(preventUninstall = true)) else { Toast.makeText(this, "Device Admin was not enabled.", Toast.LENGTH_LONG).show(); render() }
        }
    }

    private fun disableDeviceAdminAndSave() {
        val manager = getSystemService(DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val component = ComponentName(this, VeilGuardAdminReceiver::class.java)
        if (manager.isAdminActive(component)) manager.removeActiveAdmin(component)
        save(config.copy(preventUninstall = false, uninstallAllowUntil = 0L))
    }

    private fun save(next: GuardConfig, after: (() -> Unit)? = null) {
        if (refreshing) return
        config = next
        executor.execute {
            val synced = repository.save(next)
            runOnUiThread {
                if (!synced) Toast.makeText(this, "Saved locally, but the root config could not be updated.", Toast.LENGTH_LONG).show()
                after?.invoke()
                render()
            }
        }
    }

    private fun syncAutomationServices(next: GuardConfig) {
        if (next.freezeOnScreenOff) {
            val service = Intent(this, ScreenOffFreezeService::class.java)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(service) else startService(service)
        } else stopService(Intent(this, ScreenOffFreezeService::class.java))
        if (next.edgeGesturesEnabled) {
            val service = Intent(this, EdgeGestureService::class.java)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(service) else startService(service)
        } else stopService(Intent(this, EdgeGestureService::class.java))
    }

    private fun section(text: String) = label(text.uppercase(), 12, 0xFF5965D8.toInt(), true).apply { setPadding(0, dp(20), 0, dp(8)) }
    private fun label(text: String, size: Int, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text; textSize = size.toFloat(); setTextColor(color); if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }
    private fun toggle(text: String, checked: Boolean, changed: (Boolean) -> Unit) = Switch(this).apply {
        this.text = text; textSize = 14f; isChecked = checked; setPadding(dp(12), dp(8), dp(12), dp(8))
        background = android.graphics.drawable.GradientDrawable().apply { setColor(-1); cornerRadius = dp(12).toFloat() }
        setOnCheckedChangeListener { _, enabled -> if (!refreshing) changed(enabled) }
    }.also { /* returned as a real interactive switch */ }
    private fun action(text: String, click: () -> Unit) = Button(this).apply { this.text = text; isAllCaps = false; setOnClickListener { click() } }
    private fun versionName(): String = runCatching {
        packageManager.getPackageInfo(packageName, 0).versionName
    }.getOrNull().orEmpty()

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onResume() { super.onResume(); if (::page.isInitialized && !refreshing) loadAndRender() }
    override fun onDestroy() { executor.shutdownNow(); super.onDestroy() }
    companion object { private const val REQUEST_ADMIN = 4201 }
}
