package com.xingclass.app.data.diagnostics

import com.xingclass.app.core.DiagnosticsLog
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DiagnosticsLoginDiagnosticsTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun create(): Pair<DiagnosticsLog, DiagnosticsLoginDiagnostics> {
        val log = DiagnosticsLog(
            file = File(temporaryFolder.root, "diagnostics.log"),
            now = { 1_700_000_000_000L },
        )
        return log to DiagnosticsLoginDiagnostics(log)
    }

    @Test
    fun `filters to authentication events and keeps their order`() {
        val (log, diagnostics) = create()
        log.info("CQUET_LOGIN_PROCESS http=200 code=1 msg=登录成功")
        log.info("COURSE_FETCH_SUCCESS week=1 count=10")
        log.info("AUTH_CODE_LOGIN_SUCCESS")
        log.info("SESSION_CHECK_VALID")

        val text = diagnostics.recentText()

        assertTrue(text.contains("CQUET_LOGIN_PROCESS"))
        assertTrue(text.contains("AUTH_CODE_LOGIN_SUCCESS"))
        assertTrue(text.contains("SESSION_CHECK_VALID"))
        assertFalse(text.contains("COURSE_FETCH_SUCCESS"))
        assertTrue(text.indexOf("CQUET_LOGIN_PROCESS") < text.indexOf("AUTH_CODE_LOGIN_SUCCESS"))
    }

    @Test
    fun `empty log returns an empty string`() {
        val (_, diagnostics) = create()
        assertTrue(diagnostics.recentText().isEmpty())
    }
}
