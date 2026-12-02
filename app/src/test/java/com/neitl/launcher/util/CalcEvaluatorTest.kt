package com.neitl.launcher.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CalcEvaluatorTest {

    @Test
    fun evaluatesBasicArithmeticAndPrecedence() {
        assertEquals("4", CalcEvaluator.evaluate("2+2"))
        assertEquals("14", CalcEvaluator.evaluate("2 + 3 * 4"))
        assertEquals("20", CalcEvaluator.evaluate("(2 + 3) * 4"))
        assertEquals("500", CalcEvaluator.evaluate("(1250*1.2)/3"))
    }

    @Test
    fun evaluatesPowerModuloUnaryAndUnicodeOperators() {
        assertEquals("1024", CalcEvaluator.evaluate("2^10"))
        // Right-associative power: 2^(3^2) = 512
        assertEquals("512", CalcEvaluator.evaluate("2^3^2"))
        assertEquals("1", CalcEvaluator.evaluate("10%3"))
        assertEquals("-5", CalcEvaluator.evaluate("-2-3"))
        assertEquals("6", CalcEvaluator.evaluate("12÷2"))
        assertEquals("15", CalcEvaluator.evaluate("3×5"))
        assertEquals("3.5", CalcEvaluator.evaluate("1,5 + 2"))
        assertEquals("7", CalcEvaluator.evaluate("10−3"))
    }

    @Test
    fun rejectsInvalidOrDangerousInputs() {
        assertNull(CalcEvaluator.evaluate(""))
        assertNull(CalcEvaluator.evaluate("42"))
        assertNull(CalcEvaluator.evaluate("telegram"))
        assertNull(CalcEvaluator.evaluate("1/0"))
        assertNull(CalcEvaluator.evaluate("10%0"))
        assertNull(CalcEvaluator.evaluate("(2+3"))
        assertNull(CalcEvaluator.evaluate("2+3)"))
        assertNull(CalcEvaluator.evaluate("(".repeat(40) + "1+1" + ")".repeat(40)))
        assertNull(CalcEvaluator.evaluate("1+" + "1+".repeat(70) + "1"))
    }
}
