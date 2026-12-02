package dev.lunyx.veilguard

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import dev.lunyx.veilguard.core.ConfigRepository
import dev.lunyx.veilguard.core.PatternHasher
import dev.lunyx.veilguard.core.PinHasher
import java.util.concurrent.Executors

class PatternSetupActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var currentPin: EditText
    private lateinit var firstPattern: PatternView
    private lateinit var secondPattern: PatternView
    private lateinit var status: TextView
    private lateinit var repository: ConfigRepository
    private var first: List<Int>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = ConfigRepository(this)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(24), dp(22), dp(24))
            setBackgroundColor(0xFFF5F6FA.toInt())
        }
        page.addView(TextView(this).apply {
            text = "Pattern unlock"
            textSize = 27f
            setTextColor(0xFF191D2C.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        page.addView(TextView(this).apply {
            text = "Verify your PIN, then draw the same pattern twice. At least four points are required. Your pattern is stored as a salted PBKDF2 hash. The PIN remains available as recovery authentication."
            textSize = 14f
            setTextColor(0xFF697087.toInt())
            setPadding(0, dp(10), 0, dp(12))
        })
        currentPin = EditText(this).apply {
            hint = "Current manager PIN"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setSingleLine(true)
            setPadding(dp(14), 0, dp(14), 0)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(-1); cornerRadius = dp(12).toFloat(); setStroke(dp(1), 0xFFE2E5EE.toInt())
            }
        }
        page.addView(currentPin, LinearLayout.LayoutParams(-1, dp(52)))
        status = TextView(this).apply { text = "Draw a new pattern"; textSize = 14f; setTextColor(0xFF5965D8.toInt()); setPadding(0, dp(14), 0, dp(4)) }
        page.addView(status)
        firstPattern = PatternView(this)
        page.addView(firstPattern, LinearLayout.LayoutParams(-1, dp(230)))
        page.addView(TextView(this).apply { text = "Confirm the same pattern"; textSize = 14f; setTextColor(0xFF5965D8.toInt()); setPadding(0, dp(8), 0, dp(4)) })
        secondPattern = PatternView(this)
        page.addView(secondPattern, LinearLayout.LayoutParams(-1, dp(230)))
        firstPattern.onPatternComplete = { pattern ->
            if (pattern.size < 4) status.text = "Use at least four points"
            else { first = pattern; status.text = "Pattern recorded. Confirm it below."; secondPattern.clearPattern() }
        }
        secondPattern.onPatternComplete = { pattern ->
            status.text = if (pattern == first) "Patterns match. Save to enable pattern unlock." else "Patterns do not match. Draw again."
        }
        page.addView(Button(this).apply {
            text = "Save pattern"
            setOnClickListener { save() }
        }, LinearLayout.LayoutParams(-1, dp(52)))
        page.addView(Button(this).apply {
            text = "Remove pattern"
            setOnClickListener { remove() }
        }, LinearLayout.LayoutParams(-1, dp(48)))
        setContentView(page)
    }

    private fun save() {
        val savedPattern = first
        val confirmed = secondPattern.pattern()
        if (savedPattern == null || confirmed != savedPattern || savedPattern.size < 4) {
            status.text = "Draw and confirm the same pattern first."
            return
        }
        val pin = currentPin.text.toString()
        executor.execute {
            val current = repository.load()
            if (!current.hasPin || !PinHasher.verify(pin, current.pinSalt, current.pinHash)) {
                runOnUiThread { currentPin.error = "Current PIN is incorrect" }
                return@execute
            }
            val (salt, hash) = PatternHasher.create(savedPattern)
            val synced = repository.save(current.copy(patternSalt = salt, patternHash = hash))
            runOnUiThread {
                Toast.makeText(this, if (synced) "Pattern saved." else "Saved locally; root sync failed.", Toast.LENGTH_LONG).show()
                if (synced) finish()
            }
        }
    }

    private fun remove() {
        val pin = currentPin.text.toString()
        executor.execute {
            val current = repository.load()
            if (!current.hasPin || !PinHasher.verify(pin, current.pinSalt, current.pinHash)) {
                runOnUiThread { currentPin.error = "Current PIN is incorrect" }
                return@execute
            }
            val synced = repository.save(current.copy(patternSalt = "", patternHash = ""))
            runOnUiThread {
                Toast.makeText(this, if (synced) "Pattern removed." else "Saved locally; root sync failed.", Toast.LENGTH_LONG).show()
                if (synced) finish()
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    override fun onDestroy() { executor.shutdownNow(); super.onDestroy() }
}
