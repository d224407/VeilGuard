package dev.lunyx.veilguard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import dev.lunyx.veilguard.core.ConfigRepository

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action !in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)) return
        val pending = goAsync()
        Thread({
            try {
                val appContext = context.applicationContext
                val config = ConfigRepository(appContext).load()
                if (config.freezeOnScreenOff) {
                    val service = Intent(appContext, ScreenOffFreezeService::class.java)
                    runCatching { if (Build.VERSION.SDK_INT >= 26) appContext.startForegroundService(service) else appContext.startService(service) }
                }
                if (config.edgeGesturesEnabled && android.provider.Settings.canDrawOverlays(appContext)) {
                    val service = Intent(appContext, EdgeGestureService::class.java)
                    runCatching { if (Build.VERSION.SDK_INT >= 26) appContext.startForegroundService(service) else appContext.startService(service) }
                }
            } finally {
                pending.finish()
            }
        }, "VeilGuardBootInit").start()
    }
}
