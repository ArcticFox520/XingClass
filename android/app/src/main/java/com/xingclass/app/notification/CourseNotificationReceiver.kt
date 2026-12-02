package com.xingclass.app.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.xingclass.app.XingClassApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Alarm entry point. Re-evaluates the cached schedule and updates/cancels the single
 * notification. It never logs in and never opens UI.
 */
class CourseNotificationReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_REEVALUATE) return
        val app = context.applicationContext as? XingClassApp ?: return
        val pending = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope.launch {
            try {
                runCatching { app.container.legacyMigration.migrate() }
                app.container.notificationCoordinator.reevaluate()
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_REEVALUATE = "com.xingclass.app.action.REEVALUATE_COURSE_NOTIFICATION"
    }
}
