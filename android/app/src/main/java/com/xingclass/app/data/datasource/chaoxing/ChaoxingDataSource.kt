package com.xingclass.app.data.datasource.chaoxing

import com.xingclass.app.domain.datasource.CourseDataSource
import com.xingclass.app.domain.datasource.CourseProvider
import com.xingclass.app.domain.datasource.AuthProvider
import com.xingclass.app.domain.model.DataSourceCapabilities
import com.xingclass.app.domain.model.DataSourceDescriptor
import com.xingclass.app.domain.model.LoginUiSpec
import com.xingclass.app.domain.model.RefreshPolicy

/**
 * Chaoxing (学习通): the default source and the only one that can recover a session automatically.
 */
class ChaoxingDataSource(
    override val authProvider: AuthProvider,
    override val courseProvider: CourseProvider,
) : CourseDataSource {

    override val descriptor: DataSourceDescriptor = DataSourceDescriptor(
        id = ID,
        displayName = "学习通",
        subtitle = "超星课程表",
        isDefault = true,
        login = LoginUiSpec.AccountPassword,
        capabilities = DataSourceCapabilities(
            supportsPasswordLogin = true,
            supportsAutomaticRecovery = true,
            supportsBackgroundRefresh = true,
            supportsManualRefresh = true,
            refreshPolicy = RefreshPolicy.ON_OPEN,
        ),
    )

    companion object {
        const val ID = "chaoxing"
    }
}
