package dev.lunyx.veilguard

import android.app.Activity
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import dev.lunyx.veilguard.core.ConfigRepository
import dev.lunyx.veilguard.core.PinHasher
import java.util.concurrent.Executors

class PinSetupActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var currentPin: EditText
    private lateinit var newPin: EditText
    private lateinit var confirmPin: EditText
    private lateinit var repository: ConfigRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = ConfigRepository(this)
        title = "Authentication PIN"

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(28), dp(24), dp(24))
            setBackgroundColor(0xFFF5F6FA.toInt())
        }
        page.addView(TextView(this).apply {
            text = "Secure VeilGuard"
            textSize = 27f
            setTextColor(0xFF191D2C.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        page.addView(TextView(this).apply {
            text = "Choose a numeric PIN between 4 and 12 digits. A salted PBKDF2-HMAC-SHA256 hash is stored in the root-owned system configuration; the PIN itself is never written to disk."
            textSize = 14f
            setTextColor(0xFF697087.toInt())
            setPadding(0, dp(8), 0, dp(22))
        })
        currentPin = pinField("Current PIN (required when changing an existing PIN)")
        newPin = pinField("New PIN")
        confirmPin = pinField("Confirm new PIN")
        page.addView(currentPin, fieldParams())
        page.addView(newPin, fieldParams(top = 12))
        page.addView(confirmPin, fieldParams(top = 12))
        page.addView(Button(this).apply {
            text = "Save PIN"
            setOnClickListener { savePin() }
        }, fieldParams(top = 20))
        setContentView(page)

        executor.execute {
            val hasPin = repository.load().hasPin
            runOnUiThread { currentPin.visibility = if (hasPin) android.view.View.VISIBLE else android.view.View.GONE }
        }
    }

    private fun savePin() {
        val old = currentPin.text.toString()
        val first = newPin.text.toString()
        val second = confirmPin.text.toString()
        if (first.length !in 4..12 || !first.all(Char::isDigit)) {
            currentPin.error = null
            newPin.error = "Use 4–12 digits"
            return
        }
        if (first != second) {
            confirmPin.error = "PINs do not match"
            return
        }
        executor.execute {
            val current = repository.load()
            if (current.hasPin && !PinHasher.verify(old, current.pinSalt, current.pinHash)) {
                runOnUiThread { currentPin.error = "Current PIN is incorrect" }
                return@execute
            }
            val (salt, hash) = PinHasher.create(first)
            val next = current.copy(pinSalt = salt, pinHash = hash)
            val synced = repository.save(next)
            runOnUiThread {
                Toast.makeText(
                    this,
                    if (synced) "PIN saved and synced." else "PIN saved locally, but root config sync failed.",
                    Toast.LENGTH_LONG
                ).show()
                if (synced) finish()
            }
        }
    }

    private fun pinField(hintText: String) = EditText(this).apply {
        hint = hintText
        inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
        textSize = 16f
        setSingleLine(true)
        setPadding(dp(14), 0, dp(14), 0)
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(android.graphics.Color.WHITE)
            cornerRadius = dp(12).toFloat()
            setStroke(dp(1), 0xFFE2E5EE.toInt())
        }
    }

    private fun fieldParams(top: Int = 0) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        dp(52)
    ).apply { if (top > 0) topMargin = dp(top) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }
}
