package io.kharcha.logic

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow

private const val MAX_INPUT_LENGTH = 1000
private const val MAX_DEPTH = 64
// 2^53 exclusive: 2^53 - 1 rounds up to 2^53 in IEEE-754 Double.
private const val MAX_SAFE_INT_DOUBLE = 9_007_199_254_740_992.0

private sealed class ExprToken {
    data class Num(val value: Double) : ExprToken()
    data class Op(val op: Char) : ExprToken()
    data object LParen : ExprToken()
    data object RParen : ExprToken()
}

private class InvalidExpression(message: String) : RuntimeException(message)

private fun literalToPaiseFloat(text: String): Double {
    val dotIdx = text.indexOf('.')
    val intPart = if (dotIdx == -1) text else text.substring(0, dotIdx)
    val fracPart = if (dotIdx == -1) "" else text.substring(dotIdx + 1)
    val intValue = if (intPart.isEmpty()) 0.0 else intPart.toDoubleOrNull() ?: throw InvalidExpression("bad int")
    val fracValue = if (fracPart.isEmpty()) {
        0.0
    } else {
        val fracNum = fracPart.toDoubleOrNull() ?: throw InvalidExpression("bad frac")
        (fracNum * 100.0) / 10.0.pow(fracPart.length.toDouble())
    }
    val paise = intValue * 100.0 + fracValue
    if (!paise.isFinite() || abs(paise) >= MAX_SAFE_INT_DOUBLE) {
        throw InvalidExpression("literal out of range")
    }
    return paise
}

private fun tokenizeAmountExpr(source: String): List<ExprToken> {
    val tokens = mutableListOf<ExprToken>()
    var i = 0
    while (i < source.length) {
        val ch = source[i]
        when {
            ch in '0'..'9' || ch == '.' -> {
                var j = i
                var seenDot = false
                var seenDigit = false
                while (j < source.length) {
                    val c = source[j]
                    if (c in '0'..'9') {
                        seenDigit = true
                        j += 1
                    } else if (c == '.' && !seenDot) {
                        seenDot = true
                        j += 1
                    } else {
                        break
                    }
                }
                if (!seenDigit) throw InvalidExpression("bare dot")
                tokens.add(ExprToken.Num(literalToPaiseFloat(source.substring(i, j))))
                i = j
            }
            ch == '+' || ch == '-' || ch == '*' || ch == '/' -> {
                tokens.add(ExprToken.Op(ch))
                i += 1
            }
            ch == '(' -> {
                tokens.add(ExprToken.LParen)
                i += 1
            }
            ch == ')' -> {
                tokens.add(ExprToken.RParen)
                i += 1
            }
            else -> throw InvalidExpression("unexpected character $ch")
        }
    }
    return tokens
}

private fun assertFinite(value: Double): Double {
    if (!value.isFinite()) throw InvalidExpression("non-finite intermediate")
    return value
}

/**
 * Parses a calculator-style amount expression into integer paise.
 * Returns a safe integer > 0, or null when the input is not a valid,
 * positive, representable amount.
 */
fun parseAmountExpression(input: String?): Long? {
    if (input == null || input.length > MAX_INPUT_LENGTH) return null
    val source = input
        .replace("₹", "")
        .replace(",", "")
        .filterNot { JsCompat.isJsWhitespace(it) }
        .replace(Regex("rs", RegexOption.IGNORE_CASE), "")
        .replace("×", "*")
        .replace("÷", "/")
        .replace("−", "-")
        .replace('x', '*')
        .replace('X', '*')
    if (source.isEmpty()) return null

    val tokens = try {
        tokenizeAmountExpr(source)
    } catch (_: InvalidExpression) {
        return null
    }
    if (tokens.isEmpty()) return null

    var pos = 0
    fun peek(): ExprToken? = tokens.getOrNull(pos)

    lateinit var parseExpression: (Int) -> Double
    lateinit var parseFactor: (Int) -> Double

    fun parseTerm(depth: Int): Double {
        var value = parseFactor(depth)
        while (true) {
            val token = peek()
            if (token !is ExprToken.Op || (token.op != '*' && token.op != '/')) return value
            pos += 1
            val rhs = parseFactor(depth)
            value = if (token.op == '*') {
                assertFinite((value * rhs) / 100.0)
            } else {
                if (rhs == 0.0) throw InvalidExpression("division by zero")
                assertFinite(
                    if (abs(value) < MAX_SAFE_INT_DOUBLE / 100.0) {
                        (value * 100.0) / rhs
                    } else {
                        (value / rhs) * 100.0
                    },
                )
            }
        }
    }

    parseExpression = { depth ->
        var value = parseTerm(depth)
        while (true) {
            val token = peek()
            if (token !is ExprToken.Op || (token.op != '+' && token.op != '-')) {
                break
            }
            pos += 1
            val rhs = parseTerm(depth)
            value = assertFinite(if (token.op == '+') value + rhs else value - rhs)
        }
        value
    }

    parseFactor = { depth ->
        if (depth > MAX_DEPTH) throw InvalidExpression("too deep")
        val token = peek() ?: throw InvalidExpression("unexpected end")
        when {
            token is ExprToken.Op && (token.op == '-' || token.op == '+') -> {
                pos += 1
                val value = parseFactor(depth + 1)
                if (token.op == '-') -value else value
            }
            token is ExprToken.Num -> {
                pos += 1
                token.value
            }
            token is ExprToken.LParen -> {
                pos += 1
                val value = parseExpression(depth + 1)
                if (peek() !is ExprToken.RParen) throw InvalidExpression("unbalanced parentheses")
                pos += 1
                value
            }
            else -> throw InvalidExpression("unexpected token")
        }
    }

    return try {
        val result = parseExpression(0)
        if (pos != tokens.size || !result.isFinite()) return null
        val rounded = java.lang.Math.round(result)
        if (rounded <= 0L || rounded > 9_007_199_254_740_991L) null else rounded
    } catch (_: InvalidExpression) {
        null
    }
}
