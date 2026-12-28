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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.xm.expense.data.Prefs
import com.xm.expense.domain.ReminderPlan
import com.xm.expense.util.AppPermissions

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
    val lifecycleOwner = LocalLifecycleOwner.current
    var showTimePicker by remember { mutableStateOf(false) }
    var systemAllowed by remember { mutableStateOf(AppPermissions.canPostNotifications(context)) }
    // 从系统设置返回后要续接的开关：main=总闸，check=每日核对。
    var pendingEnable by remember { mutableStateOf<String?>(null) }

    fun applyEnabled(target: String) {
        when (target) {
            "check" -> {
                if (!state.notifyEnabled) state.applyNotifyEnabled(true)
                state.applyNotifyCheck(true)
                onMessage("每日核对已打开，每天 ${state.reminderLabel()} 生效")
            }
            else -> {
                state.applyNotifyEnabled(true)
                onMessage("已开启：待核对和每日提醒会按设置推送")
            }
        }
    }

    val permission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        systemAllowed = granted || AppPermissions.canPostNotifications(context)
        val target = pendingEnable
        if (systemAllowed && target != null) {
            pendingEnable = null
            applyEnabled(target)
        } else if (!granted) {
            pendingEnable = null
            onMessage("通知权限被拒绝，提醒发不出来；可点下方按钮进系统设置允许")
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event != Lifecycle.Event.ON_RESUME) return@LifecycleEventObserver
            systemAllowed = AppPermissions.canPostNotifications(context)
            val target = pendingEnable
            if (systemAllowed && target != null) {
                pendingEnable = null
                applyEnabled(target)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun requestOrOpenSettings(target: String) {
        pendingEnable = target
        val needsRuntimePermission = Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        if (needsRuntimePermission) {
            permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else {
            // 运行时权限曾被永久拒绝，或通知总渠道被系统关闭：只能引导到设置页。
            context.startActivity(AppPermissions.notificationSettingsIntent(context))
            onMessage("请在系统设置中允许通知，返回后会自动继续开启")
        }
    }

    fun turnOn() {
        if (systemAllowed) applyEnabled("main") else requestOrOpenSettings("main")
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
                        onMessage("已关闭：待核对和每日提醒静默，定时提醒一并取消；应用内记账提示不受影响")
                    }
                }
            },
            desc = if (state.notifyEnabled) {
                val on = listOf(state.notifyCapture, state.notifyCheck).count { it }
                if (on == 2) "总闸开着 · 待确认和每日提醒都会工作" else "总闸开着 · 两个提醒里有 $on 个开启"
            } else {
                "系统提醒静默 · 应用内记账提示仍可单独使用"
            }
        )

        DividerLine()
        Text(
            if (state.notifyEnabled) "待确认和每日提醒各管各的；记账成功提示只在应用内显示"
            else "系统提醒已关闭；应用内记账提示不受总闸影响",
            style = LabelStyle,
            color = Palette.Muted
        )
        Spacer(Modifier.height(10.dp))

        // v0.16：三行右侧的「开 / 关」换成了真开关。
        // 之前只是文字，用户想「回执照推、核对比安静」时只能把三类一起关。
        NotifyKindRow(
            title = "记账成功提示",
            desc = "手动记账、确认入账或保存修改后，在应用内轻提示",
            checked = state.notifyTransaction,
            gateOn = true,
            accent = Palette.Ink,
            onCheckedChange = { next ->
                state.applyNotifyTransaction(next)
                onMessage(if (next) "记账成功提示已打开" else "记账成功提示已关闭，系统提醒不受影响")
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
                when {
                    !next -> {
                        state.applyNotifyCheck(false)
                        onMessage("每日核对已关闭，闹钟一并取消")
                    }
                    !systemAllowed -> requestOrOpenSettings("check")
                    else -> applyEnabled("check")
                }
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

        Spacer(Modifier.height(10.dp))
        GhostButton(
            "发一条通知测试",
            onClick = {
                systemAllowed = AppPermissions.canPostNotifications(context)
                val sent = systemAllowed && state.testCaptureNotification()
                onMessage(
                    if (sent) {
                        "测试通知已发出；这是普通高优先级通知，不代表已获得超级岛权益"
                    } else {
                        "通知没发出去：请先允许系统通知，并检查是否关闭了通知渠道"
                    }
                )
            },
            modifier = Modifier.fillMaxWidth()
        )

        if (!systemAllowed) {
            Spacer(Modifier.height(8.dp))
            PrimaryButton(
                "允许系统通知",
                onClick = { requestOrOpenSettings(pendingEnable ?: "main") },
                modifier = Modifier.fillMaxWidth()
            )
        }

        DividerLine()
        Text("展示方式", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        Text(
            "待核对通知使用系统普通高优先级提醒，并提供「查看」和「忽略本笔」。" +
                "上面的测试按钮只验证普通通知能否到达，不是超级岛能力检测。" +
                "是否进一步显示为小米焦点通知或超级岛，取决于系统版本、开发者认证、场景审核和白名单；" +
                "未获得官方能力时不会通过中断小米服务框架网络来强行上岛。",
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
