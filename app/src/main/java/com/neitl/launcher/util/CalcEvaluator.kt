package com.neitl.launcher.util

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.pow

object CalcEvaluator {

    /**
     * Evaluates arithmetic expressions like "2+2", "(1250*1.2)/3", "2^10".
     * Returns formatted result string, or null if input is not a math expression.
     */
    fun evaluate(raw: String): String? {
        val cleaned = raw
            .replace(" ", "")
            .replace(",", ".")
            .replace("×", "*")
            .replace("÷", "/")
            .replace("−", "-")
        if (cleaned.length < 2 || cleaned.length > MAX_EXPR_LEN) return null
        // Must contain at least one digit and one operator
        if (!cleaned.any { it.isDigit() }) return null
        if (!cleaned.any { it in "+-*/^%" }) return null
        if (cleaned.any { !it.isDigit() && it !in "+-*/^%.()" }) return null

        return try {
            val parser = Parser(cleaned)
            val result = parser.parseExpression()
            if (parser.pos != cleaned.length || result.isNaN() || result.isInfinite()) {
                null
            } else {
                formatNumber(result)
            }
        } catch (_: Exception) {
            null
        }
    }

    private const val MAX_EXPR_LEN = 128
    private const val MAX_DEPTH = 32

    private fun formatNumber(value: Double): String {
        val bd = BigDecimal.valueOf(value)
            .setScale(6, RoundingMode.HALF_UP)
            .stripTrailingZeros()
        return bd.toPlainString()
    }

    private class Parser(private val s: String) {
        var pos = 0
        private var depth = 0

        fun parseExpression(): Double {
            if (++depth > MAX_DEPTH) throw IllegalArgumentException("max depth")
            try {
                var x = parseTerm()
                while (pos < s.length) {
                    when (s[pos]) {
                        '+' -> { pos++; x += parseTerm() }
                        '-' -> { pos++; x -= parseTerm() }
                        else -> break
                    }
                }
                return x
            } finally {
                depth--
            }
        }

        private fun parseTerm(): Double {
            var x = parsePower()
            while (pos < s.length) {
                when (s[pos]) {
                    '*' -> { pos++; x *= parsePower() }
                    '/' -> {
                        pos++
                        val d = parsePower()
                        if (d == 0.0) throw ArithmeticException("div by zero")
                        x /= d
                    }
                    '%' -> {
                        pos++
                        val d = parsePower()
                        if (d == 0.0) throw ArithmeticException("mod by zero")
                        x %= d
                    }
                    else -> break
                }
            }
            return x
        }

        private fun parsePower(): Double {
            val base = parseUnary()
            return if (pos < s.length && s[pos] == '^') {
                pos++
                base.pow(parsePower())
            } else {
                base
            }
        }

        private fun parseUnary(): Double {
            if (pos < s.length) {
                when (s[pos]) {
                    '+' -> { pos++; return parseUnary() }
                    '-' -> { pos++; return -parseUnary() }
                }
            }
            return parsePrimary()
        }

        private fun parsePrimary(): Double {
            if (pos >= s.length) throw IllegalArgumentException("unexpected end")
            if (s[pos] == '(') {
                pos++
                val v = parseExpression()
                if (pos >= s.length || s[pos] != ')') throw IllegalArgumentException("missing )")
                pos++
                return v
            }
            val start = pos
            while (pos < s.length && (s[pos].isDigit() || s[pos] == '.')) pos++
            if (start == pos) throw IllegalArgumentException("expected number")
            return s.substring(start, pos).toDouble()
        }
    }
}
