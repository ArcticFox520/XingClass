package com.xingclass.app.data.datasource.cquet

import com.xingclass.app.data.mapper.CourseMapper
import com.xingclass.app.domain.model.Course
import com.xingclass.app.domain.model.GridSpec

/**
 * Parsed result of the school's "my timetable" HTML widget.
 *
 * The page is rendered server-side as one table: five period blocks (1-2, 3-4, 5-6, 7-8,
 * 9-10-11) by seven day columns. Each course cell carries a `title` attribute containing the
 * course name, week/day/period and location. The last script tag also publishes
 * "第N周/M周", which is the authoritative teaching-week answer even for an empty week.
 */
data class CquetWeek(
    val courses: List<Course>,
    val week: Int,
    val maxWeek: Int,
    /** 10 entries, one per grid period; a 2-period block shares the block's clock range. */
    val lessonTimes: List<String>,
)

/**
 * Defensive parser for that HTML. It never throws on malformed input: a page that cannot be
 * recognised returns null and the caller treats it as a fetch failure (cache is kept).
 */
object CquetScheduleParser {

    private val ROW_REGEX = Regex("<tr\\b[^>]*>(.*?)</tr>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val CELL_REGEX = Regex("<td\\b[^>]*>(.*?)</td>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val PARAGRAPH_REGEX = Regex(
        "<p\\b((?:[^>\"']|\"[^\"]*\"|'[^']*')*)>(.*?)</p>",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )
    private val TITLE_ATTRIBUTE_REGEX = Regex("\\btitle\\s*=\\s*(['\"])(.*?)\\1", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    // The captured markup uses both `<br/>` and the (invalid but tolerated) `</br>`.
    private val BREAK_REGEX = Regex("</?br\\s*/?>", RegexOption.IGNORE_CASE)
    private val TAG_REGEX = Regex("<[^>]+>")
    private val CLOCK_REGEX = Regex("(\\d{1,2}:\\d{2})\\s*[-~—–]\\s*(\\d{1,2}:\\d{2})")
    private val PERIOD_RANGE_REGEX = Regex("\\[(\\d{1,2})\\s*-\\s*(\\d{1,2})\\]\\s*节")
    private val WEEK_LABEL_REGEX = Regex("第\\s*(\\d{1,2})\\s*周\\s*</span>\\s*/\\s*(\\d{1,2})\\s*周", RegexOption.IGNORE_CASE)
    private val WEEK_FALLBACK_REGEX = Regex("第\\s*(\\d{1,2})\\s*周\\s*/\\s*(\\d{1,2})\\s*周")
    private val COURSE_WEEK_REGEX = Regex("第\\s*(\\d{1,2})\\s*周")

    private const val MAX_PERIODS = GridSpec.PERIODS

    /** True when the body is the "please log in" script rather than a timetable. */
    fun isLoginRedirect(html: String): Boolean {
        if (html.isBlank()) return true
        val lower = html.lowercase()
        return (lower.contains("window.location.href") &&
            (lower.contains("sso.cqcet.edu.cn") ||
                lower.contains("sso.cquet.edu.cn") ||
                lower.contains("login"))) ||
            lower.contains("<title>登录</title>") ||
            lower.contains("请重新登录") ||
            lower.contains("请登录")
    }

    fun parse(html: String): CquetWeek? {
        if (html.isBlank()) return null
        if (!html.contains("<table", ignoreCase = true) && !html.contains("kb_table", ignoreCase = true)) {
            return null
        }

        val weekLabel = WEEK_LABEL_REGEX.find(html) ?: WEEK_FALLBACK_REGEX.find(html)
        val lessonTimes = MutableList(MAX_PERIODS) { "" }
        val courses = mutableListOf<Course>()
        val seenIds = HashSet<String>()
        val mapper = CourseMapper()

        for (row in ROW_REGEX.findAll(html)) {
            val rowHtml = row.groupValues[1]
            if (rowHtml.contains("<th", ignoreCase = true)) continue
            val cells = CELL_REGEX.findAll(rowHtml).map { it.groupValues[1] }.toList()
            if (cells.size < 2) continue
            val header = cells.first()
            val periods = parsePeriods(header)
            if (periods.isEmpty()) continue
            val rowStart = periods.first()
            val rowEnd = periods.last().coerceAtMost(MAX_PERIODS)
            val clock = CLOCK_REGEX.find(header)
            if (clock != null) {
                val range = "${clock.groupValues[1]}-${clock.groupValues[2]}"
                periods.forEach { period ->
                    if (period in 1..MAX_PERIODS) lessonTimes[period - 1] = range
                }
            }

            cells.drop(1).take(GridSpec.DAYS).forEachIndexed { dayIndex, cell ->
                for (paragraph in PARAGRAPH_REGEX.findAll(cell)) {
                    val course = parseCourse(
                        dayIndex = dayIndex,
                        rowStart = rowStart,
                        rowEnd = rowEnd,
                        attributes = paragraph.groupValues[1],
                        innerHtml = paragraph.groupValues[2],
                        mapper = mapper,
                    ) ?: continue
                    if (seenIds.add(course.id)) courses.add(course)
                }
            }
        }

        val firstCourseWeek = COURSE_WEEK_REGEX.find(html)?.groupValues?.get(1)?.toIntOrNull()
        val week = weekLabel?.groupValues?.get(1)?.toIntOrNull() ?: firstCourseWeek ?: return null
        val maxWeek = weekLabel?.groupValues?.get(2)?.toIntOrNull()?.coerceAtLeast(week)
            ?: maxOf(week, 1)
        if (week <= 0) return null

        courses.sortWith(compareBy({ it.day }, { it.start }, { it.title }))
        return CquetWeek(
            courses = courses,
            week = week.coerceAtMost(maxWeek),
            maxWeek = maxWeek,
            lessonTimes = lessonTimes,
        )
    }

    private fun parseCourse(
        dayIndex: Int,
        rowStart: Int,
        rowEnd: Int,
        attributes: String,
        innerHtml: String,
        mapper: CourseMapper,
    ): Course? {
        val titleAttribute = TITLE_ATTRIBUTE_REGEX.find(attributes)?.groupValues?.get(2)
        val fields = parseFields(titleAttribute)
        val innerLines = innerHtml
            .replace(BREAK_REGEX, "\n")
            .replace(TAG_REGEX, "")
            .decodeEntities()
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val title = fields["课程名称"]?.takeIf { it.isNotBlank() }
            ?: innerLines.firstOrNull()
            ?: return null
        if (title.isBlank()) return null

        val timeText = fields["上课时间"]
        val range = timeText?.let { PERIOD_RANGE_REGEX.find(it) }
        val start = range?.groupValues?.get(1)?.toIntOrNull() ?: rowStart
        val rawEnd = range?.groupValues?.get(2)?.toIntOrNull() ?: rowEnd
        if (start !in 1..MAX_PERIODS) return null
        val end = rawEnd.coerceIn(start, MAX_PERIODS)
        val span = end - start + 1

        val location = fields["上课地点"]?.takeIf { it.isNotBlank() }
            ?: innerLines.getOrNull(1)

        val hash = titleHash("$title|${location.orEmpty()}")
        return Course(
            id = "cquet-$dayIndex-$start-$span-$hash",
            day = dayIndex,
            start = start,
            span = span,
            title = title,
            location = location?.trim()?.takeIf { it.isNotEmpty() },
            // The timetable widget does not expose a teacher column.
            teacher = null,
            color = mapper.colorFor(title),
        )
    }

    private fun parseFields(titleAttribute: String?): Map<String, String> {
        if (titleAttribute.isNullOrBlank()) return emptyMap()
        return titleAttribute
            .split(BREAK_REGEX)
            .map { it.trim() }
            .mapNotNull { segment ->
                val separator = segment.indexOfFirst { it == '：' || it == ':' }
                if (separator <= 0) return@mapNotNull null
                val name = segment.substring(0, separator).trim()
                val value = segment.substring(separator + 1).trim().decodeEntities()
                if (name.isEmpty()) null else name to value
            }
            .toMap()
    }

    private fun parsePeriods(headerHtml: String): List<Int> {
        val text = headerHtml.replace(TAG_REGEX, " ").decodeEntities()
        val match = Regex("([0-9]+(?:\\s*,\\s*[0-9]+)*)\\s*节").find(text) ?: return emptyList()
        return match.groupValues[1]
            .split(',')
            .mapNotNull { it.trim().toIntOrNull() }
            .filter { it in 1..(MAX_PERIODS + 1) }
            .distinct()
    }

    private fun String.decodeEntities(): String = this
        .replace("&nbsp;", " ")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&#x27;", "'")
        .replace("&amp;", "&")

    private fun titleHash(title: String): Int {
        var hash = 0
        for (character in title.trim()) {
            hash = 31 * hash + character.code
        }
        return hash
    }
}
