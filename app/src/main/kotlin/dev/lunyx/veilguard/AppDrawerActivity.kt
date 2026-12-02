package dev.lunyx.veilguard

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import dev.lunyx.veilguard.core.AppRule
import dev.lunyx.veilguard.core.ConfigRepository
import dev.lunyx.veilguard.core.RootShell
import java.util.concurrent.Executors

class AppDrawerActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var page: LinearLayout
    private var mode = "hidden"
    private var userId = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mode = intent.getStringExtra(EXTRA_MODE).orEmpty().takeIf { it == "frozen" } ?: "hidden"
        userId = android.os.Process.myUid() / 100000
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(20))
            setBackgroundColor(0xFFF5F6FA.toInt())
        }
        page.addView(TextView(this).apply {
            text = if (mode == "frozen") "Frozen applications" else "Hidden applications"
            textSize = 24f
            setTextColor(0xFF1B2031.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        page.addView(TextView(this).apply {
            text = "This private drawer lists applications for the current Android profile. Select an app to open it."
            textSize = 13f
            setTextColor(0xFF687087.toInt())
            setPadding(0, dp(8), 0, dp(12))
        })
        page.addView(TextView(this).apply { text = "Loading…"; textSize = 14f; setTag(LOADING_TAG) })
        page.addView(Button(this).apply { text = "Close"; setOnClickListener { finish() } }, LinearLayout.LayoutParams(-1, dp(48)))
        setContentView(android.widget.ScrollView(this).apply { addView(page) })

        executor.execute {
            val config = ConfigRepository(this).load()
            val rules = if (mode == "frozen") config.frozenRules else config.hiddenRules
            val selected = rules.filter { it.userId == userId }.sortedBy { it.packageName }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val loading = page.findViewWithTag<TextView>(LOADING_TAG)
                if (loading != null) page.removeView(loading)
                if (selected.isEmpty()) {
                    page.addView(TextView(this).apply { text = "No applications in this drawer."; textSize = 14f; setPadding(0, dp(8), 0, dp(16)) }, page.childCount - 1)
                } else {
                    selected.forEach { rule ->
                        page.addView(Button(this).apply {
                            text = rule.packageName
                            isAllCaps = false
                            setOnClickListener { openRule(rule) }
                        }, page.childCount - 1, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(7) })
                    }
                }
            }
        }
    }

    private fun openRule(rule: AppRule) {
        executor.execute {
            val repository = ConfigRepository(this)
            val configNow = repository.load()
            val result = if (mode == "frozen") {
                if (rule in configNow.freezeOriginallyDisabledRules) {
                    val next = configNow.copy(
                        frozenRules = configNow.frozenRules - rule,
                        freezeOriginallyDisabledRules = configNow.freezeOriginallyDisabledRules - rule
                    )
                    if (repository.save(next)) {
                        RootShell.Result(2, "This app was already disabled before VeilGuard managed it. Its disabled state was preserved; enable it in Android Settings to use it.")
                    } else RootShell.Result(127, "Could not synchronize the configuration. The existing disabled state was left untouched.")
                } else {
                    val restored = RootShell.unfreeze(rule.userId, rule.packageName)
                    if (!restored.ok) restored
                    else {
                        val next = configNow.copy(frozenRules = configNow.frozenRules - rule)
                        if (repository.save(next)) RootShell.launchPackage(rule.userId, rule.packageName)
                        else {
                            val rollback = RootShell.freeze(rule.userId, rule.packageName)
                            repository.save(configNow)
                            RootShell.Result(127, "Could not synchronize the config; app re-freeze ${if (rollback.ok) "succeeded" else "failed"}.")
                        }
                    }
                }
            } else RootShell.launchPackage(rule.userId, rule.packageName)

            runOnUiThread {
                if (!result.ok) Toast.makeText(this, result.output, Toast.LENGTH_LONG).show()
                else finish()
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    override fun onDestroy() { executor.shutdownNow(); super.onDestroy() }

    companion object {
        const val EXTRA_MODE = "dev.lunyx.veilguard.extra.DRAWER_MODE"
        private const val LOADING_TAG = "veilguard.drawer.loading"
    }
}
