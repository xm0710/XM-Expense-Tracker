package com.xm.expense.ui

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.xm.expense.R
import com.xm.expense.ui.widget.DailyWidgetProvider

/**
 * 桌面小组件面板：只负责「把它放到桌面上」这一件事。
 *
 * 这里刻意写得比较「实」——能一键拉起放置就拉，桌面不支持就说清楚怎么手动加，
 * 不让用户在一堆条目里找半天。能不能放是系统桌面说了算，App 只能如实反馈。
 */
@Composable
fun WidgetPanel(state: AppState, onMessage: (String) -> Unit) {
    val context = LocalContext.current

    BrutalCard {
        Text("桌面小组件", style = LabelStyle, color = Palette.Muted)
        Spacer(Modifier.height(6.dp))
        Text(
            "2×2 小方块：一眼看到余额，下面一条进度显示还能自由支配多少，底部是吃饭底线。",
            style = MaterialTheme.typography.bodyMedium,
            color = Palette.Muted
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "余额压到吃饭底线以下时，数字和进度条一起转红。账本一变，组件跟着变。",
            style = LabelStyle,
            color = Palette.Muted
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                    if (ok) onMessage("按桌面提示点「添加」") else
                        onMessage(context.getString(R.string.widget_add_unsupported))
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "手动添加：长按桌面空白处 → 小组件 → 找到「XM记账 · 今日」。",
            style = LabelStyle,
            color = Palette.Muted
        )
    }
}
