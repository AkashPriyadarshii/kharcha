package io.kharcha.logic

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

private const val MAX_INPUT_LENGTH = 1000
private const val MAX_DEPTH = 64
private val MAX_SAFE_INT_PAISE = BigDecimal.valueOf(9_007_199_254_740_991L)
private val MAX_SAFE_INT_PAISE_EXCLUSIVE = MAX_SAFE_INT_PAISE.add(BigDecimal.ONE)
private val HALF_PAISE = BigDecimal("0.5")
private val MATH_CTX = MathContext.DECIMAL128

private sealed class ExprToken {
    data class Num(val value: BigDecimal) : ExprToken()
    data class Op(val op: Char) : ExprToken()
    data object LParen : ExprToken()
    data object RParen : ExprToken()
}

private class InvalidExpression(message: String) : RuntimeException(message)

private fun literalToRupees(text: String): BigDecimal {
    val value = text.toBigDecimalOrNull() ?: throw InvalidExpression("bad literal")
    if (value.abs().movePointRight(2) > MAX_SAFE_INT_PAISE) {
        throw InvalidExpression("literal out of range")
    }
    return value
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
                tokens.add(ExprToken.Num(literalToRupees(source.substring(i, j))))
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

    lateinit var parseExpression: (Int) -> BigDecimal
    lateinit var parseFactor: (Int) -> BigDecimal

    fun parseTerm(depth: Int): BigDecimal {
        var value = parseFactor(depth)
        while (true) {
            val tok = peek()
            if (tok !is ExprToken.Op || (tok.op != '*' && tok.op != '/')) return value
            pos += 1
            val rhs = parseFactor(depth)
            value = if (tok.op == '*') {
                value.multiply(rhs)
            } else {
                if (rhs.signum() == 0) throw InvalidExpression("division by zero")
                value.divide(rhs, MATH_CTX)
            }
        }
    }

    parseExpression = { depth ->
        var value = parseTerm(depth)
        while (true) {
            val tok = peek()
            if (tok !is ExprToken.Op || (tok.op != '+' && tok.op != '-')) {
                break
            }
            pos += 1
            val rhs = parseTerm(depth)
            value = if (tok.op == '+') value.add(rhs) else value.subtract(rhs)
        }
        value
    }

    parseFactor = { depth ->
        if (depth > MAX_DEPTH) throw InvalidExpression("too deep")
        val tok = peek() ?: throw InvalidExpression("unexpected end")
        when {
            tok is ExprToken.Op && (tok.op == '-' || tok.op == '+') -> {
                pos += 1
                val value = parseFactor(depth + 1)
                if (tok.op == '-') value.negate() else value
            }
            tok is ExprToken.Num -> {
                pos += 1
                tok.value
            }
            tok is ExprToken.LParen -> {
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
        if (pos != tokens.size) return null
        val paise = result.movePointRight(2)
        if (paise < HALF_PAISE || paise > MAX_SAFE_INT_PAISE_EXCLUSIVE) return null
        val rounded = paise.setScale(0, RoundingMode.HALF_UP)
        if (rounded.signum() <= 0 || rounded > MAX_SAFE_INT_PAISE) null else rounded.longValueExact()
    } catch (_: InvalidExpression) {
        null
    }
}
