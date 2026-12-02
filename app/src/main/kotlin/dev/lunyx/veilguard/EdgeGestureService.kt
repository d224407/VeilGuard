package dev.lunyx.veilguard

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import dev.lunyx.veilguard.core.ConfigRepository
import java.util.concurrent.Executors
import kotlin.math.abs

/** Optional bottom-corner swipe handles for the hidden/frozen drawers. */
class EdgeGestureService : Service() {
    private val worker = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private val handles = mutableListOf<View>()
    @Volatile private var tearingDown = false

    override fun onCreate() {
        super.onCreate()
        createChannel()
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("VeilGuard edge gestures")
            .setContentText("Swipe inward from a bottom corner to open a protected drawer")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(4102, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(4102, notification)

        // ConfigRepository reads through su; do that off the service main thread.
        worker.execute {
            val enabled = ConfigRepository(this).load().edgeGesturesEnabled
            mainHandler.post {
                if (!enabled || !Settings.canDrawOverlays(this) || tearingDown) {
                    stopSelf()
                    return@post
                }
                windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
                addHandle(Gravity.BOTTOM or Gravity.LEFT, "hidden")
                addHandle(Gravity.BOTTOM or Gravity.RIGHT, "frozen")
            }
        }
    }

    private fun addHandle(gravityValue: Int, mode: String) {
        val view = View(this).apply {
            setBackgroundColor(0x01000000)
            var downX = 0f
            var downY = 0f
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { downX = event.rawX; downY = event.rawY; true }
                    MotionEvent.ACTION_UP -> {
                        val dx = event.rawX - downX
                        val dy = event.rawY - downY
                        val inward = if (mode == "hidden") dx > dp(54) else dx < -dp(54)
                        if (inward && abs(dy) < dp(110)) {
                            startActivity(Intent(this@EdgeGestureService, AppDrawerActivity::class.java)
                                .putExtra(AppDrawerActivity.EXTRA_MODE, mode)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS))
                        }
                        true
                    }
                    else -> true
                }
            }
        }
        val params = WindowManager.LayoutParams(
            dp(34), dp(106),
            if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = gravityValue; y = dp(28) }
        runCatching {
            windowManager?.addView(view, params)
            if (windowManager != null) handles += view
        }
    }

    override fun onDestroy() {
        tearingDown = true
        handles.forEach { view -> runCatching { windowManager?.removeView(view) } }
        handles.clear()
        worker.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "VeilGuard gestures", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object { private const val CHANNEL = "veilguard_gestures" }
}
