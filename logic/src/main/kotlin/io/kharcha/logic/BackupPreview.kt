package io.kharcha.logic

sealed interface BackupPreviewResult {
    data class Count(val count: Int) : BackupPreviewResult
    data class Error(val error: String) : BackupPreviewResult
}

/**
 * Port of `backupPreview.ts`: enumeration-only preview of a backup JSON
 * payload. Full entry validation stays in the restore path.
 *
 * No JSON library exists in :logic, so a strict recursive-descent parser
 * (stdlib only) validates the whole document and walks its structure —
 * malformed JSON (including trailing content, bad escapes, leading-zero
 * numbers) maps to the Invalid-JSON error exactly as JS `JSON.parse`.
 */
object BackupPreview {
    private const val INVALID_JSON = "Invalid JSON — paste the complete backup, then tap Restore again."
    private const val INVALID_BACKUP = "Invalid backup JSON — choose a Kharcha backup file, then try again."

    fun summarizeBackupJson(raw: String): BackupPreviewResult {
        val parsed = try {
            JsonParser(raw).parseDocument()
        } catch (_: ParseFail) {
            return BackupPreviewResult.Error(INVALID_JSON)
        }
        if (parsed !is Map<*, *>) return BackupPreviewResult.Error(INVALID_BACKUP)
        val transactions = parsed["transactions"]
        if (transactions !is List<*>) return BackupPreviewResult.Error(INVALID_BACKUP)
        return BackupPreviewResult.Count(transactions.size)
    }

    private class ParseFail : Exception()

    /** Minimal strict JSON parser: values are Map/List/String/Double/Boolean/null. */
    private class JsonParser(private val s: String) {
        private var i = 0

        fun parseDocument(): Any? {
            val v = parseValue()
            skipWs()
            if (i != s.length) throw ParseFail()
            return v
        }

        private fun skipWs() {
            while (i < s.length && (s[i] == ' ' || s[i] == '\t' || s[i] == '\n' || s[i] == '\r')) i++
        }

        private fun peek(): Char = if (i < s.length) s[i] else throw ParseFail()

        private fun parseValue(): Any? {
            skipWs()
            return when (peek()) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> { expect("true"); true }
                'f' -> { expect("false"); false }
                'n' -> { expect("null"); null }
                '-', in '0'..'9' -> parseNumber()
                else -> throw ParseFail()
            }
        }

        private fun expect(lit: String) {
            if (!s.regionMatches(i, lit, 0, lit.length)) throw ParseFail()
            i += lit.length
        }

        private fun parseObject(): Map<String, Any?> {
            if (++depth > MAX_DEPTH) throw ParseFail()
            i++ // {
            val out = LinkedHashMap<String, Any?>()
            skipWs()
            if (peek() == '}') { i++; depth--; return out }
            while (true) {
                skipWs()
                if (peek() != '"') throw ParseFail()
                val key = parseString()
                skipWs()
                if (peek() != ':') throw ParseFail()
                i++
                out[key] = parseValue()
                skipWs()
                when (peek()) {
                    ',' -> i++
                    '}' -> { i++; depth--; return out }
                    else -> throw ParseFail()
                }
            }
        }

        private fun parseArray(): List<Any?> {
            if (++depth > MAX_DEPTH) throw ParseFail()
            i++ // [
            val out = mutableListOf<Any?>()
            skipWs()
            if (peek() == ']') { i++; depth--; return out }
            while (true) {
                out.add(parseValue())
                skipWs()
                when (peek()) {
                    ',' -> i++
                    ']' -> { i++; depth--; return out }
                    else -> throw ParseFail()
                }
            }
        }

        private var depth = 0

        private companion object {
            const val MAX_DEPTH = 512
        }

        private fun parseString(): String {
            i++ // opening quote (peek verified by caller / value dispatch)
            val sb = StringBuilder()
            while (true) {
                if (i >= s.length) throw ParseFail()
                val c = s[i++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> sb.append(parseEscape())
                    c < ' ' -> throw ParseFail()
                    else -> sb.append(c)
                }
            }
        }

        private fun parseEscape(): Char {
            if (i >= s.length) throw ParseFail()
            return when (val e = s[i++]) {
                '"' -> '"'
                '\\' -> '\\'
                '/' -> '/'
                'b' -> '\b'
                'f' -> '\u000C'
                'n' -> '\n'
                'r' -> '\r'
                't' -> '\t'
                'u' -> {
                    if (i + 4 > s.length) throw ParseFail()
                    var code = 0
                    for (k in 0 until 4) {
                        val h = s[i + k]
                        val digit = when (h) {
                            in '0'..'9' -> h - '0'
                            in 'a'..'f' -> h - 'a' + 10
                            in 'A'..'F' -> h - 'A' + 10
                            else -> throw ParseFail()
                        }
                        code = code * 16 + digit
                    }
                    i += 4
                    code.toChar()
                }
                else -> throw ParseFail()
            }
        }

        private fun parseNumber(): Double {
            val start = i
            if (s[i] == '-') i++
            if (i >= s.length) throw ParseFail()
            when (s[i]) {
                '0' -> i++
                in '1'..'9' -> while (i < s.length && s[i] in '0'..'9') i++
                else -> throw ParseFail()
            }
            if (i < s.length && s[i] == '.') {
                i++
                if (i >= s.length || s[i] !in '0'..'9') throw ParseFail()
                while (i < s.length && s[i] in '0'..'9') i++
            }
            if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
                i++
                if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
                if (i >= s.length || s[i] !in '0'..'9') throw ParseFail()
                while (i < s.length && s[i] in '0'..'9') i++
            }
            return s.substring(start, i).toDoubleOrNull() ?: throw ParseFail()
        }
    }
}
