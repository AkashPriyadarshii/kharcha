package io.kharcha.logic

/**
 * Support links and report templates (port of `src/utils/supportLinks.ts`).
 *
 * The two builders intentionally use different encoders because the
 * consumers do: a GitHub issue URL is parsed as a form query
 * ([URLSearchParams][formUrlEncode] semantics: `+` for spaces), while a
 * `mailto:` query follows RFC 6068 ([encodeURIComponent] semantics: `%20`).
 */
object SupportLinks {
    const val SUPPORT_EMAIL: String = "aakashpriyadarshii@gmail.com"
    const val REPO_URL: String = "https://github.com/AkashPriyadarshii/kharcha"
    const val WEBSITE_URL: String = "https://kharcha-site.vercel.app/"
    const val SUPPORT_PROJECT_URL: String = "https://buymeacoffee.com/akashpriyadarshi"

    const val MAX_REPORT_URL_LENGTH: Int = 8000

    private const val HEX = "0123456789ABCDEF"

    /** Report body skeleton with the diagnostics block appended as a footer. */
    fun buildPrefilledBody(diagnosticsText: String): String = listOf(
        "### What happened",
        "<!-- describe the bug -->",
        "",
        "### Steps to reproduce",
        "1.",
        "2.",
        "",
        "---",
        diagnosticsText,
    ).joinToString("\n")

    /**
     * Prefilled GitHub bug report. Field ids map onto
     * `.github/ISSUE_TEMPLATE/bug_report.yml`, so `diagnostics` lands in its
     * textarea. Throws instead of handing an over-long URL to the browser.
     */
    fun buildIssueUrl(versionLabel: String, diagnosticsText: String): String {
        val query = listOf(
            "template" to "bug_report.yml",
            "title" to "Bug: $versionLabel",
            "diagnostics" to diagnosticsText,
        ).joinToString("&") { (key, value) ->
            "${formUrlEncode(key)}=${formUrlEncode(value)}"
        }
        val url = "$REPO_URL/issues/new?$query"
        if (url.length > MAX_REPORT_URL_LENGTH) {
            throw IllegalArgumentException("Report is too long to open as a GitHub issue URL")
        }
        return url
    }

    /** Prefilled support email; same length guard as [buildIssueUrl]. */
    fun buildMailto(versionLabel: String, diagnosticsText: String): String {
        val subject = encodeUriComponent("$versionLabel — <one-line summary>")
        val body = encodeUriComponent(buildPrefilledBody(diagnosticsText))
        val url = "mailto:$SUPPORT_EMAIL?subject=$subject&body=$body"
        if (url.length > MAX_REPORT_URL_LENGTH) {
            throw IllegalArgumentException("Report is too long to open in a mail app")
        }
        return url
    }

    /**
     * `encodeURIComponent`: keeps `A-Z a-z 0-9 - _ . ! ~ * ' ( )`, encodes
     * spaces as `%20`, and percent-encodes every other UTF-8 byte.
     */
    internal fun encodeUriComponent(value: String): String =
        percentEncode(value, spaceAsPlus = false) {
            it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it in "-_.!~*'()"
        }

    /**
     * `URLSearchParams` serialization: keeps `A-Z a-z 0-9 * - . _`, turns a
     * space into `+`, and percent-encodes everything else (`~ ! ' ( )` included).
     */
    internal fun formUrlEncode(value: String): String =
        percentEncode(value, spaceAsPlus = true) {
            it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it in "*-._"
        }

    private inline fun percentEncode(
        value: String,
        spaceAsPlus: Boolean,
        keep: (Char) -> Boolean,
    ): String {
        val out = StringBuilder(value.length)
        // Iterating UTF-8 bytes makes multi-byte code points encode per byte
        // while keeping the ASCII keep-set check exact.
        for (byte in value.toByteArray(Charsets.UTF_8)) {
            val code = byte.toInt() and 0xFF
            when {
                spaceAsPlus && code == 0x20 -> out.append('+')
                code < 0x80 && keep(code.toChar()) -> out.append(code.toChar())
                else -> out.append('%').append(HEX[code ushr 4]).append(HEX[code and 0x0F])
            }
        }
        return out.toString()
    }
}
