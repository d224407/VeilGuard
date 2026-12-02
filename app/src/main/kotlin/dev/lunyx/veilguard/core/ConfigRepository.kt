package dev.lunyx.veilguard.core

import android.content.Context

class ConfigRepository(context: Context) {
    private val preferences = context.getSharedPreferences("veilguard_local", Context.MODE_PRIVATE)

    fun load(): GuardConfig {
        val rootConfig = RootShell.readConfig()
        if (rootConfig != null) {
            return runCatching { GuardConfigCodec.decode(rootConfig) }
                .getOrElse { loadLocal() }
        }
        return loadLocal()
    }

    fun save(config: GuardConfig): Boolean {
        val encoded = GuardConfigCodec.encode(config)
        preferences.edit().putString(KEY_CONFIG, encoded).apply()
        return RootShell.writeConfig(encoded).ok
    }

    private fun loadLocal(): GuardConfig {
        val local = preferences.getString(KEY_CONFIG, null) ?: return GuardConfig()
        return runCatching { GuardConfigCodec.decode(local) }.getOrDefault(GuardConfig())
    }

    companion object {
        private const val KEY_CONFIG = "config_json"
    }
}
