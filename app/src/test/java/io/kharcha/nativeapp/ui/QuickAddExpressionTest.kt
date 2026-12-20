package io.kharcha.nativeapp.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickAddExpressionTest {
    private fun paise(expression: String): Long {
        val result = QuickAddExpression.evaluate(expression)
        assertTrue("expected success for '$expression', got $result", result is QuickAddExpression.Result.Success)
        return (result as QuickAddExpression.Result.Success).paise
    }

    private fun failure(expression: String): String {
        val result = QuickAddExpression.evaluate(expression)
        assertTrue("expected failure for '$expression', got $result", result is QuickAddExpression.Result.Failure)
        return (result as QuickAddExpression.Result.Failure).message
    }

    @Test
    fun operatorPrecedence() {
        assertEquals(1400L, paise("2+3*4"))
        assertEquals(700L, paise("10-6/2"))
        assertEquals(2600L, paise("2*3+4*5"))
        assertEquals(-400L, paise("2-3*2"))
    }

    @Test
    fun leftAssociativity() {
        assertEquals(300L, paise("10-4-3"))
        assertEquals(100L, paise("8/4/2"))
    }

    @Test
    fun decimals() {
        assertEquals(1999L, paise("19.99"))
        assertEquals(300L, paise("1.5*2"))
        // 0.1 + 0.2 is exactly 0.3 in BigDecimal, unlike binary floating point.
        assertEquals(30L, paise("0.1+0.2"))
        assertEquals(150L, paise(".5*3"))
    }

    @Test
    fun divisionRoundsToPaise() {
        assertEquals(3333L, paise("100/3"))
        // 0.125 rupees = 12.5 paise, rounded half-up.
        assertEquals(13L, paise("1/8"))
    }

    @Test
    fun unaryMinus() {
        assertEquals(500L, paise("-5+10"))
        assertEquals(-600L, paise("2*-3"))
    }

    @Test
    fun divisionByZeroIsRejected() {
        assertEquals("Can't divide by zero", failure("5/0"))
        assertEquals("Can't divide by zero", failure("1/0.0"))
        assertEquals("Can't divide by zero", failure("4/0"))
    }

    @Test
    fun malformedInputIsRejected() {
        failure("")
        failure("   ")
        failure("1+")
        failure("*2")
        failure("1..2")
        failure(".")
        failure("1/")
        failure("abc")
        failure("1 2")
        failure("1.2.3")
        failure("5+*2")
        failure("(1+2)*3")
    }

    @Test
    fun overflowIsRejected() {
        assertEquals("Amount is too large", failure("99999999999999999+1"))
    }

    @Test
    fun rupeesTextRoundTripsThroughMoney() {
        assertEquals("2.5", QuickAddExpression.rupeesText(250L))
        assertEquals("0", QuickAddExpression.rupeesText(0L))
        assertEquals("19.99", QuickAddExpression.rupeesText(1999L))
        assertEquals("-6", QuickAddExpression.rupeesText(-600L))
        assertEquals(250L, io.kharcha.logic.Money.parseRupeesToPaise(QuickAddExpression.rupeesText(250L)))
    }
}
