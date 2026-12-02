package com.xingclass.app.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogSanitizerTest {

    @Test
    fun `removes account, code and long tokens from server messages`() {
        val raw = "账号 202600000001 验证码 123456 token abcdefghijklmnop1234 错误"
        val sanitized = LogSanitizer.message(raw)

        assertFalse(sanitized.contains("202600000001"))
        assertFalse(sanitized.contains("123456"))
        assertFalse(sanitized.contains("abcdefghijklmnop1234"))
        assertTrue(sanitized.contains("<num>"))
        assertTrue(sanitized.contains("<token>"))
        assertTrue(sanitized.contains("验证码"))
    }

    @Test
    fun `caps very long messages`() {
        val sanitized = LogSanitizer.message("x".repeat(500), maxLength = 40)
        assertTrue(sanitized.length <= 40)
    }
}
