package io.kharcha.logic

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull

class AmountExprTest {
    @Test
    fun `plain and comma amounts to paise`() {
        assertEquals(12000L, parseAmountExpression("120"))
        assertEquals(120000L, parseAmountExpression("1,200"))
        assertEquals(12500050L, parseAmountExpression("1,25,000.50"))
        assertEquals(12000L, parseAmountExpression(" 120 "))
    }

    @Test
    fun `rupee prefix stripped`() {
        assertEquals(49950L, parseAmountExpression("₹499.50"))
        assertEquals(49900L, parseAmountExpression("Rs499"))
        assertEquals(25000L, parseAmountExpression("Rs 250"))
        assertEquals(120000L, parseAmountExpression("₹ 1,200"))
    }

    @Test
    fun `exact decimal addition without float drift`() {
        assertEquals(15500L, parseAmountExpression("120+35"))
        assertEquals(30L, parseAmountExpression("0.1+0.2"))
        assertEquals(50000L, parseAmountExpression("499.50+0.50"))
        assertEquals(8000L, parseAmountExpression("100 - 20"))
    }

    @Test
    fun `precedence and parentheses`() {
        assertEquals(7000L, parseAmountExpression("10+20*3"))
        assertEquals(30000L, parseAmountExpression("(120+30)*2"))
        assertEquals(1400L, parseAmountExpression("2*(3+4)"))
        assertEquals(5000L, parseAmountExpression("((50))"))
    }

    @Test
    fun `multiplication spellings`() {
        assertEquals(30000L, parseAmountExpression("100*3"))
        assertEquals(30000L, parseAmountExpression("100x3"))
        assertEquals(30000L, parseAmountExpression("100X3"))
        assertEquals(30000L, parseAmountExpression("100×3"))
        assertEquals(2100L, parseAmountExpression("10.50*2"))
    }

    @Test
    fun `division rounds half-up only at the end`() {
        assertEquals(25000L, parseAmountExpression("1000/4"))
        assertEquals(333L, parseAmountExpression("10/3"))
        assertEquals(250L, parseAmountExpression("10÷4"))
        assertEquals(50L, parseAmountExpression("1/2"))
        assertEquals(1L, parseAmountExpression("0.01/2"))
    }

    @Test
    fun `half-paise ties round half-up through division`() {
        assertEquals(15L, parseAmountExpression("0.29/2"))
        assertEquals(14L, parseAmountExpression("0.27/2"))
    }

    @Test
    fun `unary minus inside a positive result`() {
        assertEquals(8000L, parseAmountExpression("100+-20"))
        assertEquals(12000L, parseAmountExpression("100--20"))
        assertEquals(8000L, parseAmountExpression("-(20)+100"))
        assertEquals(5000L, parseAmountExpression("+50"))
    }

    @Test
    fun `decimal literals keep precision to final rounding`() {
        assertEquals(101L, parseAmountExpression("1.005"))
        assertEquals(50L, parseAmountExpression(".5"))
        assertEquals(500L, parseAmountExpression("5."))
        assertEquals(235L, parseAmountExpression("2.345"))
    }

    @Test
    fun `rejects empty and garbage`() {
        assertNull(parseAmountExpression(""))
        assertNull(parseAmountExpression("   "))
        assertNull(parseAmountExpression("abc"))
        assertNull(parseAmountExpression("₹"))
        assertNull(parseAmountExpression("."))
        assertNull(parseAmountExpression("12a34"))
        assertNull(parseAmountExpression("1e3"))
        assertNull(parseAmountExpression(null))
    }

    @Test
    fun `rejects malformed structure`() {
        assertNull(parseAmountExpression("50+"))
        assertNull(parseAmountExpression("*50"))
        assertNull(parseAmountExpression("(120+30"))
        assertNull(parseAmountExpression("120+30)"))
        assertNull(parseAmountExpression("()"))
        assertNull(parseAmountExpression("1.2.3"))
        assertEquals(1203500L, parseAmountExpression("120 35"))
        assertNull(parseAmountExpression("2(3+4)"))
        assertNull(parseAmountExpression("(2)(3)"))
    }

    @Test
    fun `rejects division by zero and non-positive results`() {
        assertNull(parseAmountExpression("10/0"))
        assertNull(parseAmountExpression("10/(5-5)"))
        assertNull(parseAmountExpression("-20"))
        assertNull(parseAmountExpression("0"))
        assertNull(parseAmountExpression("0.00"))
        assertNull(parseAmountExpression("10-20"))
        assertNull(parseAmountExpression("10-10"))
        assertNull(parseAmountExpression("0.001"))
    }

    @Test
    fun `rejects overflow beyond safe-integer paise`() {
        assertNull(parseAmountExpression("9007199254740991"))
        assertNull(parseAmountExpression("999999999999*999999999999"))
        assertNull(parseAmountExpression("99999999999999999999"))
        assertNull(parseAmountExpression("90071992547409.92"))
    }
}
