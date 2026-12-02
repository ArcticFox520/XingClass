package com.xingclass.app.keepalive

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/**
 * Standard Android keep-alive/autostart capabilities. Vendor-specific strategies can implement
 * this interface without accumulating brand checks in Core.
 */
interface KeepAliveStrategy {
    val id: String

    /** Opens the most useful vendor/system screen for autostart; false when unavailable. */
    fun openAutostartSettings(activity: Activity): Boolean
}

/** Uses the public Android app-details screen; works on every device. */
class StandardKeepAliveStrategy(private val context: android.content.Context) : KeepAliveStrategy {

    override val id: String = "standard"

    override fun openAutostartSettings(activity: Activity): Boolean {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            activity.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
