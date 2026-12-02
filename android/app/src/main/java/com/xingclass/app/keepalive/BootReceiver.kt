package com.xingclass.app.keepalive

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.xingclass.app.XingClassApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Restores keep-alive and notification scheduling after a reboot or an app update.
 *
 * It never opens UI, never starts a login flow and only uses the cache (plus a valid existing
 * session if one is still present).
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }
        val app = context.applicationContext as? XingClassApp ?: return
        val pending = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope.launch {
            try {
                runCatching { app.container.legacyMigration.migrate() }
                app.container.keepAliveManager.onBoot()
                app.container.notificationCoordinator.reevaluate()
            } finally {
                pending.finish()
            }
        }
    }
}
