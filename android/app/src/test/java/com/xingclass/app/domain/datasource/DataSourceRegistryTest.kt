package com.xingclass.app.domain.datasource

import com.xingclass.app.core.AppResult
import com.xingclass.app.testutil.FakeActiveDataSourceStore
import com.xingclass.app.testutil.FakeAuthProvider
import com.xingclass.app.testutil.FakeCourseProvider
import com.xingclass.app.testutil.emptyWeek
import com.xingclass.app.testutil.fakeDataSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class DataSourceRegistryTest {

    private val chaoxing = fakeDataSource(
        id = "chaoxing",
        isDefault = true,
        authProvider = FakeAuthProvider(),
        courseProvider = FakeCourseProvider(AppResult.Success(emptyWeek())),
    )
    private val cquet = fakeDataSource(
        id = "cquet",
        authProvider = FakeAuthProvider(),
        courseProvider = FakeCourseProvider(AppResult.Success(emptyWeek())),
        supportsPasswordLogin = false,
        supportsSmsCodeLogin = true,
        supportsAutomaticRecovery = false,
    )

    @Test
    fun `registry returns the registered sources`() {
        val registry = DataSourceRegistry(listOf(chaoxing, cquet))

        assertEquals(2, registry.all.size)
        assertEquals("chaoxing", registry.require("chaoxing").descriptor.id)
        assertEquals("cquet", registry.find("cquet")?.descriptor?.id)
        assertNull(registry.find("missing"))
    }

    @Test
    fun `default source is the one marked default`() {
        val registry = DataSourceRegistry(listOf(cquet, chaoxing))

        assertEquals("chaoxing", registry.default.descriptor.id)
        assertEquals(listOf("chaoxing", "cquet"), registry.options.map { it.id })
    }

    @Test
    fun `duplicate ids are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            DataSourceRegistry(listOf(chaoxing, chaoxing))
        }
    }

    @Test
    fun `more than one default is rejected`() {
        val other = fakeDataSource(id = "other", isDefault = true)
        assertThrows(IllegalArgumentException::class.java) {
            DataSourceRegistry(listOf(chaoxing, other))
        }
    }

    @Test
    fun `unknown source requires an explicit failure`() {
        val registry = DataSourceRegistry(listOf(chaoxing))
        assertThrows(IllegalArgumentException::class.java) { registry.require("unknown") }
    }

    @Test
    fun `option exposes only display metadata`() {
        val registry = DataSourceRegistry(listOf(chaoxing))
        val option = registry.options.single()

        assertEquals("chaoxing", option.id)
        assertEquals("chaoxing", option.displayName)
        assertNotNull(option.subtitle)
    }

    @Test
    fun `active source store switches between known ids and ignores unknown ones`() {
        val store = FakeActiveDataSourceStore("chaoxing")
        store.setActiveSource("cquet")
        assertEquals("cquet", store.activeSourceId.value)

        store.setActiveSource("unknown")
        assertEquals("cquet", store.activeSourceId.value)
    }
}
