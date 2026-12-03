package dev.lunyx.veilguard

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Process
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import dev.lunyx.veilguard.core.AndroidUser
import dev.lunyx.veilguard.core.AppRule
import dev.lunyx.veilguard.core.ConfigRepository
import dev.lunyx.veilguard.core.GuardConfig
import dev.lunyx.veilguard.core.RootShell
import java.util.concurrent.Executors

class MainActivity : GatedActivity() {
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var repository: ConfigRepository
    private lateinit var statusText: TextView
    private lateinit var usersSpinner: Spinner
    private lateinit var searchInput: EditText
    private lateinit var appsContainer: LinearLayout
    private lateinit var rootProgress: ProgressBar

    private var config = GuardConfig()
    private var users: List<AndroidUser> = emptyList()
    private var selectedUserId: Int = 0
    private var packageNames: List<String> = emptyList()
    private var searchQuery: String = ""
    private var rendering = false
    private var labels: Map<String, String> = emptyMap()
    private val iconCache = HashMap<String, android.graphics.drawable.Drawable?>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = ConfigRepository(this)
        window.statusBarColor = Color.rgb(245, 246, 250)
        window.navigationBarColor = Color.rgb(245, 246, 250)
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        setContentView(buildScreen())
    }

    override fun onResume() {
        super.onResume()
        if (::statusText.isInitialized) refreshAll()
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun buildScreen(): View {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.rgb(245, 246, 250))
            clipToPadding = false
            setPadding(dp(18), dp(14), dp(18), dp(28))
        }
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(page)

        page.addView(label("VEILGUARD", 12, Color.rgb(89, 101, 216), bold = true).apply {
            letterSpacing = 0.15f
        })
        page.addView(label("Your apps. Your rules.", 29, Color.rgb(25, 29, 44), bold = true))
        page.addView(label("Per-user app locking and launcher privacy for rooted Android.", 14, Color.rgb(104, 111, 130)))

        val statusCard = card()
        statusText = label("Checking root access…", 14, Color.rgb(44, 51, 70), bold = true)
        rootProgress = ProgressBar(this).apply { isIndeterminate = true }
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(rootProgress, LinearLayout.LayoutParams(dp(22), dp(22)))
            addView(statusText, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(12) })
        }
        statusCard.addView(statusRow)
        statusCard.addView(label("The manager publishes rules to /data/system/veilguard/config.json. The Xposed hook reads that file from the Android system process.", 12, Color.rgb(111, 118, 137)).apply {
            setPadding(0, dp(10), 0, 0)
        })
        page.addView(statusCard, verticalParams(top = 18))

        val actionCard = card()
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        actionRow.addView(actionButton("Set / change PIN") {
            startActivity(Intent(this@MainActivity, PinSetupActivity::class.java))
        }, LinearLayout.LayoutParams(0, dp(46), 1f))
        actionRow.addView(actionButton("Sync rules") { syncRules() }, LinearLayout.LayoutParams(0, dp(46), 1f).apply {
            leftMargin = dp(9)
        })
        actionCard.addView(actionRow)
        val restoreButton = actionButton("Restore all frozen apps") { restoreAllFrozen() }
        restoreButton.setTextColor(Color.rgb(174, 66, 69))
        actionCard.addView(restoreButton, verticalParams(top = 10))
        val drawerRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        drawerRow.addView(actionButton("Open hidden apps") {
            startActivity(Intent(this@MainActivity, AppDrawerActivity::class.java).putExtra(AppDrawerActivity.EXTRA_MODE, "hidden"))
        }, LinearLayout.LayoutParams(0, dp(44), 1f))
        drawerRow.addView(actionButton("Open frozen apps") {
            startActivity(Intent(this@MainActivity, AppDrawerActivity::class.java).putExtra(AppDrawerActivity.EXTRA_MODE, "frozen"))
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(8) })
        actionCard.addView(drawerRow, verticalParams(top = 10))
        actionCard.addView(actionButton("Protection and automation settings") {
            startActivity(Intent(this@MainActivity, ProtectionSettingsActivity::class.java))
        }, verticalParams(top = 10))
        page.addView(actionCard, verticalParams(top = 12))

        page.addView(label("PROFILES", 12, Color.rgb(89, 101, 216), bold = true).apply {
            setPadding(2, dp(22), 0, dp(7))
        })
        usersSpinner = Spinner(this)
        usersSpinner.background = rounded(Color.WHITE, dp(12), Color.rgb(225, 228, 237))
        page.addView(usersSpinner, verticalParams())

        page.addView(label("APPLICATIONS", 12, Color.rgb(89, 101, 216), bold = true).apply {
            setPadding(2, dp(22), 0, dp(7))
        })
        searchInput = EditText(this).apply {
            hint = "Search by app or package"
            textSize = 14f
            setSingleLine(true)
            setPadding(dp(14), 0, dp(14), 0)
            background = rounded(Color.WHITE, dp(12), Color.rgb(225, 228, 237))
        }
        page.addView(searchInput, LinearLayout.LayoutParams(-1, dp(48)))
        searchInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString().orEmpty().trim().lowercase()
                renderApps()
            }
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })

        appsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(appsContainer, verticalParams(top = 10))

        page.addView(label("HOW IT WORKS", 12, Color.rgb(89, 101, 216), bold = true).apply {
            setPadding(2, dp(22), 0, dp(7))
        })
        val notes = card()
        notes.addView(label("1. Grant root access when prompted.\n2. Enable VeilGuard in LSPosed for “system” and “android”, then reboot.\n3. Set a PIN; optionally configure pattern and device biometrics.\n4. Select Lock, Hide, Freeze, Screen Freeze, Mask alerts, or Silent per app.\n5. Open Protection Settings for Settings/share/Recents filtering, screen-off automation, edge drawers, recovery, and uninstall protection.\n\nLock intercepts app starts in ActivityTaskManager. Hide filters launcher and supported system queries. Screen Freeze disables selected packages after the screen turns off and restores only packages VeilGuard disabled when the screen wakes.", 13, Color.rgb(75, 82, 102)))
        page.addView(notes)

        page.addView(label("VeilGuard ${versionName()} · LSPosed / Xposed API 82 · Android 8.0+", 11, Color.rgb(140, 145, 159)).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(20), 0, 0)
        })

        usersSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (position !in users.indices) return
                val selected = users[position].id
                if (selected != selectedUserId) {
                    selectedUserId = selected
                    loadPackages()
                }
            }
        }
        return scroll
    }

    private fun refreshAll() {
        statusText.text = "Checking root access…"
        rootProgress.visibility = View.VISIBLE
        executor.execute {
            val rooted = RootShell.hasRoot()
            val loadedConfig = repository.load()
            var availableUsers = RootShell.listUsers()
            val currentUser = currentAndroidUserId()
            if (availableUsers.none { it.id == currentUser }) {
                availableUsers = listOf(AndroidUser(currentUser, "Current user")) + availableUsers
            }
            if (availableUsers.isEmpty()) availableUsers = listOf(AndroidUser(currentUser, "Current user"))
            runOnUiThread {
                config = loadedConfig
                users = availableUsers.sortedBy { it.id }
                selectedUserId = users.firstOrNull { it.id == currentUser }?.id ?: users.first().id
                val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, users).apply {
                    setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                }
                usersSpinner.adapter = adapter
                usersSpinner.setSelection(users.indexOfFirst { it.id == selectedUserId }.coerceAtLeast(0))
                rootProgress.visibility = View.GONE
                statusText.text = when {
                    !rooted -> "Root unavailable — grant su access to publish and manage rules."
                    !config.hasPin -> "Root granted — set an authentication PIN to activate app locking."
                    else -> "Root granted · credentials configured · ${config.lockRules.size} locked · ${config.hiddenRules.size} hidden"
                }
                loadPackages()
            }
        }
    }

    private fun loadPackages() {
        val userId = selectedUserId
        appsContainer.removeAllViews()
        appsContainer.addView(label("Loading installed applications…", 13, Color.GRAY))
        executor.execute {
            var found = RootShell.listPackages(userId)
            if (found.isEmpty() && userId == currentAndroidUserId()) {
                found = runCatching {
                    @Suppress("DEPRECATION")
                    packageManager.getInstalledApplications(0).map { it.packageName }.distinct().sorted()
                }.getOrDefault(emptyList())
            }
            packageNames = found.filterNot { it == packageName }
                .filter { runCatching { AppRule(userId, it) }.isSuccess }
            labels = packageNames.associateWith { loadLabel(it) }
            runOnUiThread { renderApps() }
        }
    }

    private fun renderApps() {
        if (!::appsContainer.isInitialized) return
        rendering = true
        appsContainer.removeAllViews()
        val visible = packageNames.filter { packageName ->
            if (searchQuery.isBlank()) true else {
                packageName.lowercase().contains(searchQuery) || appLabel(packageName).lowercase().contains(searchQuery)
            }
        }
        if (visible.isEmpty()) {
            appsContainer.addView(card().apply {
                addView(label("No applications found for this profile.", 13, Color.GRAY))
            })
        } else {
            visible.forEach { packageName ->
                appsContainer.addView(appCard(packageName), verticalParams(bottom = 8))
            }
        }
        rendering = false
    }

    private fun appCard(appPackage: String): View {
        val rule = AppRule(selectedUserId, appPackage)
        val app = card()
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val icon = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val drawable = iconCache.getOrPut(appPackage) {
                runCatching { packageManager.getApplicationIcon(appPackage) }.getOrNull()
            }
            if (drawable != null) setImageDrawable(drawable)
            else setImageResource(android.R.drawable.sym_def_app_icon)
        }
        header.addView(icon, LinearLayout.LayoutParams(dp(42), dp(42)))
        val details = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, 0, 0)
        }
        details.addView(label(appLabel(appPackage), 14, Color.rgb(35, 40, 58), bold = true))
        details.addView(label(appPackage, 10, Color.rgb(132, 138, 154)))
        header.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
        app.addView(header)

        val toggles = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        toggles.addView(ruleSwitch("Lock", config.lockRules.contains(rule)) { enabled ->
            updateRule(rule, RuleType.LOCK, enabled)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        toggles.addView(ruleSwitch("Hide", config.hiddenRules.contains(rule)) { enabled ->
            updateRule(rule, RuleType.HIDE, enabled)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        toggles.addView(ruleSwitch("Freeze", config.frozenRules.contains(rule)) { enabled ->
            updateRule(rule, RuleType.FREEZE, enabled)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        app.addView(toggles)

        val privacyToggles = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        privacyToggles.addView(ruleSwitch("Screen Freeze", config.screenOffFreezeRules.contains(rule)) { enabled ->
            updateRule(rule, RuleType.SCREEN_FREEZE, enabled)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        privacyToggles.addView(ruleSwitch("Mask alerts", config.notificationPrivacyRules.contains(rule)) { enabled ->
            updateRule(rule, RuleType.NOTIFICATION_PRIVACY, enabled)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        privacyToggles.addView(ruleSwitch("Silent", config.silentNotificationRules.contains(rule)) { enabled ->
            updateRule(rule, RuleType.SILENT_NOTIFICATION, enabled)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        app.addView(privacyToggles)
        app.addView(actionButton("Customize notification disguise") {
            startActivity(Intent(this, NotificationSettingsActivity::class.java).apply {
                putExtra(NotificationSettingsActivity.EXTRA_PACKAGE, appPackage)
                putExtra(NotificationSettingsActivity.EXTRA_LABEL, appLabel(appPackage))
                putExtra(NotificationSettingsActivity.EXTRA_USER, selectedUserId)
            })
        }, verticalParams(top = 7))
        return app
    }

    private enum class RuleType { LOCK, HIDE, FREEZE, SCREEN_FREEZE, NOTIFICATION_PRIVACY, SILENT_NOTIFICATION }

    private fun updateRule(rule: AppRule, type: RuleType, enabled: Boolean) {
        if (rendering) return
        if (type == RuleType.LOCK && enabled && !config.hasPin) {
            Toast.makeText(this, "Set an authentication PIN before locking apps.", Toast.LENGTH_LONG).show()
            renderApps()
            startActivity(Intent(this, PinSetupActivity::class.java))
            return
        }
        executor.execute {
            val current = config
            var frozeNow = false
            var unfrozeNow = false
            val next = when (type) {
                RuleType.LOCK -> current.copy(lockRules = current.lockRules.toMutableSet().apply {
                    if (enabled) add(rule) else remove(rule)
                })
                RuleType.HIDE -> current.copy(hiddenRules = current.hiddenRules.toMutableSet().apply {
                    if (enabled) add(rule) else remove(rule)
                })
                RuleType.FREEZE -> {
                    val wasDisabled = rule in current.freezeOriginallyDisabledRules ||
                        (enabled && RootShell.isPackageDisabled(rule.userId, rule.packageName))
                    val wasManagedFrozen = rule in current.frozenRules && rule !in current.freezeOriginallyDisabledRules
                    val commandResult = when {
                        enabled && wasDisabled -> RootShell.Result(0, "Package was already disabled; preserving its original state")
                        enabled -> RootShell.freeze(rule.userId, rule.packageName)
                        rule in current.freezeOriginallyDisabledRules -> RootShell.Result(0, "Preserved the package's pre-existing disabled state")
                        else -> RootShell.unfreeze(rule.userId, rule.packageName)
                    }
                    if (!commandResult.ok) {
                        runOnUiThread {
                            Toast.makeText(this, "Package operation failed: ${commandResult.output}", Toast.LENGTH_LONG).show()
                            renderApps()
                        }
                        return@execute
                    }
                    frozeNow = enabled && !wasDisabled
                    unfrozeNow = !enabled && wasManagedFrozen
                    current.copy(
                        frozenRules = current.frozenRules.toMutableSet().apply {
                            if (enabled) add(rule) else remove(rule)
                        },
                        freezeOriginallyDisabledRules = current.freezeOriginallyDisabledRules.toMutableSet().apply {
                            if (enabled && wasDisabled) add(rule) else if (!enabled) remove(rule)
                        }
                    )
                }
                RuleType.SCREEN_FREEZE -> current.copy(screenOffFreezeRules = current.screenOffFreezeRules.toMutableSet().apply {
                    if (enabled) add(rule) else remove(rule)
                })
                RuleType.NOTIFICATION_PRIVACY -> current.copy(notificationPrivacyRules = current.notificationPrivacyRules.toMutableSet().apply {
                    if (enabled) add(rule) else remove(rule)
                })
                RuleType.SILENT_NOTIFICATION -> current.copy(silentNotificationRules = current.silentNotificationRules.toMutableSet().apply {
                    if (enabled) add(rule) else remove(rule)
                })
            }
            val synced = repository.save(next)
            var rollbackMessage: String? = null
            if (!synced && frozeNow) {
                val rollback = RootShell.unfreeze(rule.userId, rule.packageName)
                rollbackMessage = "Config sync failed; freeze rollback ${if (rollback.ok) "succeeded" else "failed"}."
            } else if (!synced && unfrozeNow) {
                val rollback = RootShell.freeze(rule.userId, rule.packageName)
                rollbackMessage = "Config sync failed; restore rollback ${if (rollback.ok) "succeeded" else "failed"}."
            }
            config = if (!synced && (frozeNow || unfrozeNow)) {
                repository.save(current)
                current
            } else next
            runOnUiThread {
                if (!synced && (frozeNow || unfrozeNow)) renderApps()
                if (!synced) {
                    val message = rollbackMessage ?: "Saved locally, but root config sync failed."
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                }
                updateStatusSummary()
            }
        }
    }

    private fun syncRules() {
        executor.execute {
            val synced = repository.save(config)
            runOnUiThread {
                Toast.makeText(
                    this,
                    if (synced) "Rules synced to system config." else "Root config sync failed. Check su access.",
                    Toast.LENGTH_LONG
                ).show()
                updateStatusSummary()
            }
        }
    }

    private fun restoreAllFrozen() {
        executor.execute {
            val current = config
            val managed = current.frozenRules - current.freezeOriginallyDisabledRules
            val restored = mutableSetOf<AppRule>()
            val failed = mutableSetOf<AppRule>()
            managed.forEach { rule ->
                val result = RootShell.unfreeze(rule.userId, rule.packageName)
                if (result.ok) restored += rule else failed += rule
            }
            val next = current.copy(
                frozenRules = failed,
                freezeOriginallyDisabledRules = current.freezeOriginallyDisabledRules intersect failed
            )
            val synced = repository.save(next)
            if (!synced) {
                val rollbackFailures = restored.filterNot { RootShell.freeze(it.userId, it.packageName).ok }
                repository.save(current)
                config = current
                runOnUiThread {
                    renderApps()
                    val message = if (rollbackFailures.isEmpty()) {
                        "Config sync failed; restored packages were re-frozen."
                    } else {
                        "Config sync failed; ${rollbackFailures.size} package(s) could not be re-frozen. Check diagnostics."
                    }
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                    updateStatusSummary()
                }
                return@execute
            }
            config = next
            runOnUiThread {
                renderApps()
                val message = when {
                    failed.isNotEmpty() -> "Could not restore ${failed.size} package(s)."
                    else -> "All tracked frozen apps restored. Previously disabled packages were left disabled."
                }
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                updateStatusSummary()
            }
        }
    }

    private fun updateStatusSummary() {
        statusText.text = "${config.lockRules.size} locked · ${config.hiddenRules.size} hidden · ${config.frozenRules.size} frozen · ${config.notificationPrivacyRules.size} private alerts · ${config.notificationProfiles.size} custom profiles"
    }

    private fun appLabel(appPackage: String): String = labels[appPackage] ?: appPackage

    private fun loadLabel(appPackage: String): String = runCatching {
        @Suppress("DEPRECATION")
        packageManager.getApplicationInfo(appPackage, 0).loadLabel(packageManager).toString()
    }.getOrDefault(appPackage)

    private fun versionName(): String = runCatching {
        packageManager.getPackageInfo(packageName, 0).versionName
    }.getOrNull().orEmpty()

    private fun ruleSwitch(title: String, checked: Boolean, onChange: (Boolean) -> Unit): Switch = Switch(this).apply {
        text = title
        textSize = 12f
        isChecked = checked
        setOnCheckedChangeListener { _, enabled -> onChange(enabled) }
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(14), dp(14), dp(14))
        background = rounded(Color.WHITE, dp(16), Color.rgb(232, 234, 241))
        elevation = dp(1).toFloat()
    }

    private fun label(text: String, size: Int, color: Int, bold: Boolean = false): TextView = TextView(this).apply {
        this.text = text
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        includeFontPadding = true
    }

    private fun actionButton(text: String, action: () -> Unit): TextView = TextView(this).apply {
        this.text = text
        textSize = 13f
        gravity = Gravity.CENTER
        setTextColor(Color.rgb(70, 81, 188))
        setTypeface(typeface, Typeface.BOLD)
        background = rounded(Color.rgb(239, 241, 255), dp(12), Color.TRANSPARENT)
        setOnClickListener { action() }
        isClickable = true
    }

    private fun rounded(color: Int, radius: Int, stroke: Int): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius.toFloat()
        if (stroke != Color.TRANSPARENT) setStroke(dp(1), stroke)
    }

    private fun verticalParams(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(-1, -2).apply {
            if (top > 0) topMargin = dp(top)
            if (bottom > 0) bottomMargin = dp(bottom)
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun currentAndroidUserId(): Int = Process.myUid() / 100000
}
