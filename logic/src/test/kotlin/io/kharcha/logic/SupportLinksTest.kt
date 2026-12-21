package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SupportLinksTest {
    private val base = DiagnosticsInput(
        version = "1.0.1",
        build = "2",
        os = "Android 14",
        arch = "arm64-v8a",
        deviceModel = "Xiaomi 22111317PI",
        listenerEnabled = true,
        listenerBound = true,
        smsAccess = true,
        transactionCount = 412L,
        unrecognizedCount = 3L,
    )

    private val label = "Kharcha 1.0.1 (2)"
    private val text = Diagnostics.formatDiagnostics(base)

    // Mirrors supportLinks.test.mjs: every case is kept, none skipped.

    @Test
    fun `prefilled body contains template sections and diagnostics footer`() {
        val body = SupportLinks.buildPrefilledBody(text)
        assertTrue(body.startsWith("### What happened"))
        assertTrue(body.contains("### Steps to reproduce"))
        assertTrue(body.contains("Kharcha 1.0.1 (2) · Android 14 · arm64-v8a"))
    }

    @Test
    fun `issue url targets bug report template with encoded params`() {
        val url = SupportLinks.buildIssueUrl(label, text)
        assertTrue(url.startsWith("${SupportLinks.REPO_URL}/issues/new?"))
        assertTrue(url.contains("template=bug_report.yml"))
        assertTrue(url.contains("title=Bug%3A+Kharcha+1.0.1+%282%29"))
        assertTrue(url.contains("diagnostics="))
        assertTrue(url.contains("Xiaomi+22111317PI"))
        assertTrue(url.length < SupportLinks.MAX_REPORT_URL_LENGTH)
        assertFalse(url.contains("labels="))
    }

    @Test
    fun `mailto addresses support email with subject template`() {
        val url = SupportLinks.buildMailto(label, text)
        assertTrue(url.startsWith("mailto:${SupportLinks.SUPPORT_EMAIL}?"))
        assertTrue(url.contains("subject=Kharcha%201.0.1"))
        assertFalse(url.contains("subject=Kharcha+"))
    }

    @Test
    fun `issue url throws instead of exceeding length guard`() {
        val huge = Diagnostics.formatDiagnostics(base.copy(deviceModel = "x".repeat(9000)))
        val error = assertThrows(IllegalArgumentException::class.java) {
            SupportLinks.buildIssueUrl(label, huge)
        }
        assertTrue(error.message.orEmpty().contains("too long"))
    }

    @Test
    fun `mailto throws instead of exceeding length guard`() {
        val huge = Diagnostics.formatDiagnostics(base.copy(deviceModel = "x".repeat(9000)))
        val error = assertThrows(IllegalArgumentException::class.java) {
            SupportLinks.buildMailto(label, huge)
        }
        assertTrue(error.message.orEmpty().contains("too long"))
    }

    // Extra locks: the two encoders differ exactly where the JS spec says.

    @Test
    fun `constants match the js module`() {
        assertEquals("aakashpriyadarshii@gmail.com", SupportLinks.SUPPORT_EMAIL)
        assertEquals("https://github.com/AkashPriyadarshii/kharcha", SupportLinks.REPO_URL)
        assertEquals("https://kharcha-site.vercel.app/", SupportLinks.WEBSITE_URL)
        assertEquals("https://buymeacoffee.com/akashpriyadarshi", SupportLinks.SUPPORT_PROJECT_URL)
        assertEquals(8000, SupportLinks.MAX_REPORT_URL_LENGTH)
    }

    @Test
    fun `issue url uses form encoding while mailto uses rfc 6068`() {
        val sample = "a b~!*'()"
        assertEquals("a+b%7E%21*%27%28%29", SupportLinks.formUrlEncode(sample))
        assertEquals("a%20b~!*'()", SupportLinks.encodeUriComponent(sample))

        assertTrue(
            SupportLinks.buildIssueUrl("v1", sample)
                .contains("title=Bug%3A+v1&diagnostics=a+b%7E%21*%27%28%29"),
        )
        assertTrue(
            SupportLinks.buildMailto("v1", sample)
                .contains("a%20b~!*'()"),
        )
    }

    @Test
    fun `multibyte characters are utf8 percent encoded`() {
        val versionLabel = "v1 —"
        assertTrue(
            SupportLinks.buildIssueUrl(versionLabel, text)
                .contains("title=Bug%3A+v1+%E2%80%94"),
        )
        assertTrue(
            // The label already ends in an em dash, so the JS template adds a
            // second one: `${versionLabel} — <one-line summary>`.
            SupportLinks.buildMailto(versionLabel, text)
                .contains("subject=v1%20%E2%80%94%20%E2%80%94%20%3Cone-line%20summary%3E"),
        )
    }
}
