package dev.lunyx.veilguard

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast

class VeilGuardAdminReceiver : DeviceAdminReceiver() {
    override fun onDisableRequested(context: Context, intent: Intent): CharSequence =
        "VeilGuard uninstall protection is being disabled. After confirmation, the app can be removed."

    override fun onDisabled(context: Context, intent: Intent) {
        Toast.makeText(context, "VeilGuard device-admin protection disabled.", Toast.LENGTH_LONG).show()
    }
}
