package com.xm.expense.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xm.expense.domain.Alerts
import com.xm.expense.domain.Budget
import com.xm.expense.domain.Money
import com.xm.expense.domain.Pool

/** 粗边框卡片：整个应用的容器语言，不用阴影、不用圆角渐变。 */
@Composable
fun BrutalCard(
    modifier: Modifier = Modifier,
    borderColor: Color = Palette.Line,
    background: Color = Palette.Card,
    content: @Composable ColumnScopeAlias.() -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(background, RoundedCornerShape(4.dp))
            .border(2.dp, borderColor, RoundedCornerShape(4.dp))
            .padding(14.dp)
    ) { content() }
}

typealias ColumnScopeAlias = androidx.compose.foundation.layout.ColumnScope

/** 小标签。 */
@Composable
fun Tag(text: String, color: Color = Palette.Ink) {
    Text(
        text = text,
        style = LabelStyle,
        color = color,
        modifier = Modifier
            .border(1.dp, color, RoundedCornerShape(2.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

/** 进度条：粗、实心、无圆角，和卡片边框同一套语言。 */
@Composable
fun Bar(ratio: Double, color: Color, modifier: Modifier = Modifier) {
    // 记下一笔账之后进度条是「跳」过去的，眼睛跟不上；补 260ms 过渡，
    // 用户才看得出「这一笔把它推到了哪」。颜色也一起渐变（池子告急会变红）。
    val target = ratio.coerceIn(0.0, 1.0).toFloat()
    val animatedRatio by animateFloatAsState(
        targetValue = target,
        animationSpec = androidx.compose.animation.core.tween(durationMillis = 260),
        label = "barRatio"
    )
    val animatedColor by animateColorAsState(targetValue = color, label = "barColor")
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(10.dp)
            .border(1.dp, Palette.Line)
            .background(Color.Transparent)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(animatedRatio)
                .height(10.dp)
                .background(animatedColor)
        )
    }
}

/** 单个池子卡片。 */
@Composable
fun PoolCard(
    title: String,
    state: Budget.PoolState,
    color: Color,
    hint: String,
    modifier: Modifier = Modifier
) {
    BrutalCard(modifier = modifier, borderColor = color) {
        Text(title, style = LabelStyle, color = Palette.Muted)
        Spacer(Modifier.height(6.dp))
        Text(Money.formatYuan(state.remaining), style = MoneySmall, color = Palette.Ink)
        Spacer(Modifier.height(6.dp))
        Bar(state.usedRatio, color)
        Spacer(Modifier.height(6.dp))
        Text(
            "已用 ${Money.format(state.spent)} / ${Money.format(state.total)}",
            style = MaterialTheme.typography.bodyMedium,
            color = Palette.Muted
        )
        Spacer(Modifier.height(4.dp))
        Text(hint, style = LabelStyle, color = color)
    }
}

/** 提醒横幅：颜色与级别对应，文案直接给结论。 */
@Composable
fun AlertBanner(alert: Alerts.Alert, onDismiss: (() -> Unit)? = null) {
    val color = when (alert.level) {
        Alerts.Level.RED -> Palette.Red
        Alerts.Level.ORANGE -> Palette.Orange
        Alerts.Level.YELLOW -> Palette.Yellow
        Alerts.Level.NONE -> Palette.Muted
    }
    BrutalCard(borderColor = color, background = Palette.Card) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                when (alert.level) {
                    Alerts.Level.RED -> "红色拦截"
                    Alerts.Level.ORANGE -> "橙色预警"
                    Alerts.Level.YELLOW -> "黄色预警"
                    Alerts.Level.NONE -> "提示"
                },
                style = LabelStyle,
                color = color
            )
            Spacer(Modifier.width(8.dp))
            Text(alert.title, style = MaterialTheme.typography.titleMedium)
            if (onDismiss != null) {
                Spacer(Modifier.width(8.dp))
                Text(
                    "知道了",
                    style = LabelStyle,
                    color = Palette.Muted,
                    modifier = Modifier.clickable { onDismiss() }
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(alert.message, style = MaterialTheme.typography.bodyMedium, color = Palette.Ink)
    }
}

/** 关键指标格：等宽数字，一眼能比。 */
@Composable
fun Metric(label: String, value: String, emphasize: Color = Palette.Ink, hint: String = "") {
    Column {
        Text(label, style = LabelStyle, color = Palette.Muted)
        Spacer(Modifier.height(4.dp))
        Text(value, style = MoneySmall, color = emphasize)
        if (hint.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(hint, style = LabelStyle, color = Palette.Muted)
        }
    }
}

/**
 * 四池在首页的布局：2×4 里取 2×2。
 *
 * 不横排四个：四个等宽卡片会把「还剩多少钱」压成两行小字，
 * 而这四个数字是首页最该被一眼看懂的东西。两行两列刚好一屏放得下。
 */
@Composable
fun PoolRow(snapshot: Budget.Snapshot) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PoolCard(
                title = "基础生存",
                state = snapshot.base,
                color = Palette.Base,
                hint = "红线 · 日基准 ${Money.format(snapshot.baseDaily)}",
                modifier = Modifier.weight(1f)
            )
            PoolCard(
                title = "日常弹性",
                state = snapshot.daily,
                color = Palette.Flex,
                hint = if (snapshot.daily.isExhausted) "已花光 · 下一档是享乐" else "奶茶零食，不摊日均",
                modifier = Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PoolCard(
                title = "弹性享乐",
                state = snapshot.pleasure,
                color = Palette.Pleasure,
                hint = when {
                    snapshot.pleasure.total <= 0L -> "本账期没留这个额度"
                    snapshot.pleasure.isExhausted -> "已花光 · 停用"
                    else -> "最后一档 · 日用光才动"
                },
                modifier = Modifier.weight(1f)
            )
            PoolCard(
                title = "固定必扣",
                state = snapshot.fixed,
                color = Palette.Fixed,
                hint = "已预留，不进日均",
                modifier = Modifier.weight(1f)
            )
        }
    }
}

/** 池子中文名。 */
fun poolLabel(pool: Pool): String = when (pool) {
    Pool.FIXED -> "固定必扣池"
    Pool.BASE -> "基础生存池"
    Pool.DAILY -> "日常弹性池"
    Pool.PLEASURE -> "弹性享乐池"
}

/** 池子的短名：芯片、下拉这类窄地方用它。 */
fun poolShortLabel(pool: Pool): String = when (pool) {
    Pool.FIXED -> "必扣"
    Pool.BASE -> "基础生存"
    Pool.DAILY -> "日常弹性"
    Pool.PLEASURE -> "弹性享乐"
}

fun poolColor(pool: Pool): Color = when (pool) {
    Pool.FIXED -> Palette.Fixed
    Pool.BASE -> Palette.Base
    Pool.DAILY -> Palette.Flex
    Pool.PLEASURE -> Palette.Pleasure
}

/** 空状态：直接告诉用户下一步做什么。 */
@Composable
fun EmptyHint(title: String, body: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    BrutalCard {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = Palette.Muted)
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(12.dp))
            PrimaryButton(actionLabel, onAction)
        }
    }
}

/**
 * 「不计入本账期」的常用原因芯片。
 *
 * 排成两行而不是一行：四个原因（已报销 / 待报销 / 他人代付 / 一次性支出）
 * 横着排在小屏上会挤成两三个字一截。这只是一个快捷填入，
 * 真正落库的是自由文本，用户想写「给室友垫的机票」也照样可以。
 */
@Composable
fun ReasonChips(reasons: List<String>, current: String, onPick: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        reasons.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (r in row) {
                    ChoiceChip(r, current == r, Palette.Orange) { onPick(r) }
                }
            }
        }
    }
}

/** 主按钮：实心墨色，粗边框。 */
/**
 * 主按钮。
 *
 * 微动效约定（全应用同一套）：**按下缩到 96%、松手弹回**，用 spring 而不是线性动画。
 * 目的不是好看，是「我这一下点到了」——触摸屏上没有物理反馈，
 * 按钮如果只换颜色，快速连点时用户根本不知道自己点中没点中。
 */
@Composable
fun PrimaryButton(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.96f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessHigh),
        label = "primaryPress"
    )
    val bg by animateColorAsState(
        targetValue = if (enabled) Palette.Ink else Palette.Muted,
        label = "primaryBg"
    )
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .background(bg, RoundedCornerShape(4.dp))
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled
            ) { onClick() }
            .padding(horizontal = 18.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = Palette.Paper, fontWeight = FontWeight.Bold)
    }
}

/** 次按钮：空心描边。按下反馈同上，只是底色从透明到浅色。 */
@Composable
fun GhostButton(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.96f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessHigh),
        label = "ghostPress"
    )
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .border(2.dp, if (enabled) Palette.Ink else Palette.Muted, RoundedCornerShape(4.dp))
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled
            ) { onClick() }
            .padding(horizontal = 18.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = if (enabled) Palette.Ink else Palette.Muted, fontWeight = FontWeight.Bold)
    }
}
