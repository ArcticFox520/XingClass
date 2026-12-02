package com.xingclass.app.data.datasource.cquet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CquetScheduleParserTest {

    private fun page(body: String, weekLabel: String = "<span>第16周</span>/21周"): String = """
        <script>
        javascript:$("#li_showWeek").html("<span class=\"main_text main_color\">$weekLabel");
        </script>
        <table id="tab1" class="table kb_table">
        <thead><tr><th>周/节次</th><th>星期一</th></tr></thead>
        <tbody>
        $body
        </tbody>
        </table>
    """.trimIndent()

    private fun cell(courseName: String, location: String, time: String): String =
        """<p title = '课程学分：4<br/>课程属性：必修<br/>课程名称：$courseName<br/>上课时间：$time<br/>上课地点：$location' style='text-align: left;'  >$courseName</br>$location</p>"""

    private fun row(periods: String, clock: String, dayCells: List<String>): String = buildString {
        append("<tr><td>$periods<br/>(${periods}小节)<br/>$clock</td>")
        dayCells.forEach { append("<td>$it</td>") }
        append("</tr>")
    }

    @Test
    fun `parses the week label and lesson times`() {
        val html = page(
            row("1,2节", "08:30-10:05", listOf(cell("高等数学", "启智楼C103", "第16周 星期一 [01-02]节")) + List(6) { "" }),
        )

        val week = CquetScheduleParser.parse(html)

        assertEquals(16, week?.week)
        assertEquals(21, week?.maxWeek)
        assertEquals(10, week?.lessonTimes?.size)
        assertEquals("08:30-10:05", week?.lessonTimes?.get(0))
        assertEquals("08:30-10:05", week?.lessonTimes?.get(1))
    }

    @Test
    fun `parses a course from the title attribute`() {
        val html = page(
            row("1,2节", "08:30-10:05", listOf(cell("高等数学", "启智楼C103", "第16周 星期一 [01-02]节")) + List(6) { "" }),
        )

        val course = CquetScheduleParser.parse(html)!!.courses.single()

        assertEquals(0, course.day)
        assertEquals(1, course.start)
        assertEquals(2, course.span)
        assertEquals("高等数学", course.title)
        assertEquals("启智楼C103", course.location)
        assertNull("the timetable widget has no teacher column", course.teacher)
    }

    @Test
    fun `parses the day from the column not from the Chinese weekday text`() {
        val html = page(
            row("1,2节", "08:30-10:05", List(2) { "" } + cell("星期三的课", "A1", "第16周 星期三 [01-02]节") + List(4) { "" }),
        )

        val course = CquetScheduleParser.parse(html)!!.courses.single()

        assertEquals(2, course.day)
    }

    @Test
    fun `multiple courses in one cell are all parsed`() {
        val html = page(
            row(
                "1,2节",
                "08:30-10:05",
                listOf(
                    cell("课程甲", "A1", "第16周 星期一 [01-02]节") +
                        cell("课程乙", "B2", "第16周 星期一 [01-02]节"),
                ) + List(6) { "" },
            ),
        )

        val courses = CquetScheduleParser.parse(html)!!.courses

        assertEquals(2, courses.size)
        assertEquals(setOf("课程甲", "课程乙"), courses.map { it.title }.toSet())
    }

    @Test
    fun `period 9-10-11 block is clamped to the 10-period grid`() {
        val html = page(
            row("9,10,11节", "18:30-20:55", listOf(cell("晚课", "A1", "第16周 星期一 [09-11]节")) + List(6) { "" }),
        )

        val course = CquetScheduleParser.parse(html)!!.courses.single()

        assertEquals(9, course.start)
        assertEquals(2, course.span)
        assertEquals("18:30-20:55", CquetScheduleParser.parse(html)?.lessonTimes?.get(8))
        assertEquals("18:30-20:55", CquetScheduleParser.parse(html)?.lessonTimes?.get(9))
    }

    @Test
    fun `an empty week is a valid response`() {
        val html = page("")

        val week = CquetScheduleParser.parse(html)

        assertEquals(16, week?.week)
        assertEquals(21, week?.maxWeek)
        assertTrue(week!!.courses.isEmpty())
    }

    @Test
    fun `entity encoded text is decoded`() {
        val html = page(
            row("1,2节", "08:30-10:05", listOf(cell("C&amp;A 课程", "A&amp;B 楼", "第16周 星期一 [01-02]节")) + List(6) { "" }),
        )

        val course = CquetScheduleParser.parse(html)!!.courses.single()

        assertEquals("C&A 课程", course.title)
        assertEquals("A&B 楼", course.location)
    }

    @Test
    fun `login redirect page is recognised`() {
        val html = "<script languge='javascript'>window.location.href='http://sso.cqcet.edu.cn?service=...'</script>"

        assertTrue(CquetScheduleParser.isLoginRedirect(html))
        assertNull(CquetScheduleParser.parse(html))
    }

    @Test
    fun `a normal page is not a login redirect`() {
        assertFalse(CquetScheduleParser.isLoginRedirect(page("")))
        assertFalse(
            CquetScheduleParser.isLoginRedirect(
                "<title>教学一体化服务平台</title><a href=\"https://sso.cquet.edu.cn/logout\">退出</a>",
            ),
        )
    }

    @Test
    fun `a table without a week label is rejected`() {
        val html = "<table><tbody><tr><td>1,2节<br/>08:30-10:05</td><td></td></tr></tbody></table>"

        assertNull(CquetScheduleParser.parse(html))
    }

    @Test
    fun `garbage html is rejected without throwing`() {
        assertNull(CquetScheduleParser.parse(""))
        assertNull(CquetScheduleParser.parse("<html><body>hello</body></html>"))
    }
}
