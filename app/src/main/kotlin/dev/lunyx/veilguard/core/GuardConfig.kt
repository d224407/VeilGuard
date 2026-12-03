package dev.lunyx.veilguard.core

import org.json.JSONArray
import org.json.JSONObject

private val packageNamePattern = Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+")

data class AppRule(
    val userId: Int,
    val packageName: String
) {
    init {
        require(userId >= 0) { "Android user ID must be non-negative" }
        require(packageNamePattern.matches(packageName)) { "Invalid package name" }
    }

    val storageKey: String get() = "$userId|$packageName"
}

data class NotificationProfile(
    val displayName: String = "",
    val title: String = "Protected notification",
    val body: String = "Content hidden by VeilGuard",
    val useVeilGuardIcon: Boolean = false,
    val blockActions: Boolean = true,
    val hideOnLockScreen: Boolean = true,
    val suppressHeadsUp: Boolean = true
)

data class GuardConfig(
    val schema: Int = 6,
    val pinSalt: String = "",
    val pinHash: String = "",
    val patternSalt: String = "",
    val patternHash: String = "",
    val lockRules: Set<AppRule> = emptySet(),
    val hiddenRules: Set<AppRule> = emptySet(),
    val frozenRules: Set<AppRule> = emptySet(),
    val freezeOriginallyDisabledRules: Set<AppRule> = emptySet(),
    val screenOffFreezeRules: Set<AppRule> = emptySet(),
    val notificationPrivacyRules: Set<AppRule> = emptySet(),
    val silentNotificationRules: Set<AppRule> = emptySet(),
    val notificationProfiles: Map<AppRule, NotificationProfile> = emptyMap(),
    val biometricEnabled: Boolean = false,
    val allowedFingerprintId1: Int = 0,
    val allowedFingerprintId2: Int = 0,
    val hideFromSettings: Boolean = false,
    val hideFromShare: Boolean = false,
    val hideRecents: Boolean = true,
    val relockOnScreenOff: Boolean = true,
    val freezeOnScreenOff: Boolean = false,
    val freezeDelayMinutes: Int = 0,
    val edgeGesturesEnabled: Boolean = false,
    val preventUninstall: Boolean = false,
    val uninstallAllowUntil: Long = 0L,
    val selfHidden: Boolean = false,
    val managerLock: Boolean = true,
    val relockOnExit: Boolean = false
) {
    val hasPin: Boolean get() = pinSalt.isNotBlank() && pinHash.isNotBlank()
    val hasPattern: Boolean get() = patternSalt.isNotBlank() && patternHash.isNotBlank()
}

object GuardConfigCodec {
    fun encode(config: GuardConfig): String {
        val root = JSONObject()
            .put("schema", 6)
            .put("pin_salt", config.pinSalt)
            .put("pin_hash", config.pinHash)
            .put("pattern_salt", config.patternSalt)
            .put("pattern_hash", config.patternHash)
            .put("lock_rules", encodeRules(config.lockRules))
            .put("hidden_rules", encodeRules(config.hiddenRules))
            .put("frozen_rules", encodeRules(config.frozenRules))
            .put("freeze_originally_disabled_rules", encodeRules(config.freezeOriginallyDisabledRules))
            .put("screen_off_freeze_rules", encodeRules(config.screenOffFreezeRules))
            .put("notification_privacy_rules", encodeRules(config.notificationPrivacyRules))
            .put("silent_notification_rules", encodeRules(config.silentNotificationRules))
            .put("notification_profiles", JSONArray().apply {
                config.notificationProfiles.entries.sortedWith(
                    compareBy<Map.Entry<AppRule, NotificationProfile>> { it.key.userId }
                        .thenBy { it.key.packageName }
                ).forEach { (rule, profile) ->
                    put(JSONObject()
                        .put("user", rule.userId)
                        .put("package", rule.packageName)
                        .put("display_name", profile.displayName.take(80))
                        .put("title", profile.title.take(120))
                        .put("body", profile.body.take(240))
                        .put("use_veilguard_icon", profile.useVeilGuardIcon)
                        .put("block_actions", profile.blockActions)
                        .put("hide_on_lock_screen", profile.hideOnLockScreen)
                        .put("suppress_heads_up", profile.suppressHeadsUp))
                }
            })
            .put("biometric_enabled", config.biometricEnabled)
            .put("allowed_fingerprint_id_1", config.allowedFingerprintId1.coerceAtLeast(0))
            .put("allowed_fingerprint_id_2", config.allowedFingerprintId2.coerceAtLeast(0))
            .put("hide_from_settings", config.hideFromSettings)
            .put("hide_from_share", config.hideFromShare)
            .put("hide_recents", config.hideRecents)
            .put("relock_on_screen_off", config.relockOnScreenOff)
            .put("freeze_on_screen_off", config.freezeOnScreenOff)
            .put("freeze_delay_minutes", config.freezeDelayMinutes.coerceIn(0, 180))
            .put("edge_gestures_enabled", config.edgeGesturesEnabled)
            .put("prevent_uninstall", config.preventUninstall)
            .put("uninstall_allow_until", config.uninstallAllowUntil)
            .put("self_hidden", config.selfHidden)
            .put("manager_lock", config.managerLock)
            .put("relock_on_exit", config.relockOnExit)
        return root.toString()
    }

    fun decode(json: String): GuardConfig {
        val root = JSONObject(json)
        return GuardConfig(
            schema = 6,
            pinSalt = root.optString("pin_salt", ""),
            pinHash = root.optString("pin_hash", ""),
            patternSalt = root.optString("pattern_salt", ""),
            patternHash = root.optString("pattern_hash", ""),
            lockRules = decodeRules(root.optJSONArray("lock_rules")),
            hiddenRules = decodeRules(root.optJSONArray("hidden_rules")),
            frozenRules = decodeRules(root.optJSONArray("frozen_rules")),
            freezeOriginallyDisabledRules = decodeRules(root.optJSONArray("freeze_originally_disabled_rules")),
            screenOffFreezeRules = decodeRules(root.optJSONArray("screen_off_freeze_rules")),
            notificationPrivacyRules = decodeRules(root.optJSONArray("notification_privacy_rules")),
            silentNotificationRules = decodeRules(root.optJSONArray("silent_notification_rules")),
            notificationProfiles = decodeNotificationProfiles(root.optJSONArray("notification_profiles")),
            biometricEnabled = root.optBoolean("biometric_enabled", false),
            allowedFingerprintId1 = root.optInt("allowed_fingerprint_id_1", 0).coerceAtLeast(0),
            allowedFingerprintId2 = root.optInt("allowed_fingerprint_id_2", 0).coerceAtLeast(0),
            hideFromSettings = root.optBoolean("hide_from_settings", false),
            hideFromShare = root.optBoolean("hide_from_share", false),
            hideRecents = root.optBoolean("hide_recents", true),
            relockOnScreenOff = root.optBoolean("relock_on_screen_off", true),
            freezeOnScreenOff = root.optBoolean("freeze_on_screen_off", false),
            freezeDelayMinutes = root.optInt("freeze_delay_minutes", 0).coerceIn(0, 180),
            edgeGesturesEnabled = root.optBoolean("edge_gestures_enabled", false),
            preventUninstall = root.optBoolean("prevent_uninstall", false),
            uninstallAllowUntil = root.optLong("uninstall_allow_until", 0L),
            selfHidden = root.optBoolean("self_hidden", false),
            managerLock = root.optBoolean("manager_lock", true),
            relockOnExit = root.optBoolean("relock_on_exit", false)
        )
    }


    private fun decodeNotificationProfiles(array: JSONArray?): Map<AppRule, NotificationProfile> {
        if (array == null) return emptyMap()
        val profiles = linkedMapOf<AppRule, NotificationProfile>()
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val userId = item.optInt("user", -1)
            val packageName = item.optString("package", "")
            val rule = runCatching { AppRule(userId, packageName) }.getOrNull() ?: continue
            profiles[rule] = NotificationProfile(
                displayName = item.optString("display_name", "").take(80),
                title = item.optString("title", "Protected notification").take(120),
                body = item.optString("body", "Content hidden by VeilGuard").take(240),
                useVeilGuardIcon = item.optBoolean("use_veilguard_icon", false),
                blockActions = item.optBoolean("block_actions", true),
                hideOnLockScreen = item.optBoolean("hide_on_lock_screen", true),
                suppressHeadsUp = item.optBoolean("suppress_heads_up", true)
            )
        }
        return profiles
    }

    private fun encodeRules(rules: Set<AppRule>): JSONArray = JSONArray().apply {
        rules.sortedWith(compareBy<AppRule> { it.userId }.thenBy { it.packageName }).forEach { rule ->
            put(JSONObject().put("user", rule.userId).put("package", rule.packageName))
        }
    }

    private fun decodeRules(array: JSONArray?): Set<AppRule> {
        if (array == null) return emptySet()
        val result = linkedSetOf<AppRule>()
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val userId = item.optInt("user", -1)
            val packageName = item.optString("package", "")
            runCatching { AppRule(userId, packageName) }.getOrNull()?.let(result::add)
        }
        return result
    }
}

data class AndroidUser(
    val id: Int,
    val name: String
) {
    override fun toString(): String = "$name  ·  $id"
}
