package com.xm.expense.ui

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * 「主题」面板（v0.27）。
 *
 * 两个独立的选择器，**不是一组配色开关**：
 *  - APP 主题：界面本身；
 *  - 小部件主题：桌面那张卡。
 *
 * 为什么拆开：桌面想配壁纸、App 想配眼睛，是两个互不相关的诉求。
 * 绑成一个开关，就变成「要么都亮要么都暗」，怎么选都别扭。
 *
 * 预览画的是**真东西**：每个小方片用的就是那套主题自己的 paper/card/accent，
 * 不是随手画的色块。所以选之前看到的就是选之后的样子，
 * 点下去不会「和想象的不一样」。
 */
@Composable
fun ThemePanel(state: AppState, onMessage: (String) -> Unit) {
    SettingsGroup(title = "主题") {
        Text(
            "左边这块是界面，下面那块是桌面。两处分开选，配壁纸和配眼睛可以各来各的。",
            style = MaterialTheme.typography.bodyMedium,
            color = Palette.Muted
        )

        Spacer(Modifier.height(14.dp))

        // ---------- APP 主题 ----------
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "APP 主题",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            Text(state.appTheme.label, style = LabelStyle, color = Palette.Accent)
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppTheme.entries.forEach { theme ->
                AppThemeChip(
                    theme = theme,
                    selected = state.appTheme == theme,
                    modifier = Modifier.weight(1f)
                ) {
                    state.setAppTheme(theme)
                    onMessage("APP 主题已换成「${theme.label}」")
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(state.appTheme.desc, style = LabelStyle, color = Palette.Muted)

        Spacer(Modifier.height(14.dp))
        DividerLine()
        Spacer(Modifier.height(14.dp))

        // ---------- 小部件主题 ----------
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "小部件主题",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            Text(state.widgetTheme.label, style = LabelStyle, color = Palette.Accent)
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WidgetTheme.entries.forEach { theme ->
                WidgetThemeChip(
                    theme = theme,
                    selected = state.widgetTheme == theme,
                    modifier = Modifier.weight(1f)
                ) {
                    state.setWidgetTheme(theme)
                    onMessage("小部件主题已换成「${theme.label}」，桌面已刷新")
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            state.widgetTheme.desc + "。待还警示行与「+」按钮保持语义色，不随主题变。",
            style = LabelStyle,
            color = Palette.Muted
        )
    }
}

/**
 * APP 主题的小样：一块该主题的页面底色，上面压一张「卡片」，
 * 卡片里有两条字（主字 + 辅字）和一个强调色圆点。
 *
 * 尺寸刻意做小（56dp 宽）：五个并排要在一屏里同时看得到，
 * 少一个就变成「还得滑一下才知道有几种」。
 */
@Composable
private fun AppThemeChip(
    theme: AppTheme,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val t = theme.tone
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(t.paper, shape)
            .then(
                if (selected) Modifier.border(2.dp, t.accent, shape)
                else Modifier.border(1.dp, Palette.Line, shape)
            )
            .clickable(onClick = onClick)
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // 迷你卡片：底色上的白面，让「纸 / 卡」两层关系直接看得见
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(t.card)
                .padding(horizontal = 5.dp, vertical = 5.dp)
        ) {
            Column {
                Box(
                    Modifier
                        .fillMaxWidth(0.7f)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(t.ink)
                )
                Spacer(Modifier.height(4.dp))
                Box(
                    Modifier
                        .fillMaxWidth(0.45f)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(t.muted)
                )
                Spacer(Modifier.height(4.dp))
                Box(
                    Modifier
                        .fillMaxWidth(0.9f)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(t.sunken)
                )
            }
        }
        Spacer(Modifier.height(5.dp))
        // 强调色条：一眼把「这套是蓝的还是橙的」认出来
        Box(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(t.accent)
        )
        Spacer(Modifier.height(4.dp))
        Text(
            theme.label,
            style = LabelStyle,
            color = t.ink,
            maxLines = 1
        )
    }
}

/**
 * 小组件主题的小样：直接按桌面那张卡的版式缩着画——
 * 底色、描边、一个大数字、一条进度、一行辅字。
 *
 * 之所以不画成「一个色块」：小组件的辨识点在**版式**上，
 * 光给个方块色卡，选完到桌面上是另一回事。
 */
@Composable
private fun WidgetThemeChip(
    theme: WidgetTheme,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(theme.paper, shape)
            .then(
                if (selected) Modifier.border(2.dp, Palette.Accent, shape)
                else Modifier.border(1.dp, Palette.Line, shape)
            )
            .clickable(onClick = onClick)
            .padding(7.dp)
    ) {
        Box(
            Modifier
                .fillMaxWidth(0.55f)
                .height(7.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(theme.ink)
        )
        Spacer(Modifier.height(5.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(theme.track)
        ) {
            Box(
                Modifier
                    .fillMaxWidth(0.6f)
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(theme.stroke)
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(theme.label, style = LabelStyle, color = theme.ink, maxLines = 1)
    }
}
