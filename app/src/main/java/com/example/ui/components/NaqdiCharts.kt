package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.CategorySet
import com.example.data.FinanceCalculator
import com.example.data.MonthPoint
import com.example.data.MonthlyComparisonPoint
import com.example.ui.i18n.Strings
import com.example.ui.theme.LocalNaqdiPalette
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

private fun lerpFloat(start: Float, end: Float, fraction: Float): Float =
    start + (end - start) * fraction

private data class MonthBarNorm(
    val incNorm: Float,
    val expNorm: Float,
    val netNorm: Float,
    val hasInc: Boolean,
    val hasExp: Boolean,
    val hasNet: Boolean
)

private data class ComparisonChartSnapshot(
    val zeroRatio: Float,
    val showNet: Boolean,
    val byYm: Map<String, MonthBarNorm>
)

@Composable
fun ExpenseDonutChart(
    byCategory: Map<String, Double>,
    cats: CategorySet,
    lang: String,
    hideBalances: Boolean,
    selectedCategory: String? = null,
    onSelectCategory: ((String?) -> Unit)? = null,
    animationKey: Any = Unit
) {
    val pal = LocalNaqdiPalette.current
    val cur = Strings.cur(lang)
    val total = byCategory.values.sum()
    if (total <= 0.0) {
        Text(
            text = Strings.tr(lang, "لا توجد مصروفات مسجلة في هذه الفترة.", "No expenses recorded in this period."),
            style = MaterialTheme.typography.bodyMedium,
            color = pal.muted
        )
        return
    }

    val sorted = remember(byCategory) { byCategory.entries.sortedByDescending { it.value } }
    val activeCat = selectedCategory?.takeIf { byCategory.containsKey(it) }
    val activeAmt = activeCat?.let { byCategory[it] } ?: total
    val activePct = if (total > 0.0) ((activeAmt / total) * 100.0).toInt() else 0

    val sweepProgress = remember { Animatable(0f) }
    LaunchedEffect(animationKey, sorted.size, total) {
        sweepProgress.snapTo(0f)
        sweepProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing)
        )
    }

    val focusBlend by animateFloatAsState(
        targetValue = if (activeCat != null) 1f else 0f,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "donutFocusBlend"
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            modifier = Modifier
                .size(144.dp)
                .clickable(enabled = onSelectCategory != null && activeCat != null) {
                    onSelectCategory?.invoke(null)
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.size(138.dp)) {
                val baseStroke = 22.dp.toPx()
                val activeStroke = 26.dp.toPx()
                val diameter = size.minDimension - activeStroke
                val topLeft = Offset(activeStroke / 2f, activeStroke / 2f)
                val arcSize = Size(diameter, diameter)
                val maxSweepTotal = 360f * sweepProgress.value
                var drawnSoFar = 0f
                var startAngle = -90f
                for ((catName, amt) in sorted) {
                    val fullSweep = ((amt / total) * 360.0).toFloat()
                    val visibleSweep = (maxSweepTotal - drawnSoFar).coerceIn(0f, fullSweep)
                    if (visibleSweep > 0.5f) {
                        val baseColor = hexToColor(FinanceCalculator.categoryColor(catName, cats, "expense"), pal.primary)
                        val isTarget = activeCat == catName
                        val alpha = if (activeCat == null || isTarget) 1f else lerpFloat(1f, 0.25f, focusBlend)
                        val sw = if (isTarget) lerpFloat(baseStroke, activeStroke, focusBlend) else baseStroke
                        drawArc(
                            color = baseColor.copy(alpha = alpha),
                            startAngle = startAngle,
                            sweepAngle = max(1.5f, visibleSweep - if (visibleSweep >= fullSweep - 0.5f) 1.5f else 0f),
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = sw, cap = StrokeCap.Butt)
                        )
                    }
                    startAngle += fullSweep
                    drawnSoFar += fullSweep
                }
            }
            AnimatedContent(
                targetState = Triple(activeCat, activeAmt, activePct),
                transitionSpec = {
                    fadeIn(tween(180)).togetherWith(fadeOut(tween(120)))
                },
                label = "donutCenterReadout"
            ) { (cat, amt, pct) ->
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(horizontal = 16.dp)
                ) {
                    Text(
                        text = if (cat != null) {
                            Strings.categoryLabelLocalized(cat, lang)
                        } else {
                            Strings.tr(lang, "الإجمالي", "Total")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = pal.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = maskAmountIfHidden(FinanceCalculator.moneyFormat(amt), hideBalances),
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum",
                            textDirection = TextDirection.Ltr
                        ),
                        color = pal.text,
                        maxLines = 1
                    )
                    Text(
                        text = if (cat != null) "$pct%" else cur,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (cat != null) pal.primary else pal.muted
                    )
                }
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            for ((catName, amt) in sorted.take(6)) {
                val pct = ((amt / total) * 100.0).toInt()
                val color = hexToColor(FinanceCalculator.categoryColor(catName, cats, "expense"), pal.primary)
                val isSelected = activeCat == catName
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSelected) pal.primarySoft else Color.Transparent)
                        .clickable(enabled = onSelectCategory != null) {
                            onSelectCategory?.invoke(if (isSelected) null else catName)
                        }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(color)
                        )
                        Text(
                            text = Strings.categoryLabelLocalized(catName, lang),
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = pal.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "${maskAmountIfHidden(FinanceCalculator.moneyFormat(amt), hideBalances)} ($pct%)",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum",
                            textDirection = TextDirection.Ltr
                        ),
                        color = if (isSelected) pal.primary else pal.muted
                    )
                }
            }
        }
    }
}

@Composable
fun MonthlyComparisonChart(
    points: List<MonthlyComparisonPoint>,
    selectedMonthYm: String,
    includeAllAccounts: Boolean,
    lang: String,
    hideBalances: Boolean,
    onToggleScope: (Boolean) -> Unit,
    onSelectMonth: (String) -> Unit,
    onViewMonthTransactions: (String) -> Unit
) {
    val pal = LocalNaqdiPalette.current
    val cur = Strings.cur(lang)

    var showIncome by remember { mutableStateOf(true) }
    var showExpense by remember { mutableStateOf(true) }
    var showNet by remember { mutableStateOf(true) }

    val scrollState = rememberScrollState()
    LaunchedEffect(points.size) {
        scrollState.scrollTo(scrollState.maxValue)
    }

    val selectedPoint = points.firstOrNull { it.ym == selectedMonthYm } ?: points.lastOrNull()
    val hasAnyActivity = points.any { it.income > 0.0 || it.expense > 0.0 }

    val maxPositive = remember(points, showIncome, showExpense, showNet) {
        var m = 100.0
        for (p in points) {
            if (showIncome) m = max(m, p.income)
            if (showExpense) m = max(m, p.expense)
            if (showNet) m = max(m, p.net)
        }
        m
    }
    val minNegative = remember(points, showNet) {
        var m = 0.0
        if (showNet) {
            for (p in points) {
                m = min(m, p.net)
            }
        }
        m
    }
    val yRange = max(1.0, maxPositive - minNegative)
    val zeroRatio = ((maxPositive) / yRange).toFloat().coerceIn(0.15f, 1f)

    val targetSnapshot = remember(points, showIncome, showExpense, showNet, maxPositive, minNegative, yRange, zeroRatio) {
        val map = LinkedHashMap<String, MonthBarNorm>(points.size)
        val safeMaxPos = max(1.0, maxPositive)
        val safeMinNeg = max(1.0, -minNegative)
        for (p in points) {
            val incN = if (showIncome && p.income > 0.0) ((p.income / safeMaxPos).toFloat() * zeroRatio).coerceIn(0f, zeroRatio) else 0f
            val expN = if (showExpense && p.expense > 0.0) ((p.expense / safeMaxPos).toFloat() * zeroRatio).coerceIn(0f, zeroRatio) else 0f
            val netN = if (p.net >= 0.0) {
                (zeroRatio - ((p.net / safeMaxPos).toFloat() * zeroRatio)).coerceIn(0f, zeroRatio)
            } else {
                (zeroRatio + (((-p.net) / safeMinNeg).toFloat() * (1f - zeroRatio))).coerceIn(zeroRatio, 1f)
            }
            map[p.ym] = MonthBarNorm(
                incNorm = incN,
                expNorm = expN,
                netNorm = netN,
                hasInc = showIncome && p.income > 0.0,
                hasExp = showExpense && p.expense > 0.0,
                hasNet = showNet
            )
        }
        ComparisonChartSnapshot(zeroRatio = zeroRatio, showNet = showNet, byYm = map)
    }

    var prevSnapshot by remember { mutableStateOf<ComparisonChartSnapshot?>(null) }
    val morphProgress = remember { Animatable(0f) }

    LaunchedEffect(targetSnapshot) {
        morphProgress.snapTo(0f)
        morphProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 390, easing = FastOutSlowInEasing)
        )
        prevSnapshot = targetSnapshot
    }

    val selectedIndex = remember(points, selectedPoint?.ym) {
        points.indexOfFirst { it.ym == selectedPoint?.ym }.coerceAtLeast(0)
    }
    val animatedSelectedIdx by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
        label = "selectedMonthBand"
    )

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Scope Segmented Switch: All Accounts (12M) vs Active Account
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                true to Strings.tr(lang, "كل الحسابات (12 شهراً)", "All Accounts (12M)"),
                false to Strings.tr(lang, "الحساب النشط", "Active Account")
            ).forEach { (isAll, label) ->
                val active = includeAllAccounts == isAll
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onToggleScope(isAll) },
                    shape = RoundedCornerShape(9.dp),
                    color = if (active) pal.primarySoft else pal.cardAlt,
                    border = BorderStroke(1.dp, if (active) pal.primary else pal.border)
                ) {
                    Text(
                        text = label,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                        ),
                        color = if (active) pal.primary else pal.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Interactive Series Toggles
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SeriesToggleItem(
                label = Strings.income(lang),
                color = pal.primary,
                active = showIncome,
                onClick = { if (showExpense || showNet || !showIncome) showIncome = !showIncome }
            )
            SeriesToggleItem(
                label = Strings.expense(lang),
                color = pal.danger,
                active = showExpense,
                onClick = { if (showIncome || showNet || !showExpense) showExpense = !showExpense }
            )
            SeriesToggleItem(
                label = Strings.tr(lang, "الصافي", "Net"),
                color = pal.transfer,
                active = showNet,
                isLine = true,
                onClick = { if (showIncome || showExpense || !showNet) showNet = !showNet }
            )
        }

        if (!hasAnyActivity) {
            Text(
                text = Strings.tr(lang, "لا توجد حركات مالية مسجلة خلال آخر 12 شهراً بعد.", "No financial activity recorded in the last 12 months yet."),
                style = MaterialTheme.typography.bodySmall,
                color = pal.muted,
                modifier = Modifier.padding(vertical = 12.dp)
            )
        } else {
            val slotWidthDp = 52.dp
            val chartTotalWidth = slotWidthDp * max(6, points.size)
            val tAnim = morphProgress.value
            val prevSnap = prevSnapshot
            val currentZeroRatio = if (prevSnap != null) {
                lerpFloat(prevSnap.zeroRatio, targetSnapshot.zeroRatio, tAnim)
            } else {
                targetSnapshot.zeroRatio
            }

            // Force physical LTR inside chart canvas + month labels so bars, taps, scroll-to-latest, and labels align 1:1 in Arabic RTL
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(scrollState)
                ) {
                    Canvas(
                    modifier = Modifier
                        .width(chartTotalWidth)
                        .height(172.dp)
                        .pointerInput(points) {
                            detectTapGestures { offset ->
                                if (points.isNotEmpty()) {
                                    val slotPx = size.width.toFloat() / points.size
                                    val idx = (offset.x / slotPx).toInt().coerceIn(0, points.lastIndex)
                                    onSelectMonth(points[idx].ym)
                                }
                            }
                        }
                ) {
                    val topPad = 14.dp.toPx()
                    val bottomPad = 10.dp.toPx()
                    val usableH = (size.height - topPad - bottomPad).coerceAtLeast(24f)
                    val zeroY = topPad + usableH * currentZeroRatio
                    val slotW = size.width / max(1, points.size)
                    val barW = (slotW * 0.28f).coerceAtMost(16.dp.toPx())
                    val gap = 3.dp.toPx()

                    // Horizontal subtle grid lines
                    val gridSteps = 4
                    for (g in 0..gridSteps) {
                        val gy = topPad + (usableH * g) / gridSteps
                        drawLine(
                            color = pal.border.copy(alpha = 0.65f),
                            start = Offset(0f, gy),
                            end = Offset(size.width, gy),
                            strokeWidth = 1.dp.toPx()
                        )
                    }

                    // Zero baseline (dashed if negative net exists)
                    drawLine(
                        color = pal.muted.copy(alpha = 0.55f),
                        start = Offset(0f, zeroY),
                        end = Offset(size.width, zeroY),
                        strokeWidth = 1.2.dp.toPx(),
                        pathEffect = if (minNegative < 0.0) PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f) else null
                    )

                    // Smoothly gliding selected-month highlight band
                    if (points.isNotEmpty()) {
                        val selLeft = animatedSelectedIdx * slotW
                        drawRoundRect(
                            color = pal.primarySoft.copy(alpha = 0.72f),
                            topLeft = Offset(selLeft + 3.dp.toPx(), topPad - 4.dp.toPx()),
                            size = Size(slotW - 6.dp.toPx(), usableH + 8.dp.toPx()),
                            cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx())
                        )
                    }

                    // Draw grouped bars with smooth morphing / staggered entrance
                    val netPoints = ArrayList<Pair<Offset, Boolean>>(points.size)
                    points.forEachIndexed { idx, pt ->
                        val slotLeft = idx * slotW
                        val center = slotLeft + slotW / 2f
                        val focusW = (1f - abs(idx - animatedSelectedIdx)).coerceIn(0f, 1f)
                        val colProgress = if (prevSnap == null) {
                            ((tAnim * 1.28f) - idx * 0.025f).coerceIn(0f, 1f)
                        } else {
                            tAnim
                        }

                        val tgt = targetSnapshot.byYm[pt.ym]
                        val prv = prevSnap?.byYm?.get(pt.ym)

                        val incNorm = lerpFloat(prv?.incNorm ?: 0f, tgt?.incNorm ?: 0f, colProgress)
                        val expNorm = lerpFloat(prv?.expNorm ?: 0f, tgt?.expNorm ?: 0f, colProgress)

                        if (incNorm > 0.001f) {
                            val bh = (incNorm * usableH).coerceAtLeast(if (tgt?.hasInc == true) 3.dp.toPx() * colProgress else 0f)
                            if (bh > 0.5f) {
                                val alpha = lerpFloat(0.78f, 1f, focusW)
                                drawRoundRect(
                                    color = pal.primary.copy(alpha = alpha),
                                    topLeft = Offset(
                                        x = if (showExpense) center - barW - gap / 2f else center - barW / 2f,
                                        y = zeroY - bh
                                    ),
                                    size = Size(barW, bh),
                                    cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                                )
                            }
                        }

                        if (expNorm > 0.001f) {
                            val bh = (expNorm * usableH).coerceAtLeast(if (tgt?.hasExp == true) 3.dp.toPx() * colProgress else 0f)
                            if (bh > 0.5f) {
                                val alpha = lerpFloat(0.75f, 0.96f, focusW)
                                drawRoundRect(
                                    color = pal.danger.copy(alpha = alpha),
                                    topLeft = Offset(
                                        x = if (showIncome) center + gap / 2f else center - barW / 2f,
                                        y = zeroY - bh
                                    ),
                                    size = Size(barW, bh),
                                    cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                                )
                            }
                        }

                        if (showNet) {
                            val startNetN = prv?.netNorm ?: currentZeroRatio
                            val endNetN = tgt?.netNorm ?: currentZeroRatio
                            val curNetN = lerpFloat(startNetN, endNetN, colProgress)
                            netPoints.add(Offset(center, topPad + curNetN * usableH) to (pt.net < 0.0))
                        }
                    }

                    // Net cashflow trend line overlay
                    if (showNet && netPoints.isNotEmpty()) {
                        val lineAlpha = if (prevSnap != null && !prevSnap.showNet) tAnim else 1f
                        val linePath = Path()
                        netPoints.forEachIndexed { idx, (ptOffset, _) ->
                            if (idx == 0) linePath.moveTo(ptOffset.x, ptOffset.y)
                            else linePath.lineTo(ptOffset.x, ptOffset.y)
                        }
                        drawPath(
                            path = linePath,
                            color = pal.transfer.copy(alpha = lineAlpha),
                            style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                        netPoints.forEachIndexed { idx, (ptOffset, isNeg) ->
                            val focusW = (1f - abs(idx - animatedSelectedIdx)).coerceIn(0f, 1f)
                            val dotReveal = if (prevSnap == null) {
                                ((tAnim * 1.28f) - idx * 0.025f).coerceIn(0f, 1f)
                            } else {
                                lineAlpha
                            }
                            val r = lerpFloat(3.2.dp.toPx(), 5.dp.toPx(), focusW) * dotReveal
                            if (r > 0.5f) {
                                drawCircle(color = pal.card, radius = r + 1.5.dp.toPx(), center = ptOffset)
                                drawCircle(
                                    color = (if (isNeg) pal.danger else pal.transfer).copy(alpha = dotReveal),
                                    radius = r,
                                    center = ptOffset
                                )
                            }
                        }
                    }
                }

                // Tappable Month Labels Row aligned under every bar group
                Row(modifier = Modifier.width(chartTotalWidth)) {
                    for (pt in points) {
                        val isSel = pt.ym == selectedPoint?.ym
                        Box(
                            modifier = Modifier
                                .width(slotWidthDp)
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { onSelectMonth(pt.ym) }
                                .padding(vertical = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = pt.shortLabel,
                                fontSize = 11.sp,
                                fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSel) pal.primary else pal.muted,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
            }
        }

        // Selected Month Detail Summary & Drill-Down CTA with smooth transition
        if (selectedPoint != null) {
            HorizontalDivider(color = pal.border.copy(alpha = 0.8f))
            AnimatedContent(
                targetState = selectedPoint,
                transitionSpec = {
                    (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                        slideInVertically(tween(220, easing = FastOutSlowInEasing)) { it / 12 })
                        .togetherWith(fadeOut(tween(140)))
                },
                label = "selectedMonthSummary"
            ) { point ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = point.fullLabel,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = pal.text
                            )
                            val meta = buildList {
                                add("${point.txCount} ${Strings.tr(lang, "حركة", "entries")}")
                                point.savingsRatePct?.let { sr ->
                                    add("${Strings.tr(lang, "ادخار", "Savings")}: ${sr.toInt()}%")
                                }
                                point.momExpensePct?.let { mom ->
                                    val sign = if (mom >= 0) "+" else ""
                                    add("${Strings.tr(lang, "المصروف", "Exp")}: $sign${mom.toInt()}%")
                                }
                            }.joinToString(" · ")
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.labelSmall,
                                color = pal.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = "${maskAmountIfHidden(FinanceCalculator.signedMoneyFormat(point.net), hideBalances)} $cur",
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = FontWeight.Bold,
                                fontFeatureSettings = "tnum",
                                textDirection = TextDirection.Ltr
                            ),
                            color = if (point.net >= 0.0) pal.primary else pal.danger
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StatTile(
                            label = Strings.income(lang),
                            value = "${maskAmountIfHidden(FinanceCalculator.moneyFormat(point.income), hideBalances)} $cur",
                            valueColor = pal.primary,
                            modifier = Modifier.weight(1f)
                        )
                        StatTile(
                            label = Strings.expense(lang),
                            value = "${maskAmountIfHidden(FinanceCalculator.moneyFormat(point.expense), hideBalances)} $cur",
                            valueColor = pal.danger,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    NaqdiSecondaryButton(
                        text = Strings.tr(
                            lang,
                            "عرض معاملات ${point.fullLabel}",
                            "View ${point.fullLabel} Transactions"
                        ),
                        onClick = { onViewMonthTransactions(point.ym) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
private fun SeriesToggleItem(
    label: String,
    color: Color,
    active: Boolean,
    isLine: Boolean = false,
    onClick: () -> Unit
) {
    val pal = LocalNaqdiPalette.current
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable { onClick() }
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (isLine) {
            Box(
                modifier = Modifier
                    .width(12.dp)
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (active) color else pal.border)
            )
        } else {
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (active) color else pal.border)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
            ),
            color = if (active) pal.text else pal.muted
        )
    }
}

@Composable
fun SixMonthActivityChart(
    points: List<MonthPoint>,
    lang: String,
    hideBalances: Boolean
) {
    val pal = LocalNaqdiPalette.current
    val maxVal = max(1.0, points.maxOfOrNull { max(it.income, it.expense) } ?: 1.0)
    val enterAnim = remember { Animatable(0f) }
    LaunchedEffect(points) {
        enterAnim.snapTo(0f)
        enterAnim.animateTo(1f, tween(durationMillis = 400, easing = FastOutSlowInEasing))
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(pal.primary))
                Text(Strings.income(lang), style = MaterialTheme.typography.labelSmall, color = pal.muted)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(pal.danger))
                Text(Strings.expense(lang), style = MaterialTheme.typography.labelSmall, color = pal.muted)
            }
        }

        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(130.dp)
                        .padding(top = 6.dp)
                ) {
                    val slotW = size.width / max(1, points.size)
                    val barW = (slotW * 0.28f).coerceAtMost(24.dp.toPx())
                    val gap = 4.dp.toPx()
                    val h = size.height
                    val p = enterAnim.value

                    drawLine(
                        color = pal.border,
                        start = Offset(0f, h),
                        end = Offset(size.width, h),
                        strokeWidth = 1.dp.toPx()
                    )

                    points.forEachIndexed { idx, pt ->
                        val center = idx * slotW + slotW / 2f
                        val colP = ((p * 1.25f) - idx * 0.04f).coerceIn(0f, 1f)
                        val incH = ((pt.income / maxVal) * (h * 0.9f)).toFloat().coerceAtLeast(if (pt.income > 0) 4.dp.toPx() else 0f) * colP
                        val expH = ((pt.expense / maxVal) * (h * 0.9f)).toFloat().coerceAtLeast(if (pt.expense > 0) 4.dp.toPx() else 0f) * colP

                        if (incH > 0.5f) {
                            drawRoundRect(
                                color = pal.primary,
                                topLeft = Offset(center - barW - gap / 2f, h - incH),
                                size = Size(barW, incH),
                                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                            )
                        }
                        if (expH > 0.5f) {
                            drawRoundRect(
                                color = pal.danger,
                                topLeft = Offset(center + gap / 2f, h - expH),
                                size = Size(barW, expH),
                                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceAround
                ) {
                    for (pt in points) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(pt.shortLabel, fontSize = 11.sp, color = pal.muted, fontWeight = FontWeight.Medium)
                            val net = pt.income - pt.expense
                            Text(
                                text = maskAmountIfHidden(FinanceCalculator.signedMoneyFormat(net), hideBalances),
                                fontSize = 10.sp,
                                color = if (net >= 0) pal.primary else pal.danger,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}
