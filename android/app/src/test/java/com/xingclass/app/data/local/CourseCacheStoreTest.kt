package com.xingclass.app.data.local

import com.xingclass.app.domain.model.Course
import com.xingclass.app.domain.model.CourseCacheSnapshot
import com.xingclass.app.domain.model.CourseColor
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class CourseCacheStoreTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun course(
        id: String = "1",
        day: Int = 0,
        start: Int = 1,
        span: Int = 2,
    ) = Course(
        id = id,
        day = day,
        start = start,
        span = span,
        title = "高等数学",
        location = "A101",
        teacher = "张老师",
        color = CourseColor.LAVENDER,
    )

    private fun store(
        name: String = "cache.json",
        sourceId: String = "chaoxing",
    ) = FileCourseCacheStore(
        file = File(temporaryFolder.root, name),
        sourceId = sourceId,
        ioDispatcher = UnconfinedTestDispatcher(),
    )

    @Test
    fun `writes and reads a snapshot`() = runTest {
        val file = File(temporaryFolder.root, "cache.json")
        val store = FileCourseCacheStore(file, ioDispatcher = UnconfinedTestDispatcher())
        val snapshot = CourseCacheSnapshot(
            courses = listOf(course()),
            savedAtMillis = 123456L,
            week = 9,
            realCurrentWeek = 10,
            maxWeek = 22,
            lessonTimes = listOf("08:30-09:15", "09:20-10:05"),
        )

        store.write(snapshot)

        assertTrue(file.exists())
        val restored = store.read()
        assertEquals(123456L, restored?.savedAtMillis)
        assertEquals(9, restored?.week)
        assertEquals(10, restored?.realCurrentWeek)
        assertEquals(22, restored?.maxWeek)
        assertEquals(listOf("08:30-09:15", "09:20-10:05"), restored?.lessonTimes)
        assertEquals(1, restored?.courses?.size)
        assertEquals("高等数学", restored?.courses?.single()?.title)
        assertEquals("A101", restored?.courses?.single()?.location)
        assertEquals(CourseColor.LAVENDER, restored?.courses?.single()?.color)
    }

    @Test
    fun `missing cache returns null`() = runTest {
        val store = FileCourseCacheStore(
            File(temporaryFolder.root, "missing.json"),
            ioDispatcher = UnconfinedTestDispatcher(),
        )
        assertNull(store.read())
    }

    @Test
    fun `corrupt cache is discarded`() = runTest {
        val file = File(temporaryFolder.root, "corrupt.json")
        file.writeText("this is not json")
        val store = FileCourseCacheStore(file, ioDispatcher = UnconfinedTestDispatcher())

        assertNull(store.read())
        assertFalse(file.exists())
    }

    @Test
    fun `invalid courses are filtered on read`() = runTest {
        val file = File(temporaryFolder.root, "invalid.json")
        val store = FileCourseCacheStore(file, ioDispatcher = UnconfinedTestDispatcher())
        store.write(
            CourseCacheSnapshot(
                courses = listOf(course(id = "ok"), course(id = "bad", day = 9)),
                savedAtMillis = 1L,
            ),
        )

        val restored = store.read()
        assertEquals(1, restored?.courses?.size)
        assertEquals("ok", restored?.courses?.single()?.id)
    }

    @Test
    fun `clear removes the cache file`() = runTest {
        val file = File(temporaryFolder.root, "clear.json")
        val store = FileCourseCacheStore(file, ioDispatcher = UnconfinedTestDispatcher())
        store.write(CourseCacheSnapshot(listOf(course()), 1L))
        assertTrue(file.exists())

        store.clear()

        assertFalse(file.exists())
        assertNull(store.read())
    }

    @Test
    fun `caches are isolated per data source`() = runTest {
        val chaoxing = store(name = "shared.json", sourceId = "chaoxing")
        val cquet = store(name = "shared.json", sourceId = "cquet")
        chaoxing.write(CourseCacheSnapshot(listOf(course(id = "cx")), 1L))

        assertEquals("cx", chaoxing.read()?.courses?.single()?.id)
        assertNull("another source must never read this namespace", cquet.read())
    }

    @Test
    fun `legacy version 3 cache is readable only as the chaoxing namespace`() = runTest {
        val file = File(temporaryFolder.root, "legacy.json")
        file.writeText(
            """
            {
              "version": 3,
              "savedAtMillis": 42,
              "courses": [
                {"id":"old","day":0,"start":1,"span":2,"title":"旧课程"}
              ],
              "week": 5,
              "realCurrentWeek": 6,
              "maxWeek": 20,
              "lessonTimes": ["08:00-08:45"]
            }
            """.trimIndent(),
        )

        val chaoxing = FileCourseCacheStore(file, sourceId = "chaoxing", ioDispatcher = UnconfinedTestDispatcher())
        val cquet = FileCourseCacheStore(file, sourceId = "cquet", ioDispatcher = UnconfinedTestDispatcher())

        assertEquals("旧课程", chaoxing.read()?.courses?.single()?.title)
        assertNull(cquet.read())
        assertTrue("legacy data must not be deleted by the non-owning namespace", file.exists())
    }

    @Test
    fun `current week cache is written and read separately`() = runTest {
        val store = store(name = "week.json")
        val latest = CourseCacheSnapshot(listOf(course(id = "browsing")), 1L, week = 9, realCurrentWeek = 10)
        val current = CourseCacheSnapshot(listOf(course(id = "today")), 2L, week = 10, realCurrentWeek = 10)

        store.write(latest)
        store.writeCurrentWeek(current)

        assertEquals("browsing", store.read()?.courses?.single()?.id)
        assertEquals("today", store.readCurrentWeek()?.courses?.single()?.id)

        store.clearCurrentWeek()
        assertNull(store.readCurrentWeek())
        assertEquals("browsing", store.read()?.courses?.single()?.id)
    }

    @Test
    fun `clear also removes the current week cache`() = runTest {
        val store = store(name = "both.json")
        store.write(CourseCacheSnapshot(listOf(course()), 1L))
        store.writeCurrentWeek(CourseCacheSnapshot(listOf(course()), 2L))

        store.clear()

        assertNull(store.read())
        assertNull(store.readCurrentWeek())
    }
}
