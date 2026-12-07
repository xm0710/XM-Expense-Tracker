package com.xm.expense.ui

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.xm.expense.domain.Money
import com.xm.expense.domain.Reports
import kotlin.math.max

/**
 * 图表进入动效的进度 0→1。
 *
 * 借鉴 Apple「动画从当前值开始、用弹簧而非定时曲线」的做法：用 Animatable 从 0
 * 弹到 1，数据变化时（换账期/换筛选）通过 replayKey 重新播放。
 *
 * 「每次点进去都要有动效」：数据变化时 replayKey 改变，LaunchedEffect 随之重跑。
 * 关键在于重跑时先 snapTo(0) 再 animateTo(1)：v0.12 漏了这步，Animatable 停在 1f，
 * animateTo(1f) 原地不动，这就是「有时候点进去不播」的根因。离开页面再回来，
 * composable 重新进入 composition、remember 清空，Animatable 从 0 起，同样会重播。
 *
 * 动效刻意放慢：StiffnessLow + 无过冲，约 0.7~1 秒走完，肉眼能看清「长出来」。
 * reduced-motion：系统把动画时长缩放设为 0 时直接给 1，不播动画——保留信息、
 * 去掉动效，符合无障碍约定。
 */
@Composable
private fun rememberEnterProgress(replayKey: Any): Float {
    val context = LocalContext.current
    val reducedMotion = remember {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        }.getOrDefault(false)
    }
    val anim = remember { Animatable(0f) }
    LaunchedEffect(replayKey) {
        // 每次都从 0 起步，否则 Animatable 停在 1f 时 animateTo(1f) 什么都不做
        anim.snapTo(0f)
        if (reducedMotion) {
            anim.snapTo(1f)
        } else {
            anim.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessLow
                )
            )
        }
    }
    return anim.value
}

/**
 * 每日 / 每月统计折线图。
 *
 * 自己用 Canvas 画而不是引第三方图表库：本应用纯离线、少依赖，
 * 而这里只需要一条折线 + 零填充，库带来的体积和 API 复杂度不划算。
 *
 * 画的是**支出**。收入单独放在总览卡片里——两个量级不同的序列叠在一张图上，
 * 小的那个会被压成一条贴底的直线，看不出任何信息。
 *
 * 进入时折线从左到右逐段生长（spring 驱动），峰值圆点随进度出现。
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
    val replayKey = "${points.size}|${points.first().label}|${points.last().label}|${points.sumOf { it.expense }}"
    val progress = rememberEnterProgress(replayKey)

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

            val coords = points.mapIndexed { i, p -> i * stepX to yOf(p.expense) }

            // 只画到进度覆盖的那一段，末段按小数插值 → 折线连续地「长出来」
            val segFloat = progress * (coords.size - 1)
            val fullSegs = segFloat.toInt().coerceIn(0, coords.size - 1)
            val path = Path()
            path.moveTo(coords[0].first, coords[0].second)
            for (i in 1..fullSegs) {
                path.lineTo(coords[i].first, coords[i].second)
            }
            if (fullSegs < coords.size - 1) {
                val frac = segFloat - fullSegs
                val a = coords[fullSegs]
                val b = coords[fullSegs + 1]
                path.lineTo(
                    a.first + (b.first - a.first) * frac,
                    a.second + (b.second - a.second) * frac
                )
            }
            drawPath(path, color = color, style = Stroke(width = 2.5f))

            // 只标峰值点：满屏圆点会盖住折线本身；进度走到峰值才出现
            if (peakIndex >= 0 && segFloat >= peakIndex) {
                drawCircle(color = Palette.Red, radius = 4f, center = Offset(coords[peakIndex].first, coords[peakIndex].second))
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

/** 分类占比饼图。颜色按金额降序循环取用，不与语义色撞。进入时各扇区依次展开。 */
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

    val replayKey = "${stats.size}|${stats.sumOf { it.amount }}|${stats.first().name}"
    val progress = rememberEnterProgress(replayKey)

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
            val n = stats.size
            stats.forEachIndexed { i, s ->
                val fullSweep = (s.amount.toFloat() / total.toFloat()) * 360f
                // 错峰展开：第 i 片在进度越过 i/(n+1) 后才开始长，相邻扇区始终相接
                val local = ((progress * (n + 1)) - i).coerceIn(0f, 1f)
                val sweep = fullSweep * local
                if (sweep > 0f) {
                    drawArc(
                        color = sliceColors[i % sliceColors.size],
                        startAngle = startAngle,
                        sweepAngle = sweep,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = strokeWidth)
                    )
                }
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
