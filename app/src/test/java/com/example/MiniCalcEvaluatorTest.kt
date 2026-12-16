package com.example

import com.example.data.CalcEvalResult
import com.example.data.MiniCalcEvaluator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniCalcEvaluatorTest {

    @Test
    fun evaluate_respectsOperatorPrecedence() {
        val res = MiniCalcEvaluator.evaluate("100 + 50 × 2")
        assertEquals(CalcEvalResult.Value(200.0), res)

        val divRes = MiniCalcEvaluator.evaluate("100 − 60 ÷ 3")
        assertEquals(CalcEvalResult.Value(80.0), divRes)
    }

    @Test
    fun evaluate_supportsFinancialPercentageSemantics() {
        // Adding 14% VAT on 200 -> 228
        assertEquals(CalcEvalResult.Value(228.0), MiniCalcEvaluator.evaluate("200 + 14%"))
        // Subtracting 10% discount from 500 -> 450
        assertEquals(CalcEvalResult.Value(450.0), MiniCalcEvaluator.evaluate("500 − 10%"))
        // Multiplying by 15% -> 37.5
        assertEquals(CalcEvalResult.Value(37.5), MiniCalcEvaluator.evaluate("250 × 15%"))
        // Standalone percentage -> 0.5
        assertEquals(CalcEvalResult.Value(0.5), MiniCalcEvaluator.evaluate("50%"))
        // Chained discount then VAT: 1000 - 10% = 900; 900 + 14% = 1026
        assertEquals(CalcEvalResult.Value(1026.0), MiniCalcEvaluator.evaluate("1000 − 10% + 14%"))
    }

    @Test
    fun evaluate_handlesArabicNumeralsAndTrailingOperators() {
        assertEquals(CalcEvalResult.Value(200.0), MiniCalcEvaluator.evaluate("١٥٠ + ٥٠"))
        assertEquals(CalcEvalResult.Value(120.0), MiniCalcEvaluator.evaluate("120 +", allowTrailingOperator = true))
        assertEquals(CalcEvalResult.Invalid, MiniCalcEvaluator.evaluate("120 +", allowTrailingOperator = false))
    }

    @Test
    fun evaluate_detectsDivisionByZeroSafely() {
        assertTrue(MiniCalcEvaluator.evaluate("100 ÷ 0") is CalcEvalResult.DivisionByZero)
        assertTrue(MiniCalcEvaluator.evaluate("100 ÷ 0%") is CalcEvalResult.DivisionByZero)
    }

    @Test
    fun appendToken_guardsDecimalAndConsecutiveOperators() {
        var expr = ""
        expr = MiniCalcEvaluator.appendToken(expr, "1")
        expr = MiniCalcEvaluator.appendToken(expr, ".")
        expr = MiniCalcEvaluator.appendToken(expr, "5")
        expr = MiniCalcEvaluator.appendToken(expr, ".") // ignored duplicate decimal
        assertEquals("1.5", expr)

        expr = MiniCalcEvaluator.appendToken(expr, "+")
        expr = MiniCalcEvaluator.appendToken(expr, "×") // replaces '+' with '×'
        assertEquals("1.5×", expr)

        expr = MiniCalcEvaluator.appendToken(expr, ".") // inserts 0. after operator
        assertEquals("1.5×0.", expr)
    }

    @Test
    fun formatForAmountField_stripsRedundantTrailingZeros() {
        assertEquals("228", MiniCalcEvaluator.formatForAmountField(228.0))
        assertEquals("37.5", MiniCalcEvaluator.formatForAmountField(37.50))
        assertEquals("12.35", MiniCalcEvaluator.formatForAmountField(12.346))
    }
}
