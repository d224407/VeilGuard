package dev.lunyx.veilguard.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Single in-process source of truth for the config; every write is read-modify-write against root. */
object ConfigStore {
    private val mutableState = MutableStateFlow(GuardConfig())
    val state: StateFlow<GuardConfig> = mutableState
    private val writeLock = Mutex()
    @Volatile private var repository: ConfigRepository? = null
    @Volatile private var lastLoad = 0L

    fun attach(context: Context) {
        if (repository == null) repository = ConfigRepository(context.applicationContext)
    }

    fun current(): GuardConfig = mutableState.value

    /** Reloads from root. Calls closer than [minIntervalMs] to the previous load are skipped. */
    suspend fun reload(minIntervalMs: Long = 0L): GuardConfig {
        val repo = repository ?: return current()
        if (minIntervalMs > 0 && System.currentTimeMillis() - lastLoad < minIntervalMs) return current()
        return writeLock.withLock {
            val loaded = withContext(Dispatchers.IO) { repo.load() }
            lastLoad = System.currentTimeMillis()
            mutableState.value = loaded
            loaded
        }
    }

    /** Applies [transform] to the in-memory copy immediately so toggles feel instant. */
    fun applyLocal(transform: (GuardConfig) -> GuardConfig) {
        mutableState.value = transform(mutableState.value)
    }

    /** Fresh read, transform, write. Returns whether the root copy was updated. */
    suspend fun update(transform: (GuardConfig) -> GuardConfig): Boolean {
        val repo = repository ?: return false
        return writeLock.withLock {
            withContext(Dispatchers.IO) {
                val next = transform(repo.load())
                val synced = repo.save(next)
                lastLoad = System.currentTimeMillis()
                mutableState.value = next
                synced
            }
        }
    }
}
