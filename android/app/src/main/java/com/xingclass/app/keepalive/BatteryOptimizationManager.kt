package com.xingclass.app.keepalive

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import com.xingclass.app.core.LogEvents
import com.xingclass.app.core.Logger

/**
 * Battery-optimization exemption flow.
 *
 * It is always optional: a denial only means the process is more likely to be killed, never that
 * the app stops working.
 */
class BatteryOptimizationManager(
    private val context: Context,
    private val logger: Logger,
) {

    fun isIgnoringOptimizations(): Boolean {
        val powerManager = context.getSystemService(PowerManager::class.java) ?: return false
        return powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }

    /**
     * Intentional product requirement: the user explicitly asked for a battery-optimization
     * prompt. It is optional and degrading gracefully; Play policy disclosure is documented in
     * README.md. The lint warning is expected and suppressed locally.
     */
    @SuppressLint("BatteryLife")
    fun requestExemption(activity: Activity) {
        if (isIgnoringOptimizations()) return
        logger.event(LogEvents.BATTERY_OPTIMIZATION_REQUESTED)
        val direct = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}"),
        )
        val opened = runCatching {
            activity.startActivity(direct)
            true
        }.getOrDefault(false)
        if (!opened) {
            runCatching {
                activity.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }.onFailure { logger.failure(LogEvents.KEEP_ALIVE_PERMISSION_MISSING, it) }
        }
    }
}
