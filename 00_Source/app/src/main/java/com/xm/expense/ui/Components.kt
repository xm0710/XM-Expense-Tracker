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

/**
 * 卡片（v0.17 起叫「纸片」，函数名保留 `BrutalCard`）。
 *
 * 改名会动上百处调用点，收益只有名字好看；换掉里面的样式才是用户能看见的事：
 * 2dp 纯黑框 → 1dp 淡线 + 16dp 圆角 + 16dp 内边距。
 *
 * 不描边的卡片在纯色背景上会「糊」成一片，所以底色比页面底色亮一档（白 / 暖白纸），
 * 靠明度差分层——这也是系统设置页的做法。
 */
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
            .background(background, Radius.cardShape)
            .then(
                if (borderColor == Color.Transparent) Modifier
                else Modifier.border(1.dp, borderColor, Radius.cardShape)
            )
            .padding(16.dp)
    ) { content() }
}

typealias ColumnScopeAlias = androidx.compose.foundation.layout.ColumnScope

/** 小标签：浅底、无边框。它只是给数字加个注，不该有条黑框抢注意力。 */
@Composable
fun Tag(text: String, color: Color = Palette.Ink) {
    Text(
        text = text,
        style = LabelStyle,
        color = color,
        modifier = Modifier
            .background(Palette.Sunken, Radius.chipShape)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    )
}

/**
 * 进度条：8dp 高、圆头、槽是浅色底。
 *
 * 以前是「黑框 + 直角实心块」，读起来像工程图；现在只留槽与填充，
 * 因为这条东西的频率是「每天看几眼」，它应该安静。
 */
@Composable
fun Bar(ratio: Double, color: Color, modifier: Modifier = Modifier) {
    // 记下一笔账之后进度条是「跳」过去的，眼睛跟不上；补 260ms 过渡，
    // 用户才看得出「这一笔把它推到了哪」。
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
            .height(8.dp)
            .background(Palette.Sunken, androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(animatedRatio)
                .height(8.dp)
                .background(animatedColor, androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
        )
    }
}

/** 关键指标格：等宽数字，一眼能比。 */
@Composable
fun Metric(
    label: String,
    value: String,
    emphasize: Color = Palette.Ink,
    hint: String = "",
    modifier: Modifier = Modifier
) {
    Column(modifier) {
        Text(label, style = LabelStyle, color = Palette.Muted)
        Spacer(Modifier.height(4.dp))
        Text(value, style = MoneySmall, color = emphasize, maxLines = 1)
        if (hint.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(hint, style = LabelStyle, color = Palette.Muted)
        }
    }
}

/** 空状态：直接告诉用户下一步做什么。 */
@Composable
fun EmptyHint(title: String, body: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    BrutalCard {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(body, style = HintStyle, color = Palette.Muted)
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
    Column(verticalArrangement = Arrangement.spacedBy(Space.row)) {
        reasons.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(Space.row)) {
                for (r in row) {
                    ChoiceChip(r, current == r, Palette.Orange) { onPick(r) }
                }
            }
        }
    }
}

/**
 * 按钮按下反馈：缩到 96%、松手弹回（全应用同一套）。
 *
 * 目的不是好看，是「我这一下点到了」——触摸屏上没有物理反馈，
 * 按钮如果只换颜色，快速连点时用户根本不知道自己点中没点中。
 */
@Composable
private fun pressScale(interaction: MutableInteractionSource, enabled: Boolean, label: String): Float {
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.96f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessHigh),
        label = label
    )
    return scale
}

/**
 * 主按钮：**全应用唯一的实心墨块**。
 *
 * 一页里只能有一个「主要动作」，所以它不许描边、不许渐变——就是一块墨。
 */
@Composable
fun PrimaryButton(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    val scale = pressScale(interaction, enabled, "primaryPress")
    val bg by animateColorAsState(
        targetValue = if (enabled) Palette.Ink else Palette.Sunken,
        label = "primaryBg"
    )
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .background(bg, Radius.controlShape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled
            ) { onClick() }
            .padding(horizontal = 18.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (enabled) Palette.Card else Palette.Muted,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

/**
 * 次按钮：浅灰底、无边框。
 *
 * v0.16 及以前是「白底 + 2dp 黑框」，设置页一屏能出现五六个，
 * 每个都描黑边就成了栅格纸。改成浅底之后，它退到主按钮之后，
 * 但按下去仍有底色变化，不会「点了没反应」。
 */
@Composable
fun GhostButton(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    val scale = pressScale(interaction, enabled, "ghostPress")
    val bg by animateColorAsState(
        targetValue = if (enabled) Palette.Sunken else Palette.Sunken.copy(alpha = 0.45f),
        label = "ghostBg"
    )
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .background(bg, Radius.controlShape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled
            ) { onClick() }
            .padding(horizontal = 18.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (enabled) Palette.Ink else Palette.Muted,
            fontWeight = FontWeight.Medium,
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

/**
 * 危险按钮：红字 + 极淡红底，不描边、不填满。
 *
 * 破坏性操作需要「看得出来危险」，但不需要「整块红」——设置页底部一整张红框卡
 * 是上一版最刺眼的地方。红只留在文字与一层 10% 的底上。
 */
@Composable
fun DangerButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    val scale = pressScale(interaction, true, "dangerPress")
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .background(Palette.Red.copy(alpha = 0.10f), Radius.controlShape)
            .clickable(
                interactionSource = interaction,
                indication = null
            ) { onClick() }
            .padding(horizontal = 18.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = Palette.Red,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.bodyMedium
        )
    }
}
