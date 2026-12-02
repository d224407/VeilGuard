package dev.lunyx.veilguard.hook

import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.callbacks.XC_LoadPackage

class VeilGuardXposed : IXposedHookLoadPackage {
    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != "android" && lpparam.packageName != "system") return
        FrameworkHooks.install(lpparam.classLoader, lpparam.packageName)
    }
}
