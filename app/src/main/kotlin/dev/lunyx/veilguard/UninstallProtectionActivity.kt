package dev.lunyx.veilguard

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import dev.lunyx.veilguard.core.ConfigRepository
import dev.lunyx.veilguard.core.PinHasher
import java.util.concurrent.Executors

class UninstallProtectionActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var pin: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(24), dp(28), dp(24), dp(24)); setBackgroundColor(0xFFF5F6FA.toInt())
        }
        page.addView(TextView(this).apply { text = "Temporarily allow uninstall"; textSize = 25f; setTextColor(0xFF1B2031.toInt()); setTypeface(typeface, android.graphics.Typeface.BOLD) })
        page.addView(TextView(this).apply {
            text = "Verify the manager PIN to open a two-minute uninstall window. Device-admin protection is removed first; the system hook then permits VeilGuard's package deletion only until the window expires."
            textSize = 14f; setTextColor(0xFF687087.toInt()); setPadding(0, dp(10), 0, dp(16))
        })
        pin = EditText(this).apply {
            hint = "VeilGuard PIN"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setSingleLine(true); setPadding(dp(14), 0, dp(14), 0)
            background = android.graphics.drawable.GradientDrawable().apply { setColor(-1); cornerRadius = dp(12).toFloat(); setStroke(dp(1), 0xFFE2E5EE.toInt()) }
        }
        page.addView(pin, LinearLayout.LayoutParams(-1, dp(52)))
        page.addView(Button(this).apply { text = "Allow uninstall for 2 minutes"; setOnClickListener { allow() } }, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(14) })
        setContentView(page)
    }

    private fun allow() {
        val entered = pin.text.toString()
        executor.execute {
            val repository = ConfigRepository(this)
            val config = repository.load()
            if (!config.hasPin || !PinHasher.verify(entered, config.pinSalt, config.pinHash)) {
                runOnUiThread { pin.error = "Incorrect PIN" }
                return@execute
            }
            val next = config.copy(uninstallAllowUntil = System.currentTimeMillis() + 120_000L)
            val synced = repository.save(next)
            runOnUiThread {
                if (!synced) {
                    Toast.makeText(this, "Could not sync uninstall authorization to system config.", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                val manager = getSystemService(DEVICE_POLICY_SERVICE) as DevicePolicyManager
                val admin = ComponentName(this, VeilGuardAdminReceiver::class.java)
                if (manager.isAdminActive(admin)) manager.removeActiveAdmin(admin)
                Toast.makeText(this, "Uninstall window open for 2 minutes.", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                finish()
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    override fun onDestroy() { executor.shutdownNow(); super.onDestroy() }
}
