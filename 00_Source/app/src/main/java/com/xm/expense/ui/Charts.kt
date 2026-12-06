package com.xm.expense.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.xm.expense.domain.Money
import com.xm.expense.domain.Reports
import kotlin.math.max

/**
 * 每日 / 每月统计折线图。
 *
 * 自己用 Canvas 画而不是引第三方图表库：本应用纯离线、少依赖，
 * 而这里只需要一条折线 + 零填充，库带来的体积和 API 复杂度不划算。
 *
 * 画的是**支出**。收入单独放在总览卡片里——两个量级不同的序列叠在一张图上，
 * 小的那个会被压成一条贴底的直线，看不出任何信息。
 */
@Composable
fun LineChart(
    points: List<Reports.Point>,
    color: Color = Palette.Ink,
    modifier: Modifier = Modifier
) {
    if (points.isEmpty()) {
        Text("这个区间还没有数据。", style = MaterialTheme.typography.bodyMedium, color = Palette.Muted)
        return
    }
    val maxValue = points.maxOf { it.expense }
    val peakIndex = points.indexOfFirst { it.expense == maxValue }

    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(150.dp)
        ) {
            val w = size.width
            val h = size.height
            val padTop = 6f
            val usable = h - padTop

            // 基线：给折线一个落脚点，零值也能看出「这天是 0」
            drawLine(
                color = Palette.Muted,
                start = Offset(0f, h),
                end = Offset(w, h),
                strokeWidth = 1.5f
            )

            if (maxValue <= 0L) return@Canvas

            val stepX = if (points.size > 1) w / (points.size - 1) else w
            fun yOf(v: Long): Float = padTop + usable - (v.toFloat() / maxValue.toFloat()) * usable

            val path = Path()
            points.forEachIndexed { i, p ->
                val x = i * stepX
                val y = yOf(p.expense)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, color = color, style = Stroke(width = 2.5f))

            // 只标峰值点：满屏圆点会盖住折线本身
            if (peakIndex >= 0 && maxValue > 0L) {
                val px = peakIndex * stepX
                val py = yOf(maxValue)
                drawCircle(color = Palette.Red, radius = 4f, center = Offset(px, py))
            }
        }

        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                points.first().label.takeLast(5),
                style = LabelStyle,
                color = Palette.Muted
            )
            if (maxValue > 0L) {
                Text(
                    "峰值 ${Money.formatYuan(maxValue)}（${points[peakIndex].label.takeLast(5)}）",
                    style = LabelStyle,
                    color = Palette.Red
                )
            } else {
                Text("没有支出", style = LabelStyle, color = Palette.Muted)
            }
            Text(
                points.last().label.takeLast(5),
                style = LabelStyle,
                color = Palette.Muted
            )
        }
    }
}

/** 分类占比饼图。颜色按金额降序循环取用，不与语义色撞。 */
@Composable
fun PieChart(
    stats: List<Reports.CategoryStat>,
    modifier: Modifier = Modifier
) {
    if (stats.isEmpty()) {
        Text("这个区间还没有数据。", style = MaterialTheme.typography.bodyMedium, color = Palette.Muted)
        return
    }
    val total = stats.sumOf { it.amount }
    if (total <= 0L) {
        Text("这个区间还没有数据。", style = MaterialTheme.typography.bodyMedium, color = Palette.Muted)
        return
    }

    val sliceColors = listOf(
        Palette.Ink,
        Palette.Base,
        Palette.Flex,
        Palette.Fixed,
        Palette.Yellow,
        Palette.Income,
        Palette.Orange,
        Palette.Red
    )

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Canvas(modifier = Modifier.size(120.dp)) {
            val strokeWidth = 26f
            val inset = strokeWidth / 2f
            val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
            var startAngle = -90f
            stats.forEachIndexed { i, s ->
                val sweep = (s.amount.toFloat() / total.toFloat()) * 360f
                drawArc(
                    color = sliceColors[i % sliceColors.size],
                    startAngle = startAngle,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokeWidth)
                )
                startAngle += sweep
            }
        }

        Spacer(Modifier.width(14.dp))

        Column(modifier = Modifier.weight(1f)) {
            stats.take(6).forEachIndexed { i, s ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .background(sliceColors[i % sliceColors.size])
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        s.name,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        "${(s.amount * 100 / max(total, 1L))}%",
                        style = LabelStyle,
                        color = Palette.Muted
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(Money.formatYuan(s.amount), style = MoneySmall)
                }
            }
            if (stats.size > 6) {
                Text(
                    "另有 ${stats.size - 6} 个分类未列出",
                    style = LabelStyle,
                    color = Palette.Muted
                )
            }
        }
    }
}

/** 收支对照条：收入 / 支出 / 结余三格，金额一律等宽。 */
@Composable
fun TotalsRow(t: Reports.Totals, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("收入", style = LabelStyle, color = Palette.Muted)
            Spacer(Modifier.height(3.dp))
            Text(Money.formatYuan(t.income), style = MoneySmall, color = Palette.Income)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text("支出", style = LabelStyle, color = Palette.Muted)
            Spacer(Modifier.height(3.dp))
            Text(Money.formatYuan(t.expense), style = MoneySmall, color = Palette.Ink)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text("结余", style = LabelStyle, color = Palette.Muted)
            Spacer(Modifier.height(3.dp))
            Text(
                Money.formatYuan(t.balance),
                style = MoneySmall,
                color = if (t.balance < 0L) Palette.Red else Palette.Ink
            )
        }
    }
}

/** 顶栏图标按钮：统一的粗边框方块，点击区域够大。 */
@Composable
fun IconSquare(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    onClick: () -> Unit,
    badge: Int = 0
) {
    Box {
        Box(
            modifier = Modifier
                .size(38.dp)
                .border(2.dp, Palette.Line, RoundedCornerShape(4.dp))
                .background(Palette.Card, RoundedCornerShape(4.dp))
                .clickable { onClick() },
            contentAlignment = Alignment.Center
        ) {
            androidx.compose.material3.Icon(
                imageVector = icon,
                contentDescription = description,
                tint = Palette.Ink,
                modifier = Modifier.size(20.dp)
            )
        }
        if (badge > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .background(Palette.Red, RoundedCornerShape(2.dp))
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            ) {
                Text(
                    if (badge > 99) "99+" else "$badge",
                    color = Palette.Paper,
                    style = LabelStyle
                )
            }
        }
    }
}
