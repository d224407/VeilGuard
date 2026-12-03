package dev.lunyx.veilguard

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import dev.lunyx.veilguard.core.AppRule
import dev.lunyx.veilguard.core.ConfigRepository
import dev.lunyx.veilguard.core.RootShell
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/** Enforces the screen-off list without running root commands on Android's main thread. */
class ScreenOffFreezeService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val preferences by lazy { getSharedPreferences("veilguard_screen_freeze", MODE_PRIVATE) }
    private var receiver: BroadcastReceiver? = null
    private val screenGeneration = AtomicLong(0L)
    private val alarmManager by lazy { getSystemService(ALARM_SERVICE) as AlarmManager }
    private val wakeLock by lazy {
        (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "veilguard:freeze")
    }
    private val tickIntent by lazy {
        PendingIntent.getBroadcast(
            this, 0, Intent(ACTION_FREEZE_TICK).setPackage(packageName),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private val freezeTask = Runnable {
        val generation = screenGeneration.get()
        worker.execute {
            if (generation != screenGeneration.get()) return@execute
            val power = getSystemService(POWER_SERVICE) as android.os.PowerManager
            if (power.isInteractive) return@execute
            freezeScheduledApps()
            runCatching { if (wakeLock.isHeld) wakeLock.release() }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("VeilGuard protection active")
            .setContentText("Screen-off freeze automation is running")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else startForeground(NOTIFICATION_ID, notification)

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(ACTION_FREEZE_TICK)
        }
        receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> scheduleFreeze()
                    Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> restoreScheduledApps()
                    ACTION_FREEZE_TICK -> freezeTask.run()
                }
            }
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else {
            @Suppress("DEPRECATION")
            registerReceiver(receiver, filter)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            restoreScheduledApps()
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        worker.execute {
            val config = ConfigRepository(this).load()
            if (!config.freezeOnScreenOff) {
                handler.post { stopSelfResult(startId) }
                return@execute
            }
            val power = getSystemService(POWER_SERVICE) as android.os.PowerManager
            if (!power.isInteractive) scheduleFreeze() else restoreScheduledAppsNow()
        }
        return START_STICKY
    }

    private fun scheduleFreeze() {
        val generation = screenGeneration.incrementAndGet()
        handler.removeCallbacks(freezeTask)
        alarmManager.cancel(tickIntent)
        runCatching { wakeLock.acquire(60_000L) }
        worker.execute {
            val config = ConfigRepository(this).load()
            if (!config.freezeOnScreenOff || config.screenOffFreezeRules.isEmpty()) return@execute
            val delay = config.freezeDelayMinutes.coerceIn(0, 180) * 60_000L
            handler.post {
                if (generation != screenGeneration.get()) return@post
                // postDelayed uses uptime, which stalls in deep sleep; use an alarm for real delays
                if (delay == 0L) handler.post(freezeTask)
                else alarmManager.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + delay, tickIntent
                )
            }
        }
    }

    private fun restoreScheduledApps() {
        screenGeneration.incrementAndGet()
        handler.removeCallbacks(freezeTask)
        alarmManager.cancel(tickIntent)
        worker.execute { restoreScheduledAppsNow() }
    }

    private fun freezeScheduledApps() {
        val config = ConfigRepository(this).load()
        if (!config.freezeOnScreenOff) return
        val active = preferences.getStringSet(KEY_ACTIVE, emptySet<String>()).orEmpty().toMutableSet()
        config.screenOffFreezeRules.forEach { rule ->
            if (rule.packageName == packageName) return@forEach
            val key = rule.storageKey
            if (active.contains(key) || RootShell.isPackageDisabled(rule.userId, rule.packageName)) return@forEach
            if (RootShell.freeze(rule.userId, rule.packageName).ok) active += key
        }
        preferences.edit().putStringSet(KEY_ACTIVE, active).apply()
    }

    private fun restoreScheduledAppsNow() {
        val active = preferences.getStringSet(KEY_ACTIVE, emptySet<String>()).orEmpty().toSet()
        val remaining = active.toMutableSet()
        active.forEach { key ->
            val parts = key.split('|', limit = 2)
            val user = parts.getOrNull(0)?.toIntOrNull() ?: return@forEach
            val pkg = parts.getOrNull(1) ?: return@forEach
            if (RootShell.unfreeze(user, pkg).ok) remaining.remove(key)
        }
        preferences.edit().putStringSet(KEY_ACTIVE, remaining).apply()
    }

    override fun onDestroy() {
        screenGeneration.incrementAndGet()
        alarmManager.cancel(tickIntent)
        runCatching { if (wakeLock.isHeld) wakeLock.release() }
        handler.removeCallbacksAndMessages(null)
        receiver?.let { runCatching { unregisterReceiver(it) } }
        worker.execute { restoreScheduledAppsNow() }
        worker.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "VeilGuard automation", NotificationManager.IMPORTANCE_LOW))
        }
    }

    companion object {
        const val ACTION_STOP = "dev.lunyx.veilguard.action.STOP_SCREEN_FREEZE"
        private const val ACTION_FREEZE_TICK = "dev.lunyx.veilguard.action.FREEZE_TICK"
        private const val CHANNEL = "veilguard_automation"
        private const val NOTIFICATION_ID = 4101
        private const val KEY_ACTIVE = "service_disabled_packages"
    }
}
