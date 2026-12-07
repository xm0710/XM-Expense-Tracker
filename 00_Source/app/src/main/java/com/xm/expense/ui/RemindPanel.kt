package com.xm.expense.ui

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.xm.expense.domain.ReminderPlan

/**
 * 每日核对提醒的设置面板。
 *
 * 三个必须说清楚的点，都写在界面上：
 *  1. 只在真有「待核对」记录时提醒——否则用户会以为这是个准点报时器。
 *  2. 不需要精确闹钟权限，代价是可能晚几分钟。
 *  3. 通知权限（Android 13+）没给的话，提醒发不出来，开关会如实提示。
 */
@Composable
fun ReminderPanel(state: AppState, onMessage: (String) -> Unit) {
    val context = LocalContext.current
    var showTimePicker by remember { mutableStateOf(false) }

    // Android 13+ 要运行时通知权限；用户点了拒绝就明确告诉他提醒发不出来
    val permission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            state.setReminderEnabled(true)
            onMessage("已开启：每天 ${state.reminderLabel()} 提醒核对")
        } else {
            onMessage("通知权限被拒绝，提醒发不出来；可在系统设置里重新允许")
        }
    }

    fun turnOn() {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else {
            state.setReminderEnabled(true)
            onMessage("已开启：每天 ${state.reminderLabel()} 提醒核对")
        }
    }

    BrutalCard(borderColor = if (state.remindEnabled) Palette.Base else Palette.Line) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(
                "每日核对提醒",
                style = LabelStyle,
                color = Palette.Muted,
                modifier = Modifier.weight(1f)
            )
            Tag(
                if (state.remindEnabled) "每天 ${state.reminderLabel()}" else "已关闭",
                if (state.remindEnabled) Palette.Base else Palette.Muted
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "每天到点提醒你把捕获到的支付核对一遍。只有真的存在待核对记录时才提醒，" +
                "没有就完全不打扰。用的是普通闹钟，可能晚几分钟，但不需要额外的精确闹钟权限。",
            style = MaterialTheme.typography.bodyMedium,
            color = Palette.Muted
        )

        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChoiceChip("提醒：开", state.remindEnabled, Palette.Ink) {
                if (state.remindEnabled) onMessage("提醒已经开着") else turnOn()
            }
            ChoiceChip("提醒：关", !state.remindEnabled, Palette.Muted) {
                state.setReminderEnabled(false)
                onMessage("已关闭每日提醒")
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GhostButton("改时间", { showTimePicker = true }, modifier = Modifier.weight(1f))
            GhostButton(
                "现在试一次",
                onClick = {
                    onMessage(
                        if (state.remindNow()) "已发出一条提醒，看看通知栏"
                        else "通知权限没开，系统会拦掉；先去系统设置允许通知"
                    )
                },
                modifier = Modifier.weight(1f)
            )
        }

        if (!state.remindEnabled) {
            Spacer(Modifier.height(6.dp))
            Text(
                "默认关闭：装完就开始弹通知是不可接受的，得你自己点开。",
                style = LabelStyle,
                color = Palette.Muted
            )
        }
    }

    if (showTimePicker) {
        ReminderTimeDialog(
            hour = state.remindHour,
            minute = state.remindMinute,
            onDismiss = { showTimePicker = false },
            onPick = { h, m ->
                state.setReminderTime(h, m)
                showTimePicker = false
                onMessage(
                    if (state.remindEnabled) "提醒时间改为 ${state.reminderLabel()}"
                    else "时间已设为 ${state.reminderLabel()}，提醒还是关着的"
                )
            }
        )
    }
}

/**
 * 时间选择：小时 0-23 一屏排完，分钟只给 5 分钟档。
 *
 * 不引入 Material 的 TimePicker：那个弹窗又高又滑，而且样式和这套粗边框完全不搭。
 * 提醒这种东西精确到 5 分钟足够，给 60 个分钟格子反而难选。
 */
@Composable
private fun ReminderTimeDialog(
    hour: Int,
    minute: Int,
    onDismiss: () -> Unit,
    onPick: (Int, Int) -> Unit
) {
    var h by remember { mutableStateOf(ReminderPlan.sanitizeHour(hour)) }
    var m by remember { mutableStateOf(ReminderPlan.sanitizeMinute(minute) / 5 * 5) }

    DialogShell("每天几点提醒", onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "当前选择 ${ReminderPlan.label(h, m)}",
                style = MoneySmall
            )

            Text("小时", style = LabelStyle, color = Palette.Muted)
            (0..23).chunked(6).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    row.forEach { v ->
                        TimeCell(v == h, "%02d".format(v)) { h = v }
                    }
                }
            }

            Text("分钟", style = LabelStyle, color = Palette.Muted)
            (0..11).chunked(6).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    row.forEach { i ->
                        val v = i * 5
                        TimeCell(v == m, "%02d".format(v)) { m = v }
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
            PrimaryButton(
                "就用 ${ReminderPlan.label(h, m)}",
                onClick = { onPick(h, m) },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/** 小格子按钮：时间选择专用，比 ChoiceChip 更窄。 */
@Composable
private fun androidx.compose.foundation.layout.RowScope.TimeCell(
    selected: Boolean,
    label: String,
    onClick: () -> Unit
) {
    androidx.compose.foundation.layout.Box(
        modifier = Modifier
            .weight(1f)
            .padding(vertical = 1.dp)
            .background(
                if (selected) Palette.Ink else Palette.Card,
                androidx.compose.foundation.shape.RoundedCornerShape(2.dp)
            )
            .border(
                1.dp,
                Palette.Ink,
                androidx.compose.foundation.shape.RoundedCornerShape(2.dp)
            )
            .clickable { onClick() }
            .padding(vertical = 7.dp),
        contentAlignment = androidx.compose.ui.Alignment.Center
    ) {
        Text(
            label,
            style = LabelStyle,
            color = if (selected) Palette.Paper else Palette.Ink
        )
    }
}
