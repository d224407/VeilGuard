package dev.lunyx.veilguard

import android.os.SystemClock

/** Short in-memory session granted after the manager PIN/pattern/biometric succeeds. */
object ManagerAuth {
    private const val SESSION_MS = 5L * 60L * 1000L
    @Volatile private var until = 0L

    fun isUnlocked(): Boolean = SystemClock.elapsedRealtime() < until
    fun unlock() { until = SystemClock.elapsedRealtime() + SESSION_MS }
}
