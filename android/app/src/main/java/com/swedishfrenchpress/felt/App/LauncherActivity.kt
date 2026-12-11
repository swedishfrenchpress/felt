package com.swedishfrenchpress.felt.App

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * What the home screen icon opens. Every `<activity-alias>` in `AppIconSwitcher`
 * points here, and this hands the launch straight to [MainActivity] in felt's
 * own task, then closes.
 *
 * Android closes a task whose launch entry is turned off. If an icon opened
 * MainActivity directly, switching icons in Settings, which turns the old
 * alias off, would close felt. Started from here, felt's task never depends
 * on an icon alias.
 */
class LauncherActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The launch's extras (the debug build's launch switches) go along.
        startActivity(
            Intent(intent)
                .setClass(this, MainActivity::class.java)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        finish()
    }
}
