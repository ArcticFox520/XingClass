package com.xingclass.app.keepalive

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import com.xingclass.app.core.LogEvents
import com.xingclass.app.core.Logger
import com.xingclass.app.domain.repository.SettingsRepository

/** Current permission state shown in Settings. */
data class KeepAlivePermissions(
    val overlayGranted: Boolean,
    val batteryOptimizationIgnored: Boolean,
    val notificationsEnabled: Boolean,
)

/**
 * Owns every background-keepalive concern: the optional overlay, the battery-optimization prompt,
 * the standard autostart entry, and boot recovery. It never throws when a permission is missing.
 */
class KeepAliveManager(
    private val context: Context,
    private val settings: SettingsRepository,
    private val logger: Logger,
) {

    private val overlay = OverlayKeepAlive(context, logger)
    private val battery = BatteryOptimizationManager(context, logger)
    private val strategy = StandardKeepAliveStrategy(context)

    fun permissions(): KeepAlivePermissions = KeepAlivePermissions(
        overlayGranted = overlay.canDraw(),
        batteryOptimizationIgnored = battery.isIgnoringOptimizations(),
        notificationsEnabled = runCatching {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }.getOrDefault(false),
    )

    /** Applies the persisted setting; called on app start, after boot and after the user toggles. */
    fun applyFromSettings() {
        if (!settings.keepAliveEnabled.value) {
            overlay.hide()
            return
        }
        if (overlay.canDraw()) {
            overlay.show()
        } else {
            logger.event(LogEvents.KEEP_ALIVE_PERMISSION_MISSING)
            overlay.hide()
        }
    }

    fun setEnabled(enabled: Boolean) {
        settings.setKeepAliveEnabled(enabled)
        if (enabled) {
            applyFromSettings()
        } else {
            overlay.hide()
        }
    }

    fun requestOverlayPermission(activity: Activity) {
        if (overlay.canDraw()) {
            applyFromSettings()
            return
        }
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        )
        runCatching { activity.startActivity(intent) }
            .onFailure { logger.failure(LogEvents.KEEP_ALIVE_PERMISSION_MISSING, it) }
    }

    fun requestBatteryOptimizationExemption(activity: Activity) {
        battery.requestExemption(activity)
    }

    fun openAutostartSettings(activity: Activity) {
        if (!strategy.openAutostartSettings(activity)) {
            logger.event(LogEvents.KEEP_ALIVE_PERMISSION_MISSING)
        }
    }

    fun openNotificationSettings(activity: Activity) {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        runCatching { activity.startActivity(intent) }
            .onFailure { logger.failure(LogEvents.KEEP_ALIVE_PERMISSION_MISSING, it) }
    }

    /** Called from BOOT_COMPLETED / MY_PACKAGE_REPLACED. Never opens UI, never logs in. */
    fun onBoot() {
        if (settings.keepAliveEnabled.value) applyFromSettings()
    }
}
