package dev.lunyx.veilguard

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/** PIN-gated recovery entry point that remains available when the launcher component is hidden. */
class RecoveryLinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val valid = intent?.action == Intent.ACTION_VIEW &&
            intent.data?.scheme == "veilguard" && intent.data?.host == "recover"
        if (!valid) {
            finish()
            return
        }
        startActivity(Intent(this, LockActivity::class.java).apply {
            putExtra(LockActivity.EXTRA_RECOVERY, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
        })
        finish()
    }
}
