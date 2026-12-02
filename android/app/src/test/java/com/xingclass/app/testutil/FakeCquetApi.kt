package com.xingclass.app.testutil

import com.xingclass.app.core.AppResult
import com.xingclass.app.data.datasource.cquet.CquetApi
import com.xingclass.app.data.datasource.cquet.CquetWeek
import com.xingclass.app.domain.model.SessionStatus
import java.time.LocalDate

/** JVM fake for the CQUET SSO + HTML client. */
class FakeCquetApi(
    var defaultWeek: AppResult<CquetWeek> = AppResult.Success(
        CquetWeek(emptyList(), week = 1, maxWeek = 1, lessonTimes = emptyList()),
    ),
    var sessionStatus: SessionStatus = SessionStatus.VALID,
) : CquetApi {
    val requestedDates = mutableListOf<LocalDate>()
    val weeks = mutableMapOf<LocalDate, AppResult<CquetWeek>>()
    var sessionChecks = 0

    var openOAuthResult: AppResult<Unit> = AppResult.Success(Unit)
    var openJwResult: AppResult<Unit> = AppResult.Success(Unit)
    /** When true, a successful openJwSession marks the session VALID (simulates the handshake). */
    var sessionBecomesValidOnJw: Boolean = true
    var smsCodeResult: AppResult<Unit> = AppResult.Success(Unit)
    var loginCodeResult: AppResult<Unit> = AppResult.Success(Unit)

    var openOAuthCalls = 0
    var openJwCalls = 0
    var smsCodeCalls = 0
    var loginCodeCalls = 0
    var lastUserCode: String? = null
    var lastCode: String? = null

    override suspend fun fetchWeek(date: LocalDate): AppResult<CquetWeek> {
        requestedDates += date
        return weeks[date] ?: defaultWeek
    }

    override suspend fun checkSession(): SessionStatus {
        sessionChecks++
        return sessionStatus
    }

    override suspend fun openOAuthSession(): AppResult<Unit> {
        openOAuthCalls++
        return openOAuthResult
    }

    override suspend fun openJwSession(): AppResult<Unit> {
        openJwCalls++
        if (openJwResult is AppResult.Success && sessionBecomesValidOnJw) {
            sessionStatus = SessionStatus.VALID
        }
        return openJwResult
    }

    override suspend fun requestSmsCode(userCode: String): AppResult<Unit> {
        smsCodeCalls++
        lastUserCode = userCode
        return smsCodeResult
    }

    override suspend fun loginWithSmsCode(userCode: String, code: String): AppResult<Unit> {
        loginCodeCalls++
        lastUserCode = userCode
        lastCode = code
        return loginCodeResult
    }
}

fun cquetWeek(
    week: Int = 14,
    maxWeek: Int = 21,
    courses: List<com.xingclass.app.domain.model.Course> = emptyList(),
): CquetWeek = CquetWeek(
    courses = courses,
    week = week,
    maxWeek = maxWeek,
    lessonTimes = listOf("08:30-10:05", "08:30-10:05"),
)
