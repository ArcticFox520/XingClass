package com.xingclass.app

import android.app.Application
import com.xingclass.app.core.LogEvents
import com.xingclass.app.di.AppContainer
import com.xingclass.app.di.DefaultAppContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class XingClassApp : Application() {

    lateinit var container: AppContainer
        private set

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        container = DefaultAppContainer(this)
        container.logger.event(LogEvents.APP_STARTED)

        // Optional keep-alive; a missing overlay permission only degrades reliability.
        container.keepAliveManager.applyFromSettings()

        applicationScope.launch {
            try {
                container.legacyMigration.migrate()
            } catch (e: Throwable) {
                container.logger.failure(LogEvents.LEGACY_MIGRATION_FAILED, e)
            }
            // Cache-first notification restore; never opens UI and never logs in.
            container.notificationCoordinator.onAppStarted()
        }
    }
}
