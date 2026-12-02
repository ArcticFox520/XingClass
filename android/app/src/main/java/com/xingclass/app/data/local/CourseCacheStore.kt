package com.xingclass.app.data.local

import com.xingclass.app.domain.model.Course
import com.xingclass.app.domain.model.CourseCacheSnapshot
import com.xingclass.app.domain.model.GridSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Local schedule cache, isolated per data source.
 *
 * [readCurrentWeek] stores the last schedule that belonged to the source's real current week.
 * The notification engine uses it so browsing another week (or closing the app on another week)
 * cannot change "today's" notification.
 */
interface CourseCacheStore {
    suspend fun read(): CourseCacheSnapshot?
    suspend fun write(snapshot: CourseCacheSnapshot)
    suspend fun clear()

    suspend fun readCurrentWeek(): CourseCacheSnapshot? = null
    suspend fun writeCurrentWeek(snapshot: CourseCacheSnapshot) = Unit
    suspend fun clearCurrentWeek() = Unit
}

/**
 * JSON file cache in the app's private files directory.
 *
 * The file name is chosen by the caller (one per data source namespace). Writes go through a
 * temporary file so a process death cannot leave a half-written cache behind; unreadable caches
 * are discarded and treated as a cache miss.
 *
 * Schema: version 3 is a single global Chaoxing cache; version 4 adds the per-source namespace
 * and an explicit `sourceId`. A v3 file stays readable by the `chaoxing` namespace and is
 * upgraded on the next write, so migration never loses a schedule.
 */
class FileCourseCacheStore(
    private val file: File,
    private val sourceId: String = CHAOXING_SOURCE_ID,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    /**
     * Corrupt files are deleted by default (cache miss semantics). Migration passes false so an
     * unreadable legacy file is preserved for manual recovery.
     */
    private val deleteInvalidData: Boolean = true,
    private val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    },
) : CourseCacheStore {

    private val currentWeekFile = File(file.parentFile, currentWeekName(file.name))

    override suspend fun read(): CourseCacheSnapshot? = withContext(ioDispatcher) {
        readFile(file)
    }

    override suspend fun write(snapshot: CourseCacheSnapshot) = withContext(ioDispatcher) {
        writeFile(file, snapshot)
    }

    override suspend fun clear() = withContext(ioDispatcher) {
        deleteFile(file)
        deleteFile(currentWeekFile)
        Unit
    }

    override suspend fun readCurrentWeek(): CourseCacheSnapshot? = withContext(ioDispatcher) {
        readFile(currentWeekFile)
    }

    override suspend fun writeCurrentWeek(snapshot: CourseCacheSnapshot) = withContext(ioDispatcher) {
        writeFile(currentWeekFile, snapshot)
    }

    override suspend fun clearCurrentWeek() = withContext(ioDispatcher) {
        deleteFile(currentWeekFile)
        Unit
    }

    private fun readFile(target: File): CourseCacheSnapshot? {
        if (!target.isFile) return null
        return try {
            val envelope = json.decodeFromString<CacheEnvelope>(target.readText())
            when {
                envelope.version == CACHE_VERSION -> {
                    // A v4 file from another source is never returned for this namespace.
                    if (envelope.sourceId != sourceId) return null
                    envelope.toSnapshot()
                }

                envelope.version == LEGACY_VERSION -> {
                    // Legacy single-file cache belongs to Chaoxing. A different namespace must
                    // not delete it: migration is driven by the Chaoxing namespace.
                    if (sourceId == CHAOXING_SOURCE_ID) envelope.toSnapshot() else null
                }

                else -> {
                    if (deleteInvalidData) runCatching { target.delete() }
                    null
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            if (deleteInvalidData) runCatching { target.delete() }
            null
        }
    }

    private fun writeFile(target: File, snapshot: CourseCacheSnapshot) {
        target.parentFile?.mkdirs()
        val payload = json.encodeToString(
            CacheEnvelope(
                version = CACHE_VERSION,
                sourceId = sourceId,
                savedAtMillis = snapshot.savedAtMillis,
                courses = snapshot.courses,
                week = snapshot.week,
                realCurrentWeek = snapshot.realCurrentWeek,
                maxWeek = snapshot.maxWeek,
                lessonTimes = snapshot.lessonTimes,
            ),
        )
        val temporary = File(target.parentFile, "${target.name}.tmp")
        temporary.writeText(payload)
        if (!temporary.renameTo(target)) {
            // Extremely defensive: rename can fail on unusual storage; fall back to copy.
            temporary.copyTo(target, overwrite = true)
            temporary.delete()
        }
    }

    private fun deleteFile(target: File) {
        runCatching { target.delete() }
        runCatching { File(target.parentFile, "${target.name}.tmp").delete() }
    }

    private fun CacheEnvelope.toSnapshot(): CourseCacheSnapshot? {
        val safeMaxWeek = maxWeek.coerceAtLeast(1)
        val validCourses = courses.filter(::isPlausible)
        return CourseCacheSnapshot(
            courses = validCourses,
            savedAtMillis = savedAtMillis,
            week = week.coerceIn(1, safeMaxWeek),
            realCurrentWeek = realCurrentWeek.coerceIn(1, safeMaxWeek),
            maxWeek = safeMaxWeek,
            lessonTimes = lessonTimes,
        )
    }

    private fun isPlausible(course: Course): Boolean =
        course.day in 0 until GridSpec.DAYS &&
            course.start in 1..GridSpec.PERIODS &&
            course.span >= 1 &&
            course.start + course.span - 1 <= GridSpec.PERIODS &&
            course.title.isNotBlank()

    @Serializable
    private data class CacheEnvelope(
        val version: Int,
        val sourceId: String? = null,
        val savedAtMillis: Long,
        val courses: List<Course>,
        val week: Int = 1,
        val realCurrentWeek: Int = 1,
        val maxWeek: Int = 1,
        val lessonTimes: List<String> = emptyList(),
    )

    companion object {
        const val CACHE_VERSION = 4
        const val LEGACY_VERSION = 3
        const val CHAOXING_SOURCE_ID = "chaoxing"

        fun currentWeekName(fileName: String): String {
            val base = fileName.removeSuffix(".json")
            return "$base-current.json"
        }
    }
}
