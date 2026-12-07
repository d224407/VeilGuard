package dev.lunyx.veilguard.hook

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.app.Notification
import android.graphics.drawable.Icon
import android.content.pm.ResolveInfo
import android.os.Build
import android.os.Binder
import android.os.SystemClock
import android.os.UserHandle
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import dev.lunyx.veilguard.core.AppRule
import dev.lunyx.veilguard.core.GuardConfig
import dev.lunyx.veilguard.core.GuardConfigCodec
import java.io.File
import java.lang.reflect.Method
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * System-process integration. Core hooks target AOSP launch and package-query boundaries;
 * optional Settings, Recents and notification hooks are installed only when their known
 * framework entry points exist, and each optional path is isolated from the others.
 */
object FrameworkHooks {
    // UserHandle.getUserId/getAppId are hidden APIs; PER_USER_RANGE is 100000
    private fun userIdOf(uid: Int) = uid / 100000
    private fun appIdOf(uid: Int) = uid % 100000

    private const val TAG = "[VeilGuard]"
    private const val MODULE_PACKAGE = "dev.lunyx.veilguard"
    private const val CONFIG_PATH = "/data/system/veilguard/config.json"
    // Resume token rides in an intent category: touching extras in system_server
    // unparcels them and wipes app-defined Parcelables (Bundle missing key ...).
    private const val RESUME_CATEGORY = "dev.lunyx.veilguard.category.RESUME."
    private const val UNLOCK_ACTION = "dev.lunyx.veilguard.action.UNLOCK"
    private const val UNLOCK_PERMISSION = "dev.lunyx.veilguard.permission.SEND_UNLOCK"
    private const val EXTRA_CHALLENGE = "dev.lunyx.veilguard.extra.CHALLENGE"
    private const val EXTRA_PACKAGE = "dev.lunyx.veilguard.extra.PACKAGE"
    private const val EXTRA_LABEL = "dev.lunyx.veilguard.extra.LABEL"
    private const val CHALLENGE_TTL_MS = 5L * 60L * 1000L

    private data class PendingChallenge(
        val key: String,
        val userId: Int,
        val packageName: String,
        val originalIntent: Intent,
        val createdAt: Long
    )

    private val installGuard = AtomicBoolean(false)
    private val receiverGuard = AtomicBoolean(false)
    private val screenReceiverGuard = AtomicBoolean(false)
    private val challenges = ConcurrentHashMap<String, PendingChallenge>()
    private val activeChallenges = ConcurrentHashMap<String, String>()
    private val resumeTokens = ConcurrentHashMap<String, String>()
    private val unlockedUntil = ConcurrentHashMap<String, Long>()
    private val random = SecureRandom()
    @Volatile private var systemContext: Context? = null

    @Volatile private var cachedConfig: GuardConfig = GuardConfig()
    @Volatile private var cachedConfigModified: Long = -1L
    @Volatile private var cachedConfigLength: Long = -1L
    @Volatile private var cachedConfigCheckedAt: Long = 0L
    @Volatile private var cachedConfigLoadedAt: Long = 0L
    @Volatile private var lastHeartbeatAt: Long = 0L

    fun install(classLoader: ClassLoader, processName: String) {
        if (!installGuard.compareAndSet(false, true)) return
        log("initializing in $processName")
        writeHeartbeat(processName)
        hookActivityStarts(classLoader)
        hookActivityStarter(classLoader)
        hookLauncherQueries(classLoader)
        hookShortcutService(classLoader)
        hookAppOpsAndUsage(classLoader)
        hookNetworkStats(classLoader)
        hookBatteryStats(classLoader)
        hookNotifications(classLoader)
        hookNotificationRecords(classLoader)
        hookFingerprintIdentity(classLoader)
        hookRecents(classLoader)
        hookUninstallProtection(classLoader)
        hookRecentsRestore(classLoader)
        hookRelockOnExit(classLoader)
    }

    private fun hookActivityStarts(classLoader: ClassLoader) {
        val taskManager = XposedHelpers.findClassIfExists(
            "com.android.server.wm.ActivityTaskManagerService",
            classLoader
        )
        val serviceClass = taskManager ?: XposedHelpers.findClassIfExists(
            "com.android.server.am.ActivityManagerService",
            classLoader
        ) ?: run {
            log("ActivityTaskManagerService / ActivityManagerService not found")
            return
        }

        val preferred = if (hasMethod(serviceClass, "startActivityAsUserWithFeature")) {
            "startActivityAsUserWithFeature"
        } else {
            "startActivityAsUser"
        }
        if (!hasMethod(serviceClass, preferred)) {
            log("no supported ActivityTaskManager start method found")
            return
        }

        XposedBridge.hookAllMethods(serviceClass, preferred, object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                try {
                    val targetIntent = param.args.firstOrNull { it is Intent } as? Intent ?: return
                    val token = takeResumeToken(targetIntent)
                    val packageName = resolvePackage(targetIntent, param.thisObject)
                    if (packageName == null) {
                        token?.let { resumeTokens.remove(it) }
                        return
                    }
                    val userId = param.args.filterIsInstance<Int>().lastOrNull()?.let(::resolveUserId) ?: 0
                    interceptLaunch(param, param.thisObject, targetIntent, packageName, userId, token)
                } catch (error: Throwable) {
                    log("ActivityTaskManager launch hook error: ${error.javaClass.simpleName}: ${error.message}")
                }
            }
        })
        log("hooked ${serviceClass.name}.$preferred")
    }

    /**
     * Some OEM/Android routes (notably task restoration from Recents) enter ActivityStarter
     * without crossing the public ActivityTaskManager startActivityAsUser methods. Intercept
     * the resolved Request as a second enforcement boundary.
     */
    private fun hookActivityStarter(classLoader: ClassLoader) {
        val clazz = XposedHelpers.findClassIfExists("com.android.server.wm.ActivityStarter", classLoader)
            ?: return
        if (!hasMethod(clazz, "executeRequest")) {
            log("ActivityStarter.executeRequest unavailable")
            return
        }
        XposedBridge.hookAllMethods(clazz, "executeRequest", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                runCatching {
                    val request = param.args.firstOrNull() ?: return
                    val targetIntent = runCatching {
                        XposedHelpers.getObjectField(request, "intent") as? Intent
                    }.getOrNull() ?: return
                    val token = takeResumeToken(targetIntent)
                    val activityInfo = runCatching {
                        XposedHelpers.getObjectField(request, "activityInfo")
                    }.getOrNull()
                    val packageName = activityInfo?.let {
                        runCatching { XposedHelpers.getObjectField(it, "packageName") as? String }.getOrNull()
                    } ?: resolvePackage(targetIntent, param.thisObject)
                    if (packageName == null) {
                        token?.let { resumeTokens.remove(it) }
                        return
                    }
                    val userId = runCatching { XposedHelpers.getIntField(request, "userId") }.getOrNull()
                        ?: 0
                    interceptLaunch(param, param.thisObject, targetIntent, packageName, userId, token)
                }.onFailure { log("ActivityStarter launch hook error: ${it.message}") }
            }
        })
        log("hooked ActivityStarter.executeRequest (launcher/Recents fallback)")
    }

    /** Strips and returns the resume token; never reads extras. */
    private fun takeResumeToken(intent: Intent): String? {
        val category = intent.categories?.firstOrNull { it.startsWith(RESUME_CATEGORY) } ?: return null
        intent.removeCategory(category)
        return category.substring(RESUME_CATEGORY.length)
    }

    /** Maps USER_CURRENT and friends to the foreground user id. */
    private fun resolveUserId(userId: Int): Int {
        if (userId >= 0) return userId
        return runCatching {
            XposedHelpers.callStaticMethod(android.app.ActivityManager::class.java, "getCurrentUser") as Int
        }.getOrDefault(0)
    }

    private fun interceptLaunch(
        param: XC_MethodHook.MethodHookParam,
        service: Any,
        targetIntent: Intent,
        packageName: String,
        userId: Int,
        resumeToken: String? = null
    ) {
        if (packageName == MODULE_PACKAGE || packageName.startsWith("$MODULE_PACKAGE.")) return
        val key = "$userId|$packageName"
        if (!resumeToken.isNullOrBlank()) {
            val expectedKey = resumeTokens.remove(resumeToken)
            if (expectedKey == key) {
                activeChallenges.remove(key)
                val policy = loadConfig()
                val duration = if (policy.relockOnScreenOff) 15L * 60L * 1000L else 24L * 60L * 60L * 1000L
                unlockedUntil[key] = SystemClock.elapsedRealtime() + duration
                return
            }
        }

        val config = loadConfig()
        val unlocked = unlockedUntil[key]
        if (unlocked != null) {
            if (unlocked > SystemClock.elapsedRealtime()) return
            unlockedUntil.remove(key, unlocked)
        }
        if (!config.lockRules.contains(AppRule(userId, packageName))) return

        val existingNonce = activeChallenges[key]
        if (existingNonce != null) {
            val pending = challenges[existingNonce]
            if (pending != null && SystemClock.elapsedRealtime() - pending.createdAt < CHALLENGE_TTL_MS) {
                param.result = startCanceledResult(param)
                val existingContext = getSystemContext(service)
                if (existingContext != null) launchLockUi(existingContext, existingNonce, pending)
                return
            }
            challenges.remove(existingNonce)
            activeChallenges.remove(key, existingNonce)
        }

        val context = getSystemContext(service) ?: run {
            log("cannot obtain system context; blocking $key")
            param.result = startCanceledResult(param)
            return
        }
        systemContext = context
        registerUnlockReceiver(context)
        registerScreenStateReceiver(context)

        val nonce = newNonce()
        val pending = PendingChallenge(
            key = key,
            userId = userId,
            packageName = packageName,
            originalIntent = Intent(targetIntent),
            createdAt = SystemClock.elapsedRealtime()
        )
        challenges[nonce] = pending
        activeChallenges[key] = nonce
        param.result = startCanceledResult(param)
        if (!launchLockUi(context, nonce, pending)) {
            challenges.remove(nonce)
            activeChallenges.remove(key, nonce)
            log("failed to launch lock UI for $key; target remains blocked")
        } else {
            log("intercepted launch for $key")
        }
    }

    private fun hookLauncherQueries(classLoader: ClassLoader) {
        val candidates = listOf(
            "com.android.server.pm.ComputerEngine",
            "com.android.server.pm.PackageManagerService"
        )
        candidates.forEach { className ->
            val clazz = XposedHelpers.findClassIfExists(className, classLoader) ?: return@forEach
            if (!hasMethod(clazz, "queryIntentActivitiesInternal")) return@forEach
            XposedBridge.hookAllMethods(clazz, "queryIntentActivitiesInternal", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    runCatching {
                        val intent = param.args.firstOrNull { it is Intent } as? Intent
                        val userId = queryUserId(param.args)
                        val config = loadConfig()
                        val launcherQuery = intent?.action == Intent.ACTION_MAIN &&
                            intent.categories?.contains(Intent.CATEGORY_LAUNCHER) == true
                        val shareQuery = intent?.action == Intent.ACTION_SEND || intent?.action == Intent.ACTION_SEND_MULTIPLE
                        val settingsCaller = config.hideFromSettings && isSettingsCaller(param.args, sysCtx())
                        val normalLauncher = launcherQuery && !isVeilGuardOrShellCaller(param.args, sysCtx())
                        if (normalLauncher || (shareQuery && config.hideFromShare) || settingsCaller) {
                            filterResolveResults(param.result, userId, config.hiddenRules)
                        }
                    }.onFailure { log("package query filter error: ${it.message}") }
                }
            })
            log("hooked $className.queryIntentActivitiesInternal")
        }

        // Settings and permission-manager package lists are filtered only for those callers.
        candidates.forEach { className ->
            val clazz = XposedHelpers.findClassIfExists(className, classLoader) ?: return@forEach
            listOf("getInstalledApplications", "getInstalledPackages").forEach { methodName ->
                if (!hasMethod(clazz, methodName)) return@forEach
                XposedBridge.hookAllMethods(clazz, methodName, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        runCatching {
                            val config = loadConfig()
                            if (!config.hideFromSettings || !isSettingsCaller(param.args, sysCtx())) return
                            val userId = param.args.filterIsInstance<Int>().lastOrNull()?.takeIf { it in 0..999 } ?: 0
                            filterPackageObjects(param.result, userId, config.hiddenRules)
                        }.onFailure { log("Settings package-list filter error: ${it.message}") }
                    }
                })
            }
            listOf("getApplicationInfo", "getPackageInfo").forEach { methodName ->
                if (!hasMethod(clazz, methodName)) return@forEach
                XposedBridge.hookAllMethods(clazz, methodName, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        runCatching {
                            val config = loadConfig()
                            if (!config.hideFromSettings || !isSettingsCaller(param.args, sysCtx())) return
                            if (param.result == null) return
                            val requestedPackage = param.args.filterIsInstance<String>().firstOrNull() ?: return
                            val userId = param.args.filterIsInstance<Int>().lastOrNull()?.takeIf { it in 0..999 } ?: 0
                            if (config.hiddenRules.contains(AppRule(userId, requestedPackage))) param.result = null
                        }.onFailure { log("Settings single-package filter error: ${it.message}") }
                    }
                })
            }
        }

        val launcherApps = XposedHelpers.findClassIfExists(
            "com.android.server.pm.LauncherAppsService\$LauncherAppsImpl",
            classLoader
        ) ?: return
        if (hasMethod(launcherApps, "getActivityList")) {
            XposedBridge.hookAllMethods(launcherApps, "getActivityList", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    runCatching {
                        val list = param.result as? MutableList<Any?> ?: return
                        val userHandle = param.args.firstOrNull { it is UserHandle }
                        val userId = userHandle?.let {
                            runCatching { XposedHelpers.callMethod(it, "getIdentifier") as Int }.getOrNull()
                        } ?: 0
                        if (isVeilGuardOrShellCaller(param.args, sysCtx())) return
                        val hidden = loadConfig().hiddenRules
                        list.removeAll { item ->
                            val info = item?.let {
                                runCatching { XposedHelpers.callMethod(it, "getApplicationInfo") }.getOrNull()
                            }
                            val name = info?.let {
                                runCatching { XposedHelpers.getObjectField(it, "packageName") as? String }.getOrNull()
                            }
                            name != null && hidden.contains(AppRule(userId, name))
                        }
                    }.onFailure { log("LauncherApps filter error: ${it.message}") }
                }
            })
            log("hooked LauncherAppsImpl.getActivityList")
        }
    }

    private fun hookShortcutService(classLoader: ClassLoader) {
        val candidates = listOf(
            "com.android.server.pm.ShortcutService",
            "com.android.server.pm.ShortcutService\$LocalService"
        )
        candidates.forEach { className ->
            val clazz = XposedHelpers.findClassIfExists(className, classLoader) ?: return@forEach
            if (!hasMethod(clazz, "getShortcuts")) return@forEach
            XposedBridge.hookAllMethods(clazz, "getShortcuts", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    runCatching {
                        val hidden = loadConfig().hiddenRules
                        if (hidden.isEmpty()) return
                        val userId = param.args.filterIsInstance<Int>().lastOrNull { it in 0..999 } ?: 0
                        val shortcuts = resultList(param.result) ?: return
                        shortcuts.removeAll { shortcut ->
                            if (shortcut == null) return@removeAll false
                            val pkg = runCatching { XposedHelpers.callMethod(shortcut, "getPackage") as? String }.getOrNull()
                                ?: runCatching { XposedHelpers.getObjectField(shortcut, "mPackageName") as? String }.getOrNull()
                            pkg != null && hidden.contains(AppRule(userId, pkg))
                        }
                    }.onFailure { log("ShortcutService filtering error: ${it.message}") }
                }
            })
            log("hooked $className.getShortcuts")
        }
    }

    /** userId is the last int argument on every overload (Android 15 inserted callingPid before it). */
    private fun queryUserId(args: Array<Any?>): Int =
        args.filterIsInstance<Int>().lastOrNull()?.takeIf { it >= 0 } ?: 0

    private fun filterResolveResults(result: Any?, userId: Int, hidden: Set<AppRule>) {
        if (result == null || hidden.isEmpty()) return
        @Suppress("UNCHECKED_CAST")
        val list = when (result) {
            is MutableList<*> -> result as MutableList<Any?>
            else -> runCatching {
                XposedHelpers.callMethod(result, "getList") as? MutableList<Any?>
            }.getOrNull()
        } ?: return
        list.removeAll { entry ->
            val resolveInfo = entry as? ResolveInfo
            val packageName = resolveInfo?.activityInfo?.packageName
            packageName != null && hidden.contains(AppRule(userId, packageName))
        }
    }

    private fun registerScreenStateReceiver(context: Context) {
        if (screenReceiverGuard.compareAndSet(false, true).not()) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == Intent.ACTION_SCREEN_OFF && loadConfig().relockOnScreenOff) {
                    unlockedUntil.clear()
                    log("cleared unlocked app sessions on screen-off")
                }
            }
        }
        try {
            val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                context.registerReceiver(receiver, filter)
            }
        } catch (error: Throwable) {
            screenReceiverGuard.set(false)
            log("screen-state receiver registration failed: ${error.message}")
        }
    }

    private fun hookAppOpsAndUsage(classLoader: ClassLoader) {
        val appOps = XposedHelpers.findClassIfExists("com.android.server.appop.AppOpsService", classLoader)
        if (appOps != null && hasMethod(appOps, "getPackagesForOps")) {
            XposedBridge.hookAllMethods(appOps, "getPackagesForOps", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    runCatching {
                        val config = loadConfig()
                        if (!config.hideFromSettings || !isSettingsCaller(param.args, sysCtx())) return
                        val list = resultList(param.result) ?: return
                        list.removeAll { entry ->
                            if (entry == null) return@removeAll false
                            val pkg = runCatching { XposedHelpers.callMethod(entry, "getPackageName") as? String }.getOrNull()
                                ?: runCatching { XposedHelpers.getObjectField(entry, "mPackageName") as? String }.getOrNull()
                            val uid = runCatching { XposedHelpers.callMethod(entry, "getUid") as? Int }.getOrNull()
                                ?: runCatching { XposedHelpers.getIntField(entry, "mUid") }.getOrNull()
                            pkg != null && uid != null && config.hiddenRules.contains(AppRule(userIdOf(uid), pkg))
                        }
                    }.onFailure { log("AppOps visibility filter error: ${it.message}") }
                }
            })
            log("hooked AppOpsService.getPackagesForOps")
        }

        val usage = XposedHelpers.findClassIfExists("com.android.server.usage.UsageStatsService", classLoader)
        if (usage != null) {
            listOf("queryUsageStats", "queryEvents", "queryEventsForPackage").filter { hasMethod(usage, it) }.forEach { methodName ->
                XposedBridge.hookAllMethods(usage, methodName, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        runCatching {
                            val config = loadConfig()
                            if (!config.hideFromSettings || !isSettingsCaller(param.args, sysCtx())) return
                            val list = resultList(param.result) ?: return
                            val userId = param.args.filterIsInstance<Int>().lastOrNull()?.takeIf { it in 0..999 } ?: 0
                            list.removeAll { entry ->
                                if (entry == null) return@removeAll false
                                val pkg = runCatching { XposedHelpers.callMethod(entry, "getPackageName") as? String }.getOrNull()
                                    ?: runCatching { XposedHelpers.getObjectField(entry, "mPackageName") as? String }.getOrNull()
                                pkg != null && config.hiddenRules.contains(AppRule(userId, pkg))
                            }
                        }.onFailure { log("UsageStats visibility filter error: ${it.message}") }
                    }
                })
            }
        }
    }

    /**
     * Filter per-UID network summaries returned to Settings. NetworkStats is an internal
     * framework data structure, so the adapter is deliberately reflection-based and isolated.
     */
    private fun hookNetworkStats(classLoader: ClassLoader) {
        val candidates = listOf(
            "com.android.server.net.NetworkStatsService",
            "com.android.server.net.NetworkStatsServiceImpl"
        )
        var installed = false
        candidates.forEach { className ->
            val clazz = XposedHelpers.findClassIfExists(className, classLoader) ?: return@forEach
            listOf("getSummaryForAllUid", "getTaggedSummaryForAllUid").forEach { methodName ->
                if (!hasMethod(clazz, methodName)) return@forEach
                XposedBridge.hookAllMethods(clazz, methodName, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        runCatching {
                            val config = loadConfig()
                            if (!config.hideFromSettings || config.hiddenRules.isEmpty()) return
                            filterNetworkStats(param.result, config.hiddenRules)
                        }.onFailure { log("NetworkStats $methodName filter error: ${it.message}") }
                    }
                })
                installed = true
            }
            if (hasMethod(clazz, "getRelevantUids")) {
                XposedBridge.hookAllMethods(clazz, "getRelevantUids", object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        runCatching {
                            val config = loadConfig()
                            if (!config.hideFromSettings || config.hiddenRules.isEmpty()) return
                            param.result = filterUidCollection(param.result, config.hiddenRules)
                        }.onFailure { log("NetworkStats getRelevantUids filter error: ${it.message}") }
                    }
                })
                installed = true
            }
        }
        log(if (installed) "NetworkStatsService filtering installed" else "NetworkStatsService hooks unavailable")
    }

    private fun filterNetworkStats(result: Any?, hidden: Set<AppRule>) {
        if (result == null) return
        val entries = XposedHelpers.getObjectField(result, "mEntries") as? Array<*> ?: return
        val size = XposedHelpers.getIntField(result, "mSize").coerceIn(0, entries.size)
        val kept = entries.take(size).filterNot { entry ->
            val uid = entry?.let {
                runCatching { XposedHelpers.getIntField(it, "uid") }.getOrNull()
                    ?: runCatching { XposedHelpers.getIntField(it, "mUid") }.getOrNull()
            }
            uid != null && isHiddenUid(uid, hidden)
        }
        if (kept.size == size) return
        val componentType = entries.javaClass.componentType
        val filtered = java.lang.reflect.Array.newInstance(componentType, kept.size)
        kept.forEachIndexed { index, entry -> java.lang.reflect.Array.set(filtered, index, entry) }
        XposedHelpers.setObjectField(result, "mEntries", filtered)
        XposedHelpers.setIntField(result, "mSize", kept.size)
        runCatching { XposedHelpers.setIntField(result, "mCapacity", kept.size) }
        log("filtered ${size - kept.size} hidden UID network rows")
    }

    private fun filterUidCollection(value: Any?, hidden: Set<AppRule>): Any? {
        return when (value) {
            is IntArray -> value.filterNot { isHiddenUid(it, hidden) }.toIntArray()
            is Set<*> -> value.filterNot { it is Int && isHiddenUid(it, hidden) }.toSet()
            is List<*> -> value.filterNot { it is Int && isHiddenUid(it, hidden) }
            else -> value
        }
    }

    /**
     * BatteryUsageStats exposes UID consumers separately from aggregate device consumers.
     * Filter both service results and the public per-UID accessors when the platform exposes them.
     */
    private fun hookBatteryStats(classLoader: ClassLoader) {
        val statsClass = XposedHelpers.findClassIfExists("android.os.BatteryUsageStats", classLoader)
        if (statsClass == null || !hasMethod(statsClass, "getUidBatteryConsumers")) {
            log("BatteryUsageStats UID consumer API unavailable")
            return
        }
        XposedBridge.hookAllMethods(statsClass, "getUidBatteryConsumers", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                runCatching {
                    val config = loadConfig()
                    if (!config.hideFromSettings || config.hiddenRules.isEmpty()) return
                    val consumers = param.result as? List<*> ?: return
                    param.result = consumers.filterNot { consumer ->
                        val uid = consumer?.let {
                            runCatching { XposedHelpers.callMethod(it, "getUid") as? Int }.getOrNull()
                                ?: runCatching { XposedHelpers.getIntField(it, "mUid") }.getOrNull()
                        }
                        uid != null && isHiddenUid(uid, config.hiddenRules)
                    }
                }.onFailure { log("BatteryUsageStats consumer filter error: ${it.message}") }
            }
        })
        if (hasMethod(statsClass, "getUidBatteryConsumer")) {
            XposedBridge.hookAllMethods(statsClass, "getUidBatteryConsumer", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    runCatching {
                        val uid = param.args.firstOrNull() as? Int ?: return
                        val config = loadConfig()
                        if (config.hideFromSettings && config.hiddenRules.isNotEmpty() && isHiddenUid(uid, config.hiddenRules)) {
                            param.result = null
                        }
                    }.onFailure { log("BatteryUsageStats single consumer filter error: ${it.message}") }
                }
            })
        }
        log("BatteryUsageStats UID consumer filtering installed")
    }

    /** A shared UID is hidden only if every package mapped to it is hidden for that user. */
    private fun isHiddenUid(uid: Int, hidden: Set<AppRule>): Boolean {
        if (uid <= 0 || appIdOf(uid) < 10_000) return false
        val context = sysCtx() ?: return false
        val packages = runCatching { context.packageManager.getPackagesForUid(uid)?.toList().orEmpty() }
            .getOrDefault(emptyList())
        if (packages.isEmpty()) return false
        val userId = userIdOf(uid)
        return packages.all { packageName -> hidden.contains(AppRule(userId, packageName)) }
    }

    private fun hookNotifications(classLoader: ClassLoader) {
        val clazz = XposedHelpers.findClassIfExists("com.android.server.notification.NotificationManagerService", classLoader)
            ?: return
        if (!hasMethod(clazz, "enqueueNotificationInternal")) {
            log("NotificationManagerService enqueue hook unavailable")
            return
        }
        XposedBridge.hookAllMethods(clazz, "enqueueNotificationInternal", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                runCatching {
                    val packageName = param.args.filterIsInstance<String>().firstOrNull { candidate ->
                        candidate.contains('.') && !candidate.startsWith("android.")
                    } ?: return
                    val userId = param.args.filterIsInstance<Int>().lastOrNull()?.takeIf { it in 0..999 } ?: 0
                    val config = loadConfig()
                    val rule = AppRule(userId, packageName)
                    val notification = param.args.firstOrNull { it is Notification } as? Notification ?: return
                    val profile = config.notificationProfiles[rule]
                    val privacy = config.notificationPrivacyRules.contains(rule)
                    val silent = config.silentNotificationRules.contains(rule)
                    if (!privacy && !silent) return
                    if (privacy) {
                        val extras = notification.extras
                        val replacementTitle = profile?.title?.takeIf { it.isNotBlank() } ?: "Protected notification"
                        val replacementBody = profile?.body?.takeIf { it.isNotBlank() } ?: "Content hidden by VeilGuard"
                        val replacementName = profile?.displayName?.takeIf { it.isNotBlank() }
                        if (extras != null) {
                            listOf(
                                Notification.EXTRA_TITLE_BIG,
                                Notification.EXTRA_SUB_TEXT,
                                Notification.EXTRA_SUMMARY_TEXT,
                                Notification.EXTRA_INFO_TEXT,
                                Notification.EXTRA_TEXT_LINES,
                                Notification.EXTRA_MESSAGES,
                                Notification.EXTRA_HISTORIC_MESSAGES,
                                Notification.EXTRA_PICTURE,
                                Notification.EXTRA_CONVERSATION_TITLE
                            ).forEach(extras::remove)
                            extras.putCharSequence(Notification.EXTRA_TITLE, replacementTitle)
                            extras.putCharSequence(Notification.EXTRA_TEXT, replacementBody)
                            extras.putCharSequence(Notification.EXTRA_BIG_TEXT, replacementBody)
                            if (replacementName != null) {
                                extras.putCharSequence(Notification.EXTRA_SUB_TEXT, replacementName)
                                extras.putCharSequence(Notification.EXTRA_INFO_TEXT, replacementName)
                            }
                        }
                        notification.visibility = if (profile?.hideOnLockScreen != false)
                            Notification.VISIBILITY_SECRET else Notification.VISIBILITY_PRIVATE
                        notification.tickerText = null
                        notification.contentView = null
                        notification.bigContentView = null
                        notification.headsUpContentView = null
                        if (profile?.blockActions != false) {
                            notification.actions = null
                            notification.fullScreenIntent = null
                        }
                        if (profile?.suppressHeadsUp != false) {
                            notification.priority = Notification.PRIORITY_MIN
                            notification.fullScreenIntent = null
                        }
                        if (profile?.useVeilGuardIcon == true) applyVeilGuardNotificationIcon(notification)
                    }
                    if (silent) {
                        notification.sound = null
                        notification.vibrate = null
                        notification.defaults = notification.defaults and Notification.DEFAULT_SOUND.inv() and Notification.DEFAULT_VIBRATE.inv()
                    }
                }.onFailure { log("notification privacy hook error: ${it.message}") }
            }
        })
        log("hooked NotificationManagerService.enqueueNotificationInternal")
    }

    private fun applyVeilGuardNotificationIcon(notification: Notification) {
        runCatching {
            val context = sysCtx() ?: return
            val resources = context.packageManager.getResourcesForApplication(MODULE_PACKAGE)
            val drawableId = resources.getIdentifier("ic_veilguard_foreground", "drawable", MODULE_PACKAGE)
            if (drawableId <= 0) return
            val icon = Icon.createWithResource(MODULE_PACKAGE, drawableId)
            // Notification exposes its Icon-backed small-icon slot through a private field;
            // mutate it before enqueue so SystemUI receives the replacement Icon.
            XposedHelpers.setObjectField(notification, "mSmallIcon", icon)
        }.onFailure { log("replacement notification icon unavailable: ${it.message}") }
    }

    private fun hookNotificationRecords(classLoader: ClassLoader) {
        val clazz = XposedHelpers.findClassIfExists("com.android.server.notification.NotificationRecord", classLoader) ?: return
        listOf("getSound", "getVibration").filter { hasMethod(clazz, it) }.forEach { methodName ->
            XposedBridge.hookAllMethods(clazz, methodName, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    runCatching {
                        val config = loadConfig()
                        val sbn = runCatching { XposedHelpers.callMethod(param.thisObject, "getSbn") }.getOrNull()
                            ?: XposedHelpers.getObjectField(param.thisObject, "sbn")
                        val pkg = runCatching { XposedHelpers.callMethod(sbn, "getPackageName") as? String }.getOrNull() ?: return
                        val uid = runCatching { XposedHelpers.callMethod(sbn, "getUid") as? Int }.getOrNull() ?: return
                        val userId = userIdOf(uid)
                        if (config.silentNotificationRules.contains(AppRule(userId, pkg))) param.result = null
                    }.onFailure { log("notification record silence hook error: ${it.message}") }
                }
            })
        }
    }

    /**
     * Best-effort fingerprint ID capture for a challenge armed by LockActivity. These are
     * private framework callbacks and differ across AIDL/HIDL and OEM builds. No ID is
     * accepted unless a short-lived request token is present.
     */
    private fun hookFingerprintIdentity(classLoader: ClassLoader) {
        val candidates = listOf(
            "com.android.server.biometrics.sensors.ClientMonitorCallbackConverter" to "onAuthenticationSucceeded",
            "com.android.server.biometrics.sensors.fingerprint.aidl.AidlResponseHandler" to "onAuthenticationSucceeded",
            "com.android.server.biometrics.sensors.fingerprint.aidl.FingerprintHalSessionCallback" to "onAuthenticationSucceeded",
            "com.android.server.biometrics.sensors.fingerprint.hidl.Fingerprint21\$HalResultController" to "onAuthenticated",
            "com.android.server.biometrics.sensors.fingerprint.aidl.FingerprintAuthenticationClient" to "onAuthenticated",
            "com.android.server.biometrics.sensors.fingerprint.hidl.FingerprintAuthenticationClient" to "onAuthenticated",
            "com.android.server.biometrics.sensors.AuthenticationClient" to "onAuthenticated",
            "com.android.server.biometrics.AuthenticationClient" to "onAuthenticated",
            "com.android.server.fingerprint.AuthenticationClient" to "onAuthenticated"
        )
        candidates.forEach { (className, methodName) ->
            val clazz = XposedHelpers.findClassIfExists(className, classLoader) ?: return@forEach
            if (!hasMethod(clazz, methodName)) return@forEach
            runCatching {
                XposedBridge.hookAllMethods(clazz, methodName, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        runCatching { captureFingerprintIdentity(param, methodName) }
                            .onFailure { log("fingerprint identity capture error: ${it.message}") }
                    }
                })
                log("hooked fingerprint identity callback $className.$methodName")
            }.onFailure { log("fingerprint identity callback unavailable $className: ${it.message}") }
        }
    }

    private fun captureFingerprintIdentity(param: XC_MethodHook.MethodHookParam, methodName: String) {
        if (param.hasThrowable()) return
        val runtimeName = param.thisObject?.javaClass?.name.orEmpty().lowercase()
        val objectFingerprint = param.args.any { arg ->
            arg != null && arg.javaClass.name.lowercase().contains("fingerprint")
        }
        if (!runtimeName.contains("fingerprint") && !objectFingerprint) return
        if (methodName == "onAuthenticated" && param.args.filterIsInstance<Boolean>().firstOrNull() == false) return

        val objectId = param.args.asSequence()
            .filterNotNull()
            .filterNot { it is Number || it is Boolean || it is String }
            .mapNotNull(::readFingerprintId)
            .firstOrNull()
        val numericId = if (runtimeName.contains("authenticationclient") || runtimeName.contains("halresultcontroller")) {
            param.args.filterIsInstance<Int>().firstOrNull { it > 0 }
        } else null
        val fingerprintId = objectId ?: numericId ?: return

        val directory = File("/data/user_de/0/android/files")
        val requestFile = File(directory, "veilguard-fingerprint-request.tsv")
        if (!requestFile.isFile) return
        val request = runCatching { requestFile.readText().trim().split('\t') }.getOrNull() ?: return
        val token = request.getOrNull(0)?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{16,96}")) } ?: return
        val requestedAt = request.getOrNull(1)?.toLongOrNull() ?: return
        val now = System.currentTimeMillis()
        if (now - requestedAt !in 0..60_000L) return

        val resultFile = File(directory, "veilguard-fingerprint-result.tsv")
        if (resultFile.isFile) {
            val existing = runCatching { resultFile.readText().trim().split('\t') }.getOrNull()
            if (existing?.getOrNull(0) == token) return
        }
        val adapter = param.thisObject?.javaClass?.simpleName.orEmpty().replace('\t', '_').take(80)
        val payload = "$token\t$fingerprintId\t$now\t$adapter\n"
        val temp = File(directory, "veilguard-fingerprint-result.tmp")
        runCatching {
            temp.writeText(payload)
            if (resultFile.exists()) resultFile.delete()
            temp.renameTo(resultFile)
            File(directory, "veilguard-fingerprint-last.tsv").writeText("$fingerprintId\t$now\t$adapter\n")
            log("captured fingerprint identity through $adapter")
        }.onFailure { log("could not persist fingerprint identity: ${it.message}") }
    }

    private fun readFingerprintId(value: Any): Int? {
        listOf("getBiometricId", "getFingerId").forEach { method ->
            val id = runCatching { XposedHelpers.callMethod(value, method) as? Int }.getOrNull()
            if (id != null && id > 0) return id
        }
        listOf("mBiometricId", "mFingerId").forEach { field ->
            val id = runCatching { XposedHelpers.getIntField(value, field) }.getOrNull()
            if (id != null && id > 0) return id
        }
        return null
    }

    private fun hookRecents(classLoader: ClassLoader) {
        val clazz = XposedHelpers.findClassIfExists("com.android.server.wm.RecentTasks", classLoader) ?: return
        val methods = listOf("getRecentTasks", "getRecentTasksImpl")
        methods.filter { hasMethod(clazz, it) }.forEach { methodName ->
            XposedBridge.hookAllMethods(clazz, methodName, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    runCatching {
                        val config = loadConfig()
                        if (!config.hideRecents || config.hiddenRules.isEmpty()) return
                        val userId = param.args.filterIsInstance<Int>().lastOrNull { it in 0..999 } ?: 0
                        val tasks = resultList(param.result) ?: return
                        tasks.removeAll { task ->
                            val pkg = taskPackage(task) ?: return@removeAll false
                            val taskUser = taskUserId(task) ?: userId
                            config.hiddenRules.contains(AppRule(taskUser, pkg))
                        }
                    }.onFailure { log("recents filter error: ${it.message}") }
                }
            })
            log("hooked RecentTasks.$methodName")
        }
    }

    /**
     * A task that still has a root activity is moved to front directly by
     * ActivityTaskSupervisor.startActivityFromRecents and never reaches ActivityStarter.
     */
    /** Packages whose activities may come to front while a protected app is still logically in use. */
    private val exitExemptPackages = setOf(
        MODULE_PACKAGE, "android", "com.android.systemui", "com.android.permissioncontroller",
        "com.google.android.permissioncontroller", "com.android.intentresolver", "com.android.packageinstaller"
    )

    /** Drops unlock sessions of other apps as soon as a different app's activity is resumed. */
    private fun hookRelockOnExit(classLoader: ClassLoader) {
        val clazz = XposedHelpers.findClassIfExists("com.android.server.wm.ActivityTaskManagerService", classLoader)
            ?: return
        val name = listOf("setLastResumedActivityUncheckLocked", "setResumedActivityUncheckLocked")
            .firstOrNull { hasMethod(clazz, it) } ?: return
        XposedBridge.hookAllMethods(clazz, name, object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                runCatching {
                    if (unlockedUntil.isEmpty() || !loadConfig().relockOnExit) return
                    val record = param.args.firstOrNull() ?: return
                    val pkg = XposedHelpers.getObjectField(record, "packageName") as? String ?: return
                    if (pkg in exitExemptPackages) return
                    val userId = XposedHelpers.getIntField(record, "mUserId")
                    val resumedKey = AppRule(userId, pkg).storageKey
                    unlockedUntil.keys.removeAll { it != resumedKey }
                }
            }
        })
        log("hooked ActivityTaskManagerService.$name")
    }

    private fun hookRecentsRestore(classLoader: ClassLoader) {
        val clazz = XposedHelpers.findClassIfExists("com.android.server.wm.ActivityTaskSupervisor", classLoader)
            ?: return
        if (!hasMethod(clazz, "startActivityFromRecents")) return
        XposedBridge.hookAllMethods(clazz, "startActivityFromRecents", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                runCatching {
                    val taskId = param.args.filterIsInstance<Int>().getOrNull(2) ?: return
                    val root = XposedHelpers.getObjectField(param.thisObject, "mRootWindowContainer") ?: return
                    val task = XposedHelpers.callMethod(root, "anyTaskForId", taskId) ?: return
                    val pkg = taskPackage(task) ?: return
                    val userId = taskUserId(task) ?: return
                    val intent = XposedHelpers.getObjectField(task, "intent") as? Intent ?: return
                    interceptLaunch(param, param.thisObject, Intent(intent), pkg, userId)
                }.onFailure { log("Recents restore hook error: ${it.message}") }
            }
        })
        log("hooked ActivityTaskSupervisor.startActivityFromRecents")
    }

    private fun hookUninstallProtection(classLoader: ClassLoader) {
        val candidates = listOf("com.android.server.pm.PackageManagerService", "com.android.server.pm.PackageManagerService\$PackageManagerInternalImpl")
        candidates.forEach { className ->
            val clazz = XposedHelpers.findClassIfExists(className, classLoader) ?: return@forEach
            val methods = listOf("deletePackageVersioned", "deletePackageAsUser", "deletePackageX", "deletePackage")
            methods.filter { hasMethod(clazz, it) }.forEach { methodName ->
                XposedBridge.hookAllMethods(clazz, methodName, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        runCatching {
                            val target = extractPackageName(param.args) ?: return
                            if (target != MODULE_PACKAGE) return
                            val config = loadConfig()
                            if (!config.preventUninstall || System.currentTimeMillis() < config.uninstallAllowUntil) return
                            val returnType = (param.method as? Method)?.returnType
                            when (returnType) {
                                Int::class.javaPrimitiveType -> param.result = -1
                                Boolean::class.javaPrimitiveType -> param.result = false
                                else -> if (notifyDeleteBlocked(param.args)) param.result = null
                                else param.throwable = SecurityException("VeilGuard uninstall protection is enabled")
                            }
                            log("blocked package deletion while uninstall protection is enabled")
                        }.onFailure { log("uninstall guard error: ${it.message}") }
                    }
                })
            }
        }
    }

    /** Reports DELETE_FAILED_DEVICE_POLICY_MANAGER to the delete observer so callers fail cleanly. */
    private fun notifyDeleteBlocked(args: Array<Any?>): Boolean {
        val observerClass = XposedHelpers.findClassIfExists("android.content.pm.IPackageDeleteObserver2", null)
            ?: return false
        val observer = args.firstOrNull { it != null && observerClass.isInstance(it) } ?: return false
        return runCatching {
            XposedHelpers.callMethod(observer, "onPackageDeleted", MODULE_PACKAGE, -2, "VeilGuard uninstall protection is enabled")
            true
        }.getOrDefault(false)
    }

    private fun filterPackageObjects(result: Any?, userId: Int, hidden: Set<AppRule>) {
        val list = resultList(result) ?: return
        list.removeAll { item ->
            if (item == null) return@removeAll false
            val name = runCatching { XposedHelpers.getObjectField(item, "packageName") as? String }.getOrNull()
                ?: runCatching { XposedHelpers.callMethod(item, "getPackageName") as? String }.getOrNull()
            name != null && hidden.contains(AppRule(userId, name))
        }
    }

    private fun resultList(result: Any?): MutableList<Any?>? {
        if (result == null) return null
        if (result is MutableList<*>) {
            @Suppress("UNCHECKED_CAST")
            return result as MutableList<Any?>
        }
        return runCatching { XposedHelpers.callMethod(result, "getList") as? MutableList<Any?> }.getOrNull()
    }

    private fun taskPackage(task: Any?): String? {
        if (task == null) return null
        val component = listOf("topActivity", "realActivity", "mActivityComponent").firstNotNullOfOrNull { field ->
            runCatching { XposedHelpers.getObjectField(task, field) as? ComponentName }.getOrNull()
        }
        if (component != null) return component.packageName
        val intent = runCatching { XposedHelpers.getObjectField(task, "intent") as? Intent }.getOrNull()
        return intent?.component?.packageName
    }

    private fun taskUserId(task: Any?): Int? {
        if (task == null) return null
        return listOf("mUserId", "userId").firstNotNullOfOrNull { field ->
            runCatching { XposedHelpers.getIntField(task, field) }.getOrNull()
        }
    }

    private fun extractPackageName(args: Array<Any?>): String? {
        args.filterIsInstance<String>().firstOrNull { it == MODULE_PACKAGE }?.let { return it }
        args.filterNotNull().forEach { arg ->
            val methodValue = runCatching { XposedHelpers.callMethod(arg, "getPackageName") as? String }.getOrNull()
            if (methodValue == MODULE_PACKAGE) return methodValue
            listOf("mPackageName", "packageName").forEach { field ->
                val value = runCatching { XposedHelpers.getObjectField(arg, field) as? String }.getOrNull()
                if (value == MODULE_PACKAGE) return value
            }
        }
        return null
    }

    private fun isVeilGuardOrShellCaller(args: Array<Any?>, context: Context?): Boolean {
        val allowed = setOf(MODULE_PACKAGE, "com.android.shell", "android", "com.android.systemui")
        if (args.filterIsInstance<String>().any(allowed::contains)) return true
        val pm = context?.packageManager ?: return false
        val candidates = (args.filterIsInstance<Int>().filter { it >= 10_000 || it == 1000 || it == 2000 } + Binder.getCallingUid()).distinct()
        return candidates.any { uid ->
            runCatching { pm.getPackagesForUid(uid).orEmpty().any(allowed::contains) }.getOrDefault(false)
        }
    }

    private fun writeHeartbeat(processName: String) {
        val now = System.currentTimeMillis()
        if (now - lastHeartbeatAt < 30_000L) return
        lastHeartbeatAt = now
        runCatching {
            val directory = File("/data/user_de/0/android/files")
            if (!directory.exists()) directory.mkdirs()
            File(directory, "veilguard-framework-heartbeat.tsv").writeText("$now\t$processName\n")
        }.onFailure { log("heartbeat write failed: ${it.message}") }
    }

    private fun isSettingsCaller(args: Array<Any?>, context: Context?): Boolean {
        val settingsPackages = setOf(
            "com.android.settings", "com.google.android.permissioncontroller",
            "com.android.permissioncontroller", "com.android.packageinstaller",
            "com.miui.securitycenter", "com.samsung.android.lool"
        )
        if (args.filterIsInstance<String>().any(settingsPackages::contains)) return true
        val pm = context?.packageManager ?: return false
        val candidates = (args.filterIsInstance<Int>().filter { it >= 10_000 } + Binder.getCallingUid()).distinct()
        return candidates.any { uid ->
            runCatching { pm.getPackagesForUid(uid).orEmpty().any(settingsPackages::contains) }.getOrDefault(false)
        }
    }

    private fun launchLockUi(context: Context, nonce: String, pending: PendingChallenge): Boolean {
        val lockIntent = Intent().apply {
            component = ComponentName(MODULE_PACKAGE, "$MODULE_PACKAGE.LockActivity")
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
            putExtra(EXTRA_CHALLENGE, nonce)
            putExtra(EXTRA_PACKAGE, pending.packageName)
            putExtra(EXTRA_LABEL, resolveLabel(context, pending.packageName))
        }
        return startActivityAsUser(context, lockIntent, pending.userId)
    }

    private fun registerUnlockReceiver(context: Context) {
        if (!receiverGuard.compareAndSet(false, true)) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val nonce = intent?.getStringExtra(EXTRA_CHALLENGE) ?: return
                val pending = challenges.remove(nonce) ?: return
                if (SystemClock.elapsedRealtime() - pending.createdAt > CHALLENGE_TTL_MS) {
                    log("expired challenge ignored for ${pending.key}")
                    return
                }

                val resumed = Intent(pending.originalIntent).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    addCategory(RESUME_CATEGORY + nonce)
                }
                resumeTokens[nonce] = pending.key
                if (!startActivityAsUser(context ?: return, resumed, pending.userId)) {
                    resumeTokens.remove(nonce)
                    activeChallenges.remove(pending.key, nonce)
                    log("failed to resume ${pending.key} after authentication")
                } else {
                    log("authenticated launch resumed for ${pending.key}")
                }
            }
        }
        try {
            val filter = IntentFilter(UNLOCK_ACTION)
            // The lock screen can run in a secondary Android user. Register the
            // permission-protected callback for all users, not just system user 0.
            val allUsers = XposedHelpers.getStaticObjectField(UserHandle::class.java, "ALL")
            runCatching {
                if (Build.VERSION.SDK_INT >= 33) {
                    XposedHelpers.callMethod(
                        context, "registerReceiverAsUser", receiver, allUsers, filter,
                        UNLOCK_PERMISSION, null, Context.RECEIVER_EXPORTED
                    )
                } else {
                    XposedHelpers.callMethod(
                        context, "registerReceiverAsUser", receiver, allUsers, filter,
                        UNLOCK_PERMISSION, null
                    )
                }
            }.onFailure { allUsersError ->
                log("all-user unlock receiver unavailable: ${allUsersError.message}; falling back to system user")
                if (Build.VERSION.SDK_INT >= 33) {
                    context.registerReceiver(receiver, filter, UNLOCK_PERMISSION, null, Context.RECEIVER_EXPORTED)
                } else {
                    @Suppress("DEPRECATION")
                    context.registerReceiver(receiver, filter, UNLOCK_PERMISSION, null)
                }
            }
        } catch (error: Throwable) {
            receiverGuard.set(false)
            log("unlock receiver registration failed: ${error.message}")
        }
    }

    private fun startActivityAsUser(context: Context, intent: Intent, userId: Int): Boolean {
        return runCatching {
            val userHandle = XposedHelpers.callStaticMethod(UserHandle::class.java, "of", userId)
            XposedHelpers.callMethod(context, "startActivityAsUser", intent, userHandle)
            true
        }.getOrElse { error ->
            if (userId == 0) {
                runCatching { context.startActivity(intent); true }.getOrDefault(false)
            } else {
                log("startActivityAsUser($userId) failed: ${error.message}")
                false
            }
        }
    }

    /** System context, resolved lazily so filters work before the first locked launch. */
    private fun sysCtx(): Context? {
        systemContext?.let { return it }
        val resolved = runCatching {
            val thread = XposedHelpers.callStaticMethod(
                XposedHelpers.findClass("android.app.ActivityThread", null), "currentActivityThread"
            )
            XposedHelpers.callMethod(thread, "getSystemContext") as? Context
        }.getOrNull()
        if (resolved != null) systemContext = resolved
        return resolved
    }

    private fun getSystemContext(service: Any): Context? {
        val direct = runCatching { XposedHelpers.getObjectField(service, "mContext") as? Context }.getOrNull()
        if (direct != null) return direct
        val innerService = runCatching { XposedHelpers.getObjectField(service, "mService") }.getOrNull()
            ?: return null
        return runCatching { XposedHelpers.getObjectField(innerService, "mContext") as? Context }.getOrNull()
    }

    private fun resolvePackage(intent: Intent, service: Any): String? {
        val component = intent.component
        if (component != null) return component.packageName
        val explicitPackage = intent.`package`
        if (explicitPackage != null) return explicitPackage
        val context = getSystemContext(service) ?: return null
        return runCatching {
            context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName
        }.getOrNull()
    }

    private fun resolveLabel(context: Context, packageName: String): String {
        return runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getApplicationInfo(packageName, 0).loadLabel(context.packageManager).toString()
        }.getOrDefault(packageName)
    }

    private fun loadConfig(): GuardConfig {
        writeHeartbeat("android")
        val now = SystemClock.elapsedRealtime()
        // File.lastModified() has millisecond precision. A short refresh ceiling
        // prevents same-size, same-millisecond rule edits from remaining stale.
        if (now - cachedConfigCheckedAt < 200L) return cachedConfig
        synchronized(this) {
            val checkedAt = SystemClock.elapsedRealtime()
            if (checkedAt - cachedConfigCheckedAt < 200L) return cachedConfig
            val file = File(CONFIG_PATH)
            val modified = runCatching { file.lastModified() }.getOrDefault(-1L)
            val length = runCatching { file.length() }.getOrDefault(-1L)
            if (modified != cachedConfigModified || length != cachedConfigLength ||
                checkedAt - cachedConfigLoadedAt > 1_500L) {
                val loaded = runCatching { GuardConfigCodec.decode(file.readText()) }.getOrNull()
                if (loaded != null) {
                    cachedConfig = loaded
                    cachedConfigModified = modified
                    cachedConfigLength = length
                    cachedConfigLoadedAt = checkedAt
                }
            }
            cachedConfigCheckedAt = checkedAt
            return cachedConfig
        }
    }

    private fun newNonce(): String {
        val bytes = ByteArray(32).also(random::nextBytes)
        return android.util.Base64.encodeToString(
            bytes,
            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
        )
    }

    // ActivityManager.START_SUCCESS / START_ABORTED. START_ABORTED is never returned externally,
    // ActivityStarter maps it to START_SUCCESS. Fatal codes (-100..-1) make callers throw.
    private fun startCanceledResult(param: XC_MethodHook.MethodHookParam): Any? {
        val method = param.method as? Method ?: return null
        if (method.returnType != Int::class.javaPrimitiveType) return null
        return if (method.declaringClass.simpleName == "ActivityStarter") 102 else 0
    }

    private fun hasMethod(clazz: Class<*>, name: String): Boolean =
        clazz.declaredMethods.any { it.name == name } || clazz.methods.any { it.name == name }

    private fun log(message: String) {
        XposedBridge.log("$TAG $message")
    }
}
