package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.AccountModel
import com.example.data.FinanceCalculator
import com.example.ui.theme.LocalNaqdiPalette

fun hexToColor(hex: String?, fallback: Color = Color(0xFF16865A)): Color {
    return try {
        val clean = (hex ?: "").trim()
        if (clean.startsWith("#")) Color(android.graphics.Color.parseColor(clean)) else fallback
    } catch (_: Exception) {
        fallback
    }
}

fun maskAmountIfHidden(formatted: String, hideBalances: Boolean): String =
    if (hideBalances) "••••" else formatted

@Composable
fun NaqdiCard(
    modifier: Modifier = Modifier,
    backgroundColor: Color? = null,
    borderColor: Color? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val pal = LocalNaqdiPalette.current
    val shape = RoundedCornerShape(16.dp)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier),
        shape = shape,
        color = backgroundColor ?: pal.card,
        border = BorderStroke(1.dp, borderColor ?: pal.border),
        shadowElevation = if (pal.isDark) 0.dp else 1.dp
    ) {
        Column(modifier = Modifier.padding(14.dp), content = content)
    }
}

@Composable
fun StatTile(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    val pal = LocalNaqdiPalette.current
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = pal.cardAlt,
        border = BorderStroke(1.dp, pal.border)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = pal.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun AccountPillsBar(
    accounts: List<AccountModel>,
    activeId: String?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val pal = LocalNaqdiPalette.current
    if (accounts.isEmpty()) return
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        for (acc in accounts) {
            val selected = acc.id == activeId
            Surface(
                modifier = Modifier.clickable { onSelect(acc.id) },
                shape = RoundedCornerShape(20.dp),
                color = if (selected) pal.primary else pal.card,
                border = BorderStroke(1.dp, if (selected) pal.primary else pal.border)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (acc.accountType == "bank_wallet") {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (selected) Color.White else pal.primary)
                        )
                    }
                    Text(
                        text = acc.name,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) Color.White else pal.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
fun MonthFilterRow(
    months: List<String>,
    selectedMonth: String,
    lang: String,
    onSelect: (String) -> Unit
) {
    val pal = LocalNaqdiPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val options = listOf("all") + months
        for (m in options) {
            val sel = m == selectedMonth
            Surface(
                modifier = Modifier.clickable { onSelect(m) },
                shape = RoundedCornerShape(10.dp),
                color = if (sel) pal.primarySoft else pal.card,
                border = BorderStroke(1.dp, if (sel) pal.primary else pal.border)
            ) {
                Text(
                    text = FinanceCalculator.monthLabel(m, lang),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (sel) pal.primary else pal.muted
                )
            }
        }
    }
}

@Composable
fun NaqdiProgressBar(
    progress: Float,
    barColor: Color,
    modifier: Modifier = Modifier
) {
    val pal = LocalNaqdiPalette.current
    val clamped = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 0f
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(9.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(pal.cardAlt)
            .border(0.5.dp, pal.border, RoundedCornerShape(6.dp))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(clamped)
                .height(9.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(barColor)
        )
    }
}

@Composable
fun NaqdiPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color? = null,
    enabled: Boolean = true
) {
    val pal = LocalNaqdiPalette.current
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(46.dp),
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor ?: pal.primary,
            contentColor = Color.White
        )
    ) {
        Text(text = text, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun NaqdiSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    textColor: Color? = null,
    enabled: Boolean = true
) {
    val pal = LocalNaqdiPalette.current
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(44.dp),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, pal.border)
    ) {
        Text(
            text = text,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
            color = textColor ?: pal.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun SmallChip(
    label: String,
    bgColor: Color,
    textColor: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bgColor)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
