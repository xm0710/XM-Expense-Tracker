package com.xm.expense.ui

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xm.expense.data.Prefs
import com.xm.expense.domain.ReminderPlan
import com.xm.expense.util.island.PromotedIsland

/**
 * 通知提醒（v0.16）：**总闸 + 三类各一个开关**。
 *
 * 三类卡片是：
 *  1. 收支回执——记完一笔，推金额与可花额度（[com.xm.expense.util.TransactionNotify]）；
 *  2. 待确认——捕获到支付时提醒去核对（[com.xm.expense.util.CaptureNotify]）；
 *  3. 每日核对——每天固定时刻，且真有未核记录才响（[com.xm.expense.util.CheckReminder]）。
 *
 * 演进：v0.14 及以前三类各挂各的开关，用户得在三张卡片里分别找；v0.15 收成一个总开关，
 * 但三类下面只剩「开 / 关」两个字，想「回执照推、每日核对比安静」时没别的办法，
 * 只能全关。v0.16 折中：总开关仍是**总闸**（关掉全静默、闹钟一并取消），
 * 三类各自一个真开关，`有效 = 总闸 && 本类`。总闸关着时三行开关变灰但不清零。
 *
 * 「通知捕获」是另一回事：那是**要不要读别人家的通知**，属于权限授权，
 * 不该和「要不要给自己发提醒」挤在一个开关里。它留在自动记账捕获分组。
 */
@Composable
fun NotifyPanel(state: AppState, onMessage: (String) -> Unit) {
    val context = LocalContext.current
    var showTimePicker by remember { mutableStateOf(false) }

    val permission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            state.applyNotifyEnabled(true)
            onMessage("已开启：三类通知都会推")
        } else {
            onMessage("通知权限被拒绝，提醒发不出来；可在系统设置里重新允许")
        }
    }

    // Android 16 的「提升通知」：没有它，岛卡片不会出现（普通通知还照常弹）。
    val promotedPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        onMessage(
            if (granted) "已允许提升通知，再点一次「岛自检」看岛"
            else "提升通知被拒：岛不会出现，可去系统设置 → 通知 → 提升通知里允许"
        )
    }

    fun turnOn() {
        val needsPermission = Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else {
            state.applyNotifyEnabled(true)
            onMessage("已开启：三类通知都会推")
        }
    }

    SettingsGroup(title = "通知提醒") {
        SettingToggleRow(
            title = "通知提醒",
            checked = state.notifyEnabled,
            onCheckedChange = { next ->
                when {
                    next && state.notifyEnabled -> onMessage("通知提醒已经开着")
                    next -> turnOn()
                    else -> {
                        state.applyNotifyEnabled(false)
                        onMessage("已关闭：三类通知全部静默，定时提醒也一并取消")
                    }
                }
            },
            desc = if (state.notifyEnabled) {
                val on = listOf(state.notifyTransaction, state.notifyCapture, state.notifyCheck).count { it }
                if (on == 3) "总闸开着 · 三类都在响" else "总闸开着 · 三类里有 $on 类在响"
            } else {
                "全部静默 · 打开后按各分开关恢复"
            }
        )

        DividerLine()
        Text(
            if (state.notifyEnabled) "三类各管各的，总开关是总闸" else "总闸关着：三类都静默，分开关只记选择",
            style = LabelStyle,
            color = Palette.Muted
        )
        Spacer(Modifier.height(10.dp))

        // v0.16：三行右侧的「开 / 关」换成了真开关。
        // 之前只是文字，用户想「回执照推、核对比安静」时只能把三类一起关。
        NotifyKindRow(
            title = "收支回执",
            desc = "记完一笔，推金额、余额与可花额度",
            checked = state.notifyTransaction,
            gateOn = state.notifyEnabled,
            accent = Palette.Ink,
            onCheckedChange = { next ->
                state.applyNotifyTransaction(next)
                onMessage(if (next) "收支回执已打开" else "收支回执已关闭，另外两类不受影响")
            }
        )
        Spacer(Modifier.height(8.dp))
        NotifyKindRow(
            title = "待确认",
            desc = if (state.prefs.captureEnabled) {
                "捕获到支付时，提醒去核对"
            } else {
                "捕获没开，暂时不会有这一类"
            },
            checked = state.notifyCapture,
            gateOn = state.notifyEnabled,
            // 捕获没开时这一类本来就不会响，开关保持可点（用户可以先备好），但用灰点提示
            accent = if (state.prefs.captureEnabled) Palette.Ink else Palette.Muted,
            onCheckedChange = { next ->
                state.applyNotifyCapture(next)
                onMessage(
                    when {
                        !next -> "待确认提醒已关闭，捕获本身不受影响"
                        !state.prefs.captureEnabled -> "待确认提醒已打开；捕获还关着，暂不会有这一类"
                        else -> "待确认提醒已打开"
                    }
                )
            }
        )
        Spacer(Modifier.height(8.dp))
        NotifyKindRow(
            title = "每日核对",
            desc = "每天 ${state.reminderLabel()}，有待核对记录才响",
            checked = state.notifyCheck,
            gateOn = state.notifyEnabled,
            accent = Palette.Ink,
            onCheckedChange = { next ->
                state.applyNotifyCheck(next)
                onMessage(
                    if (next) "每日核对已打开，每天 ${state.reminderLabel()} 生效"
                    else "每日核对已关闭，闹钟一并取消"
                )
            }
        )

        DividerLine()
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GhostButton(
                "改时间（${state.reminderLabel()}）",
                onClick = { showTimePicker = true },
                enabled = state.notifyEnabled && state.notifyCheck,
                modifier = Modifier.weight(1f)
            )
            GhostButton(
                "现在试一次",
                onClick = {
                    onMessage(
                        when {
                            !state.notifyEnabled -> "通知提醒关着，先打开总开关"
                            !state.notifyCheck -> "每日核对关着，先在下面把它打开"
                            state.remindNow() -> "已发出一条提醒，看看通知栏"
                            else -> "通知权限没开，系统会拦掉；先去系统设置允许通知"
                        }
                    )
                },
                enabled = state.notifyEnabled && state.notifyCheck,
                modifier = Modifier.weight(1f)
            )
        }

        // v0.15.1：把「能不能上岛」变成可点的自检。
        // v0.14 删掉实验台后，岛上不上得去只能靠猜；这里用与生产完全相同的一条路径发样本卡。
        DividerLine()
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GhostButton(
                "岛自检",
                onClick = {
                    val keys = state.islandSelfTest()
                    onMessage(
                        when {
                            keys < 0 -> "通知权限没开，先允许通知再自检"
                            keys == 0 -> "样本卡没发出去（无渠道或投递被拦），先点「现在试一次」确认通知通"
                            else -> "已发样本卡（$keys 个岛键，正常 8）：岛应显示 ${state.islandHoldSec} 秒。" +
                                "提升申请——" + state.islandPromoteNote() +
                                "；掐网闸门——" + state.islandGateNote()
                        }
                    )
                },
                enabled = state.notifyEnabled,
                modifier = Modifier.weight(1f)
            )
            GhostButton(
                if (state.needsPromotedPermission()) "授权提升通知" else "提升通知已就绪",
                onClick = {
                    if (Build.VERSION.SDK_INT >= 36) {
                        promotedPermission.launch(PromotedIsland.PERMISSION_PROMOTED)
                    } else {
                        onMessage("这台机器不是 Android 16，没有提升通道，直接点「岛自检」看岛")
                    }
                },
                enabled = state.needsPromotedPermission(),
                modifier = Modifier.weight(1f)
            )
        }

        // v0.19.0：撤掉「模板对照」三连按钮。
        // 反汇编参考 App 后已确认 leftTemplate 本来就是 1，v0.18 三个候选值真机上毫无变化，
        // 这不是旋钮；左区不显示图标的真因是图标类型（资源 Icon → 位图 Icon），已在投递层修掉。

        // v0.29.2：岛卡停留时长做成设置项。
        // 以前写死 20 秒，想换 15 或 30 就得改代码重新出包——这个档位本来就不该由开发者定。
        // 四档是「够看清」到「够读完」的常用区间；再长就会把状态栏当横幅用。
        DividerLine()
        Text("超级岛停留", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
            color = if (state.notifyEnabled) Palette.Ink else Palette.Muted)
        Text(
            if (state.notifyEnabled) {
                "岛卡到点自动收：系统侧到期 + 本机兜底，两处用同一个数"
            } else {
                "通知提醒关着，这里只记选择"
            },
            style = LabelStyle,
            color = Palette.Muted
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            PromotedIsland.HOLD_SEC_OPTIONS.forEach { sec ->
                ChoiceChip(
                    label = "${sec}s",
                    selected = state.islandHoldSec == sec,
                    color = Palette.Ink,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        state.applyIslandHold(sec)
                        onMessage(
                            "超级岛以后停留 ${sec} 秒；已经弹出的那张按原时长走，下一张生效"
                        )
                    }
                )
            }
        }
        Text(
            "当前：${state.islandHoldSec} 秒 · 默认 ${Prefs.DEFAULT_ISLAND_HOLD_SEC} 秒",
            style = LabelStyle,
            color = Palette.Muted
        )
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
                    if (state.notifyEnabled) "提醒时间改为 ${state.reminderLabel()}"
                    else "时间已设为 ${state.reminderLabel()}，通知提醒还关着"
                )
            }
        )
    }
}

/**
 * 三类卡片各占一行：小圆点表示「这一类现在会不会响」。
 *
 * 不用图标：三个图标会把这一块撑得很高，而且用户真正要看的是「开/关」这两个字。
 */
/**
 * 三类卡片各占一行：左边标题与说明，右边一个开关（v0.16 起是真开关）。
 *
 * 总闸关着时开关变灰但**不清零**：用户关总闸只是「现在别吵」，
 * 之前单独关掉的那一类不该被顺手改成开。
 */
@Composable
private fun NotifyKindRow(
    title: String,
    desc: String,
    checked: Boolean,
    gateOn: Boolean,
    accent: Color,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = if (gateOn) Palette.Ink else Palette.Muted
            )
            Text(
                desc,
                style = LabelStyle,
                color = if (gateOn) Palette.Muted else Palette.Muted.copy(alpha = 0.65f)
            )
        }
        Spacer(Modifier.size(10.dp))
        SettingSwitch(
            checked = checked && gateOn,
            onCheckedChange = { next -> if (gateOn) onCheckedChange(next) },
            modifier = Modifier.alpha(if (gateOn) 1f else 0.4f),
            accent = accent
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
                if (selected) Palette.Ink else Palette.Sunken,
                androidx.compose.foundation.shape.RoundedCornerShape(8.dp)
            )
            .clickable { onClick() }
            .padding(vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            style = LabelStyle,
            color = if (selected) Palette.Paper else Palette.Ink
        )
    }
}
