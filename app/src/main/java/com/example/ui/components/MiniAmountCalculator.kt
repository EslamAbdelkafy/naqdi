package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.CalcEvalResult
import com.example.data.FinanceCalculator
import com.example.data.MiniCalcEvaluator
import com.example.ui.i18n.Strings
import com.example.ui.theme.LocalNaqdiPalette

@Composable
fun MiniAmountCalculator(
    expression: String,
    lang: String,
    onExpressionChange: (String) -> Unit,
    onApplyResult: (formattedAmount: String, closeAfterApply: Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val pal = LocalNaqdiPalette.current
    val cur = Strings.cur(lang)
    val evalResult = remember(expression) {
        MiniCalcEvaluator.evaluate(expression, allowTrailingOperator = true)
    }
    val exprScroll = rememberScrollState()
    LaunchedEffect(expression) {
        exprScroll.scrollTo(exprScroll.maxValue)
    }

    val validPositiveValue = (evalResult as? CalcEvalResult.Value)?.amount?.takeIf { it > 0.0 }
    val previewColor = when (evalResult) {
        is CalcEvalResult.DivisionByZero, is CalcEvalResult.Invalid -> pal.danger
        is CalcEvalResult.Value -> if (evalResult.amount > 0.0) pal.primary else pal.danger
        is CalcEvalResult.Empty -> pal.muted
    }
    val previewText = when (evalResult) {
        is CalcEvalResult.Value -> {
            if (evalResult.amount < 0.0) {
                Strings.tr(lang, "الناتج سالب", "Negative result")
            } else {
                "= ${FinanceCalculator.moneyFormat(evalResult.amount)} $cur"
            }
        }
        is CalcEvalResult.DivisionByZero -> Strings.tr(lang, "لا يمكن القسمة على 0", "Cannot divide by 0")
        is CalcEvalResult.Invalid -> Strings.tr(lang, "صيغة غير صالحة", "Invalid expression")
        is CalcEvalResult.Empty -> Strings.tr(lang, "اكتب العملية الحسابية", "Enter calculation")
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = pal.cardAlt,
        border = BorderStroke(1.dp, pal.border)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Display strip: live expression + live preview + quick Apply button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = expression.ifEmpty { "0" },
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(exprScroll),
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum",
                            textDirection = TextDirection.Ltr
                        ),
                        color = pal.text,
                        maxLines = 1
                    )
                    Text(
                        text = previewText,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum",
                            textDirection = TextDirection.Ltr
                        ),
                        color = previewColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Surface(
                    modifier = Modifier.clickable(enabled = validPositiveValue != null) {
                        val v = validPositiveValue ?: return@clickable
                        val formatted = MiniCalcEvaluator.formatForAmountField(v)
                        onExpressionChange(formatted)
                        onApplyResult(formatted, true)
                    },
                    shape = RoundedCornerShape(9.dp),
                    color = if (validPositiveValue != null) pal.primary else pal.border,
                    border = BorderStroke(1.dp, if (validPositiveValue != null) pal.primary else pal.border)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                            tint = if (validPositiveValue != null) Color.White else pal.muted
                        )
                        Text(
                            text = Strings.tr(lang, "تطبيق", "Apply"),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = if (validPositiveValue != null) Color.White else pal.muted
                        )
                    }
                }
            }

            // Standard LTR 4x5 compact calculator keypad
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CalcKeyButton(
                            label = "C",
                            bgColor = pal.dangerSoft,
                            borderColor = pal.danger.copy(alpha = 0.35f),
                            textColor = pal.danger,
                            modifier = Modifier.weight(1f),
                            onClick = { onExpressionChange("") }
                        )
                        CalcBackspaceButton(
                            bgColor = pal.card,
                            borderColor = pal.border,
                            iconColor = pal.text,
                            contentDescription = Strings.tr(lang, "حذف", "Backspace"),
                            modifier = Modifier.weight(1f),
                            onClick = { onExpressionChange(MiniCalcEvaluator.backspace(expression)) }
                        )
                        CalcKeyButton(
                            label = "%",
                            bgColor = pal.primarySoft,
                            borderColor = pal.primary.copy(alpha = 0.35f),
                            textColor = pal.primary,
                            modifier = Modifier.weight(1f),
                            onClick = { onExpressionChange(MiniCalcEvaluator.appendToken(expression, "%")) }
                        )
                        CalcKeyButton(
                            label = "÷",
                            bgColor = pal.primarySoft,
                            borderColor = pal.primary.copy(alpha = 0.35f),
                            textColor = pal.primary,
                            modifier = Modifier.weight(1f),
                            onClick = { onExpressionChange(MiniCalcEvaluator.appendToken(expression, "÷")) }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("7", "8", "9").forEach { digit ->
                            CalcKeyButton(
                                label = digit,
                                bgColor = pal.card,
                                borderColor = pal.border,
                                textColor = pal.text,
                                modifier = Modifier.weight(1f),
                                onClick = { onExpressionChange(MiniCalcEvaluator.appendToken(expression, digit)) }
                            )
                        }
                        CalcKeyButton(
                            label = "×",
                            bgColor = pal.primarySoft,
                            borderColor = pal.primary.copy(alpha = 0.35f),
                            textColor = pal.primary,
                            modifier = Modifier.weight(1f),
                            onClick = { onExpressionChange(MiniCalcEvaluator.appendToken(expression, "×")) }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("4", "5", "6").forEach { digit ->
                            CalcKeyButton(
                                label = digit,
                                bgColor = pal.card,
                                borderColor = pal.border,
                                textColor = pal.text,
                                modifier = Modifier.weight(1f),
                                onClick = { onExpressionChange(MiniCalcEvaluator.appendToken(expression, digit)) }
                            )
                        }
                        CalcKeyButton(
                            label = "−",
                            bgColor = pal.primarySoft,
                            borderColor = pal.primary.copy(alpha = 0.35f),
                            textColor = pal.primary,
                            modifier = Modifier.weight(1f),
                            onClick = { onExpressionChange(MiniCalcEvaluator.appendToken(expression, "−")) }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("1", "2", "3").forEach { digit ->
                            CalcKeyButton(
                                label = digit,
                                bgColor = pal.card,
                                borderColor = pal.border,
                                textColor = pal.text,
                                modifier = Modifier.weight(1f),
                                onClick = { onExpressionChange(MiniCalcEvaluator.appendToken(expression, digit)) }
                            )
                        }
                        CalcKeyButton(
                            label = "+",
                            bgColor = pal.primarySoft,
                            borderColor = pal.primary.copy(alpha = 0.35f),
                            textColor = pal.primary,
                            modifier = Modifier.weight(1f),
                            onClick = { onExpressionChange(MiniCalcEvaluator.appendToken(expression, "+")) }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CalcKeyButton(
                            label = "00",
                            bgColor = pal.card,
                            borderColor = pal.border,
                            textColor = pal.text,
                            modifier = Modifier.weight(1f),
                            onClick = { onExpressionChange(MiniCalcEvaluator.appendToken(expression, "00")) }
                        )
                        CalcKeyButton(
                            label = "0",
                            bgColor = pal.card,
                            borderColor = pal.border,
                            textColor = pal.text,
                            modifier = Modifier.weight(1f),
                            onClick = { onExpressionChange(MiniCalcEvaluator.appendToken(expression, "0")) }
                        )
                        CalcKeyButton(
                            label = ".",
                            bgColor = pal.card,
                            borderColor = pal.border,
                            textColor = pal.text,
                            modifier = Modifier.weight(1f),
                            onClick = { onExpressionChange(MiniCalcEvaluator.appendToken(expression, ".")) }
                        )
                        CalcKeyButton(
                            label = "=",
                            bgColor = pal.primary,
                            borderColor = pal.primary,
                            textColor = Color.White,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val res = MiniCalcEvaluator.evaluate(expression, allowTrailingOperator = true)
                                if (res is CalcEvalResult.Value) {
                                    val formatted = MiniCalcEvaluator.formatForAmountField(res.amount)
                                    onExpressionChange(formatted)
                                    if (res.amount > 0.0) {
                                        onApplyResult(formatted, false)
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CalcKeyButton(
    label: String,
    bgColor: Color,
    borderColor: Color,
    textColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier
            .height(38.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(9.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = textColor
            )
        }
    }
}

@Composable
private fun CalcBackspaceButton(
    bgColor: Color,
    borderColor: Color,
    iconColor: Color,
    contentDescription: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier
            .height(38.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(9.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.Backspace,
                contentDescription = contentDescription,
                modifier = Modifier.size(18.dp),
                tint = iconColor
            )
        }
    }
}
