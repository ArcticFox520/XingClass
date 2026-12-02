package com.xingclass.app.data.datasource.cquet

import com.xingclass.app.domain.datasource.AuthProvider
import com.xingclass.app.domain.datasource.CourseDataSource
import com.xingclass.app.domain.datasource.CourseProvider
import com.xingclass.app.domain.model.DataSourceCapabilities
import com.xingclass.app.domain.model.DataSourceDescriptor
import com.xingclass.app.domain.model.LoginUiSpec
import com.xingclass.app.domain.model.RefreshPolicy

/**
 * Second data source: the school's 教务 system (CQUET / 重庆电子科技职业大学).
 *
 * It uses a different login (account + verification code delivered by enterprise WeChat),
 * a different course transport (server-rendered HTML) and no recoverable password. None of that
 * leaks into Core/UI: the only shared contract is [CourseDataSource].
 */
class CquetDataSource(
    override val authProvider: AuthProvider,
    override val courseProvider: CourseProvider,
) : CourseDataSource {

    override val descriptor: DataSourceDescriptor = DataSourceDescriptor(
        id = ID,
        displayName = "学校教务",
        subtitle = "重庆电子科技职业大学",
        isDefault = false,
        login = LoginUiSpec.AccountSmsCode,
        capabilities = DataSourceCapabilities(
            supportsPasswordLogin = false,
            supportsSmsCodeLogin = true,
            supportsAutomaticRecovery = false,
            supportsBackgroundRefresh = true,
            supportsManualRefresh = true,
            refreshPolicy = RefreshPolicy.ON_OPEN,
        ),
    )

    companion object {
        const val ID = "cquet"
    }
}
