package dev.lunyx.veilguard

import android.content.Intent
import android.view.View
import dev.lunyx.veilguard.core.ConfigRepository
import java.util.concurrent.Executors

/** Manager screens: content stays hidden until the manager session is authenticated. */
abstract class GatedActivity : BaseActivity() {
    private val gateExecutor = Executors.newSingleThreadExecutor()
    @Volatile private var gateBusy = false

    override fun onResume() {
        super.onResume()
        if (ManagerAuth.isUnlocked()) {
            content().visibility = View.VISIBLE
            return
        }
        if (gateBusy) return
        gateBusy = true
        content().visibility = View.INVISIBLE
        gateExecutor.execute {
            val config = ConfigRepository(applicationContext).load()
            runOnUiThread {
                gateBusy = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (!config.hasPin || !config.managerLock) {
                    content().visibility = View.VISIBLE
                    return@runOnUiThread
                }
                gateBusy = true
                @Suppress("DEPRECATION")
                startActivityForResult(
                    Intent(this, LockActivity::class.java).putExtra(LockActivity.EXTRA_MANAGER, true),
                    REQUEST_GATE
                )
            }
        }
    }

    @Deprecated("Result API kept for framework Activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_GATE) return
        gateBusy = false
        if (resultCode == RESULT_OK && ManagerAuth.isUnlocked()) content().visibility = View.VISIBLE
        else finish()
    }

    override fun onDestroy() {
        gateExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun content(): View = findViewById<View>(android.R.id.content) as View

    private companion object { const val REQUEST_GATE = 7101 }
}
