package dev.lunyx.veilguard

import android.app.Activity
import android.os.Build
import android.view.View
import android.view.WindowInsets

/** Pads the content for system bars; Android 15+ enforces edge-to-edge for targetSdk 35. */
abstract class BaseActivity : Activity() {
    override fun setContentView(view: View?) {
        super.setContentView(view)
        if (Build.VERSION.SDK_INT < 35) return
        val root = findViewById<View>(android.R.id.content) as View
        root.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsets.CONSUMED
        }
        root.requestApplyInsets()
    }
}
