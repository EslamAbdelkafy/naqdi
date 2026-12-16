package com.example.data

import java.util.Locale
import kotlin.math.abs

sealed class CalcEvalResult {
    data class Value(val amount: Double) : CalcEvalResult()
    data object DivisionByZero : CalcEvalResult()
    data object Empty : CalcEvalResult()
    data object Invalid : CalcEvalResult()
}

/**
 * Deterministic, safe arithmetic evaluator for the compact transaction amount calculator.
 *
 * Supports:
 * - Operator precedence (× and ÷ before + and −)
 * - Financial percentage semantics:
 *   - 200 + 14%  -> 228.0 (adds 14% of 200)
 *   - 500 - 10%  -> 450.0 (subtracts 10% of 500)
 *   - 250 × 15%  -> 37.5  (250 * 0.15)
 *   - 50%        -> 0.5
 * - Arabic-Indic / Persian numerals and decimal separators
 * - Live preview when an expression ends with a trailing operator (e.g. "120 +")
 */
object MiniCalcEvaluator {

    private val DISPLAY_OPERATORS = setOf('+', '−', '×', '÷')
    private const val MAX_EXPR_LENGTH = 48

    fun normalize(raw: String): String {
        if (raw.isEmpty()) return ""
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when (ch) {
                in '٠'..'٩' -> sb.append(('0'.code + (ch.code - '٠'.code)).toChar())
                in '۰'..'۹' -> sb.append(('0'.code + (ch.code - '۰'.code)).toChar())
                '٫', '،', ',' -> sb.append('.')
                '×', 'x', 'X' -> sb.append('*')
                '÷' -> sb.append('/')
                '−', '–', '—' -> sb.append('-')
                '٪' -> sb.append('%')
                ' ', '\t', '\u00A0' -> { /* skip whitespace */ }
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun seedFromAmount(amountStr: String): String {
        val cleaned = normalize(amountStr)
        val parsed = cleaned.toDoubleOrNull() ?: return ""
        if (!parsed.isFinite() || parsed <= 0.0) return ""
        return formatForAmountField(parsed)
    }

    fun appendToken(current: String, token: String): String {
        if (token.isEmpty()) return current
        if (current.length >= MAX_EXPR_LENGTH) return current

        return when (token) {
            "+", "−", "×", "÷" -> appendOperator(current, token[0])
            "%" -> appendPercent(current)
            "." -> appendDecimal(current)
            "00" -> {
                if (current.isEmpty() || current.last() in DISPLAY_OPERATORS) {
                    current + "0"
                } else if (current.last() == '%') {
                    current
                } else {
                    val seg = currentNumberSegment(current)
                    if (seg == "0") current else current + "00"
                }
            }
            else -> {
                // Single digit 0-9
                val ch = token[0]
                if (!ch.isDigit()) return current
                if (current.isNotEmpty() && current.last() == '%') {
                    // Implicit multiplication when typing digit after %
                    "$current×$ch"
                } else {
                    val seg = currentNumberSegment(current)
                    if (seg == "0") {
                        current.dropLast(1) + ch
                    } else {
                        current + ch
                    }
                }
            }
        }
    }

    fun backspace(current: String): String =
        if (current.isEmpty()) "" else current.dropLast(1)

    fun formatForAmountField(value: Double): String {
        if (!value.isFinite()) return ""
        val rounded = FinanceCalculator.round2(value)
        val clean = if (abs(rounded) < 0.0005) 0.0 else rounded
        val formatted = String.format(Locale.US, "%.2f", clean)
        return formatted
            .trimEnd('0')
            .trimEnd('.')
    }

    fun evaluate(rawExpression: String, allowTrailingOperator: Boolean = true): CalcEvalResult {
        val norm = normalize(rawExpression)
        if (norm.isEmpty()) return CalcEvalResult.Empty

        val tokens = tokenize(norm) ?: return CalcEvalResult.Invalid
        if (tokens.isEmpty()) return CalcEvalResult.Empty

        val effective = tokens.toMutableList()
        if (allowTrailingOperator) {
            while (effective.isNotEmpty() && effective.last() is Token.Op) {
                effective.removeAt(effective.lastIndex)
            }
        }
        if (effective.isEmpty()) return CalcEvalResult.Empty
        if (effective.last() is Token.Op) return CalcEvalResult.Invalid

        // Split into additive terms separated by top-level '+' or '-'
        val terms = mutableListOf<Pair<Char, List<Token>>>()
        var currentSign = '+'
        var currentTokens = mutableListOf<Token>()
        var idx = 0

        // Support leading unary minus/plus
        if (effective.first() is Token.Op) {
            val firstOp = (effective.first() as Token.Op).symbol
            if (firstOp == '-' || firstOp == '+') {
                currentSign = firstOp
                idx = 1
            } else {
                return CalcEvalResult.Invalid
            }
        }

        while (idx < effective.size) {
            val tok = effective[idx]
            if (tok is Token.Op && (tok.symbol == '+' || tok.symbol == '-')) {
                if (currentTokens.isEmpty()) return CalcEvalResult.Invalid
                terms.add(currentSign to currentTokens)
                currentSign = tok.symbol
                currentTokens = mutableListOf()
            } else {
                currentTokens.add(tok)
            }
            idx++
        }
        if (currentTokens.isEmpty()) return CalcEvalResult.Invalid
        terms.add(currentSign to currentTokens)

        var runningTotal = 0.0
        for ((termIndex, pair) in terms.withIndex()) {
            val (sign, termTokens) = pair
            // Financial % relative to running sum when term is a single percentage after '+' or '-'
            val termValue: Double = if (
                termIndex > 0 &&
                termTokens.size == 1 &&
                termTokens[0] is Token.Num &&
                (termTokens[0] as Token.Num).isPercent
            ) {
                val pct = (termTokens[0] as Token.Num).value
                runningTotal * (pct / 100.0)
            } else {
                when (val eval = evalMultiplicativeTerm(termTokens)) {
                    is CalcEvalResult.Value -> eval.amount
                    else -> return eval
                }
            }

            runningTotal = if (sign == '-') runningTotal - termValue else runningTotal + termValue
            if (!runningTotal.isFinite()) return CalcEvalResult.Invalid
        }

        return CalcEvalResult.Value(FinanceCalculator.round2(runningTotal))
    }

    private fun evalMultiplicativeTerm(tokens: List<Token>): CalcEvalResult {
        val first = tokens.firstOrNull() as? Token.Num ?: return CalcEvalResult.Invalid
        var acc = if (first.isPercent) first.value / 100.0 else first.value
        var i = 1
        while (i < tokens.size) {
            val op = tokens[i] as? Token.Op ?: return CalcEvalResult.Invalid
            val rhsTok = tokens.getOrNull(i + 1) as? Token.Num ?: return CalcEvalResult.Invalid
            val rhs = if (rhsTok.isPercent) rhsTok.value / 100.0 else rhsTok.value
            when (op.symbol) {
                '*' -> acc *= rhs
                '/' -> {
                    if (abs(rhs) < 1e-12) return CalcEvalResult.DivisionByZero
                    acc /= rhs
                }
                else -> return CalcEvalResult.Invalid
            }
            if (!acc.isFinite()) return CalcEvalResult.Invalid
            i += 2
        }
        return CalcEvalResult.Value(acc)
    }

    private fun appendOperator(current: String, op: Char): String {
        if (current.isEmpty()) {
            return if (op == '−') "−" else ""
        }
        val last = current.last()
        if (last == '.') {
            return current.dropLast(1) + op
        }
        if (last in DISPLAY_OPERATORS) {
            if (current.length == 1) {
                return if (op == '−') "−" else ""
            }
            return current.dropLast(1) + op
        }
        return current + op
    }

    private fun appendPercent(current: String): String {
        if (current.isEmpty()) return current
        val last = current.last()
        if (!last.isDigit()) return current
        return "$current%"
    }

    private fun appendDecimal(current: String): String {
        if (current.isEmpty()) return "0."
        val last = current.last()
        if (last == '%') return current
        if (last in DISPLAY_OPERATORS) return "${current}0."
        val seg = currentNumberSegment(current)
        if (seg.contains('.')) return current
        return "$current."
    }

    private fun currentNumberSegment(expr: String): String {
        val idx = expr.lastIndexOfAny(charArrayOf('+', '−', '×', '÷', '%'))
        return if (idx == -1) expr else expr.substring(idx + 1)
    }

    private sealed class Token {
        data class Num(val value: Double, val isPercent: Boolean) : Token()
        data class Op(val symbol: Char) : Token()
    }

    private fun tokenize(norm: String): List<Token>? {
        val out = mutableListOf<Token>()
        var i = 0
        while (i < norm.length) {
            val ch = norm[i]
            when {
                ch.isDigit() || ch == '.' -> {
                    val start = i
                    var dotCount = 0
                    while (i < norm.length && (norm[i].isDigit() || norm[i] == '.')) {
                        if (norm[i] == '.') dotCount++
                        if (dotCount > 1) return null
                        i++
                    }
                    val numText = norm.substring(start, i)
                    val parsed = numText.toDoubleOrNull() ?: return null
                    var isPct = false
                    if (i < norm.length && norm[i] == '%') {
                        isPct = true
                        i++
                    }
                    out.add(Token.Num(parsed, isPct))
                }
                ch == '+' || ch == '-' || ch == '*' || ch == '/' -> {
                    out.add(Token.Op(ch))
                    i++
                }
                else -> return null
            }
        }
        return out
    }
}
