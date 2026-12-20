package io.kharcha.nativeapp.ui

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Tiny calculator for the quick-add keypad. Pure Kotlin, no eval: a
 * recursive-descent parser with * / before + -, unary minus, and exact
 * BigDecimal arithmetic. The expression is in rupees; the result is paise
 * rounded half-up to the nearest paisa.
 */
object QuickAddExpression {
    sealed interface Result {
        data class Success(val paise: Long) : Result
        data class Failure(val message: String) : Result
    }

    // Same ceiling Money uses (JS Number.MAX_SAFE_INTEGER): beyond this,
    // paise stop being exactly representable elsewhere in the port.
    private val MAX_PAISE = BigDecimal.valueOf(9_007_199_254_740_991L)
    private const val MAX_INPUT = 100

    fun evaluate(input: String): Result {
        val src = input.trim()
        if (src.isEmpty()) return Result.Failure("Enter an amount")
        if (src.length > MAX_INPUT) return Result.Failure("Expression is too long")
        return try {
            val parser = Parser(src)
            val value = parser.parseExpression()
            parser.expectEnd()
            toPaise(value)
        } catch (e: EvalException) {
            Result.Failure(e.message ?: "Invalid expression")
        }
    }

    fun rupeesText(paise: Long): String =
        BigDecimal.valueOf(paise).movePointLeft(2).stripTrailingZeros().toPlainString()

    private fun toPaise(value: BigDecimal): Result {
        val paise = value.movePointRight(2).setScale(0, RoundingMode.HALF_UP)
        if (paise.abs().compareTo(MAX_PAISE) > 0) return Result.Failure("Amount is too large")
        return Result.Success(paise.longValueExact())
    }

    private class EvalException(message: String) : Exception(message)

    private class Parser(private val src: String) {
        private var pos = 0

        private fun peek(): Char? = if (pos < src.length) src[pos] else null

        fun parseExpression(): BigDecimal {
            var value = parseTerm()
            while (true) {
                when (peek()) {
                    '+' -> { pos++; value = value.add(parseTerm()) }
                    '-' -> { pos++; value = value.subtract(parseTerm()) }
                    else -> return value
                }
            }
        }

        private fun parseTerm(): BigDecimal {
            var value = parseFactor()
            while (true) {
                when (peek()) {
                    '*', 'x', 'X', '×' -> { pos++; value = value.multiply(parseFactor()) }
                    '/', '÷' -> {
                        pos++
                        val divisor = parseFactor()
                        if (divisor.compareTo(BigDecimal.ZERO) == 0) throw EvalException("Can't divide by zero")
                        value = value.divide(divisor, 8, RoundingMode.HALF_UP)
                    }
                    else -> return value
                }
            }
        }

        private fun parseFactor(): BigDecimal {
            if (peek() == '-') {
                pos++
                return parseFactor().negate()
            }
            return parseNumber()
        }

        private fun parseNumber(): BigDecimal {
            val start = pos
            var seenDot = false
            while (pos < src.length) {
                val c = src[pos]
                if (c.isDigit()) {
                    pos++
                } else if (c == '.' && !seenDot) {
                    seenDot = true
                    pos++
                } else {
                    break
                }
            }
            val text = src.substring(start, pos)
            if (text.isEmpty() || text == ".") throw EvalException("Invalid number")
            return text.toBigDecimalOrNull() ?: throw EvalException("Invalid number")
        }

        fun expectEnd() {
            val c = peek() ?: return
            throw EvalException("Unexpected '$c'")
        }
    }
}
