package com.xm.expense.ui

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xm.expense.R
import com.xm.expense.ui.widget.DailyWidgetProvider
import com.xm.expense.util.FocusNotification

/**
 * 桌面端：小组件 + 小米超级岛。
 *
 * 这里刻意写得比较「实」——把能做到什么、做不到什么直接摊在界面上：
 *  - 小组件是系统能力，能一键拉起放置确认（Android 8+ 桌面支持才行）；
 *  - 超级岛是澎湃 OS 的通知形态，只在小米/红米上出现，别的机型完全没影响。
 *
 * 不做「假装能适配所有机型」的承诺，用户也就不会在别的手机上找半天为什么没有。
 */
@Composable
fun WidgetPanel(state: AppState, onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val islandAvailable = remember { FocusNotification.isSupported(context) }
    val islandDetail = remember { FocusNotification.describe(context) }

    BrutalCard {
        Text("桌面小组件", style = LabelStyle, color = Palette.Muted)
        Spacer(Modifier.height(6.dp))
        Text(
            "每日视图：今日可用 + 刚需余额 + 弹性余额。账本一变组件就跟着变，不用手动刷新。",
            style = MaterialTheme.typography.bodyMedium,
            color = Palette.Muted
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "本周 / 本账期两个视图只留了位置，统计口径还没定，这一版不硬塞数字。",
            style = LabelStyle,
            color = Palette.Muted
        )
        Spacer(Modifier.height(10.dp))
        GhostButton(
            context.getString(R.string.widget_add_action),
            onClick = {
                val manager = AppWidgetManager.getInstance(context)
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || manager == null ||
                    !manager.isRequestPinAppWidgetSupported
                ) {
                    onMessage(context.getString(R.string.widget_add_unsupported))
                    return@GhostButton
                }
                val provider = ComponentName(context, DailyWidgetProvider::class.java)
                val ok = runCatching { manager.requestPinAppWidget(provider, null, null) }
                    .getOrDefault(false)
                if (ok) onMessage("按桌面的提示点「添加」") else
                    onMessage(context.getString(R.string.widget_add_unsupported))
            },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(6.dp))
        Text(
            context.getString(R.string.widget_add_body),
            style = LabelStyle,
            color = Palette.Muted
        )
    }

    BrutalCard(borderColor = if (islandAvailable) Palette.Flex else Palette.Line) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                context.getString(R.string.island_title),
                style = LabelStyle,
                color = Palette.Muted,
                modifier = Modifier.weight(1f)
            )
            Tag(if (islandAvailable) "可用" else "本机不支持", Palette.Muted)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            context.getString(R.string.island_body),
            style = MaterialTheme.typography.bodyMedium,
            color = Palette.Muted
        )
        Spacer(Modifier.height(8.dp))
        Text(islandDetail, style = LabelStyle, color = if (islandAvailable) Palette.Flex else Palette.Muted)
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .border(1.dp, Palette.Ink, RoundedCornerShape(2.dp))
                    .background(
                        if (state.islandEnabled) Palette.Ink else Palette.Card,
                        RoundedCornerShape(2.dp)
                    )
                    .padding(0.dp),
                contentAlignment = Alignment.Center
            ) {
                if (state.islandEnabled) Text("✓", style = LabelStyle, color = Palette.Paper)
            }
            Spacer(Modifier.width(2.dp))
            Text(
                "提醒时顺便上岛",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            GhostButton(
                if (state.islandEnabled) "关" else "开",
                onClick = {
                    state.applyIslandEnabled(!state.islandEnabled)
                    onMessage(if (state.islandEnabled) "已开启超级岛适配" else "已关闭，提醒仍会正常弹")
                }
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "开关只管「要不要上岛」。就算关掉、就算系统不认，每日核对提醒照样以普通通知弹出来。",
            style = LabelStyle,
            color = Palette.Muted
        )
    }
}
