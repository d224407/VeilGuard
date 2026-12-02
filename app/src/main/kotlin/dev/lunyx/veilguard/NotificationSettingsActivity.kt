package dev.lunyx.veilguard

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import dev.lunyx.veilguard.core.AppRule
import dev.lunyx.veilguard.core.ConfigRepository
import dev.lunyx.veilguard.core.GuardConfig
import dev.lunyx.veilguard.core.NotificationProfile
import java.util.concurrent.Executors

/** Per-app notification disguise settings. Configuration is published to system_server. */
class NotificationSettingsActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var repository: ConfigRepository
    private lateinit var page: LinearLayout
    private lateinit var displayName: EditText
    private lateinit var title: EditText
    private lateinit var body: EditText
    private lateinit var icon: CheckBox
    private lateinit var blockActions: CheckBox
    private lateinit var hideOnLockScreen: CheckBox
    private lateinit var suppressHeadsUp: CheckBox
    private lateinit var mute: CheckBox
    private lateinit var status: TextView
    private lateinit var rule: AppRule
    private var config = GuardConfig()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pkg = intent.getStringExtra(EXTRA_PACKAGE).orEmpty()
        val userId = intent.getIntExtra(EXTRA_USER, -1)
        if (pkg.isBlank() || userId < 0) { finish(); return }
        rule = runCatching { AppRule(userId, pkg) }.getOrElse { finish(); return }
        repository = ConfigRepository(this)
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(28))
            setBackgroundColor(0xFFF5F6FA.toInt())
        }
        setContentView(ScrollView(this).apply { addView(page) })
        page.addView(label("Notification disguise", 25, true))
        page.addView(label("${intent.getStringExtra(EXTRA_LABEL).orEmpty()}  ·  ${rule.packageName}\nProfile ${rule.userId}", 12).apply { setPadding(0, dp(6), 0, dp(14)) })
        status = label("Loading saved profile…", 12).apply { setPadding(0, 0, 0, dp(10)) }
        page.addView(status)

        displayName = field("Replacement app name", 80)
        title = field("Replacement notification title", 120)
        body = field("Replacement notification body", 240).apply {
            minLines = 3
            gravity = Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        page.addView(displayName, params(52, 5))
        page.addView(title, params(52, 9))
        page.addView(body, params(110, 9))
        icon = check("Use VeilGuard shield as notification icon")
        blockActions = check("Remove notification action buttons")
        hideOnLockScreen = check("Hide notification content on lock screen")
        suppressHeadsUp = check("Reduce heads-up / pop-up presentation")
        mute = check("Silence sound and vibration")
        listOf(icon, blockActions, hideOnLockScreen, suppressHeadsUp, mute).forEach { page.addView(it) }
        page.addView(label("Saving this profile also enables Mask alerts for this app. Android notification channels and OEM SystemUI can override some presentation settings.", 12).apply { setPadding(0, dp(10), 0, dp(12)) })
        page.addView(Button(this).apply { text = "Save notification profile"; setOnClickListener { save() } }, params(52, 8))
        page.addView(Button(this).apply { text = "Remove profile"; setOnClickListener { remove() } }, params(48, 6))

        executor.execute {
            val loaded = repository.load()
            val profile = loaded.notificationProfiles[rule] ?: NotificationProfile()
            runOnUiThread {
                config = loaded
                displayName.setText(profile.displayName)
                title.setText(profile.title)
                body.setText(profile.body)
                icon.isChecked = profile.useVeilGuardIcon
                blockActions.isChecked = profile.blockActions
                hideOnLockScreen.isChecked = profile.hideOnLockScreen
                suppressHeadsUp.isChecked = profile.suppressHeadsUp
                mute.isChecked = loaded.silentNotificationRules.contains(rule)
                status.text = if (rule in loaded.notificationPrivacyRules) "Mask alerts is enabled for this app." else "Mask alerts is currently off. Saving this profile will enable it."
            }
        }
    }

    private fun save() {
        val profile = NotificationProfile(
            displayName = displayName.text.toString().trim().take(80),
            title = title.text.toString().trim().take(120).ifBlank { "Protected notification" },
            body = body.text.toString().trim().take(240).ifBlank { "Content hidden by VeilGuard" },
            useVeilGuardIcon = icon.isChecked,
            blockActions = blockActions.isChecked,
            hideOnLockScreen = hideOnLockScreen.isChecked,
            suppressHeadsUp = suppressHeadsUp.isChecked
        )
        val next = config.copy(
            notificationPrivacyRules = config.notificationPrivacyRules + rule,
            silentNotificationRules = if (mute.isChecked) config.silentNotificationRules + rule else config.silentNotificationRules - rule,
            notificationProfiles = config.notificationProfiles + (rule to profile)
        )
        persist(next, "Notification profile saved.")
    }

    private fun remove() {
        val next = config.copy(
            notificationPrivacyRules = config.notificationPrivacyRules - rule,
            silentNotificationRules = config.silentNotificationRules - rule,
            notificationProfiles = config.notificationProfiles - rule
        )
        persist(next, "Notification profile removed.")
    }

    private fun persist(next: GuardConfig, success: String) {
        status.text = "Saving to the system configuration…"
        executor.execute {
            val saved = repository.save(next)
            runOnUiThread {
                if (saved) {
                    Toast.makeText(this, success, Toast.LENGTH_LONG).show()
                    finish()
                } else {
                    status.text = "Root sync failed. The local copy was retained; retry after granting su access."
                    Toast.makeText(this, "Could not publish notification settings to system_server.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun field(hintText: String, maxLength: Int) = EditText(this).apply {
        hint = hintText
        textSize = 14f
        setSingleLine(maxLength <= 120)
        filters = arrayOf(android.text.InputFilter.LengthFilter(maxLength))
        setPadding(dp(13), dp(8), dp(13), dp(8))
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(-1); cornerRadius = dp(11).toFloat(); setStroke(dp(1), 0xFFE2E5EE.toInt())
        }
    }

    private fun check(text: String) = CheckBox(this).apply {
        this.text = text
        textSize = 14f
        setPadding(dp(8), dp(8), dp(8), dp(8))
    }

    private fun label(text: String, size: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text; textSize = size.toFloat(); setTextColor(0xFF394158.toInt())
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private fun params(height: Int, top: Int) = LinearLayout.LayoutParams(-1, dp(height)).apply { topMargin = dp(top) }
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    override fun onDestroy() { executor.shutdownNow(); super.onDestroy() }

    companion object {
        const val EXTRA_PACKAGE = "dev.lunyx.veilguard.extra.NOTIFICATION_PACKAGE"
        const val EXTRA_LABEL = "dev.lunyx.veilguard.extra.NOTIFICATION_LABEL"
        const val EXTRA_USER = "dev.lunyx.veilguard.extra.NOTIFICATION_USER"
    }
}
