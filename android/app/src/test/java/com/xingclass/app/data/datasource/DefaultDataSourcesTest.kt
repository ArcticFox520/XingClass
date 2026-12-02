package com.xingclass.app.data.datasource

import com.xingclass.app.core.AppResult
import com.xingclass.app.data.datasource.chaoxing.ChaoxingDataSource
import com.xingclass.app.data.datasource.cquet.CquetDataSource
import com.xingclass.app.domain.datasource.DataSourceRegistry
import com.xingclass.app.domain.model.LoginUiSpec
import com.xingclass.app.testutil.FakeAuthProvider
import com.xingclass.app.testutil.FakeCourseProvider
import com.xingclass.app.testutil.emptyWeek
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultDataSourcesTest {

    private fun chaoxing() = ChaoxingDataSource(
        authProvider = FakeAuthProvider(),
        courseProvider = FakeCourseProvider(AppResult.Success(emptyWeek())),
    )

    private fun cquet() = CquetDataSource(
        authProvider = FakeAuthProvider(),
        courseProvider = FakeCourseProvider(AppResult.Success(emptyWeek())),
    )

    @Test
    fun `chaoxing is the default source`() {
        val registry = DataSourceRegistry(listOf(cquet(), chaoxing()))

        assertEquals("chaoxing", registry.default.descriptor.id)
        assertEquals("学习通", registry.default.descriptor.displayName)
        assertEquals("chaoxing", registry.options.first().id)
        assertTrue(registry.default.descriptor.isDefault)
    }

    @Test
    fun `chaoxing supports password login and automatic recovery`() {
        val descriptor = chaoxing().descriptor

        assertEquals(LoginUiSpec.AccountPassword, descriptor.login)
        assertTrue(descriptor.capabilities.supportsPasswordLogin)
        assertTrue(descriptor.capabilities.supportsAutomaticRecovery)
    }

    @Test
    fun `cquet uses account plus enterprise WeChat code and no recovery`() {
        val descriptor = cquet().descriptor

        assertEquals("cquet", descriptor.id)
        assertEquals(LoginUiSpec.AccountSmsCode, descriptor.login)
        assertFalse(descriptor.capabilities.supportsPasswordLogin)
        assertTrue(descriptor.capabilities.supportsSmsCodeLogin)
        assertFalse(descriptor.capabilities.supportsAutomaticRecovery)
    }
}
