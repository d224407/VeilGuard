package dev.lunyx.veilguard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class DialRecoveryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null || intent.action !in setOf(ACTION_SECRET_CODE, ACTION_SECRET_CODE_MODERN)) return
        val host = intent.data?.host
        if (host != RECOVERY_CODE) return
        val launch = Intent(context, LockActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            putExtra(LockActivity.EXTRA_RECOVERY, true)
        }
        context.startActivity(launch)
    }

    companion object {
        const val ACTION_SECRET_CODE = "android.provider.Telephony.SECRET_CODE"
        const val ACTION_SECRET_CODE_MODERN = "android.telephony.action.SECRET_CODE"
        const val RECOVERY_CODE = "6688"
    }
}
