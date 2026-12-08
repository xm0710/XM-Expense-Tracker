package com.xm.expense.ui

import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.xm.expense.util.A11yAccess
import com.xm.expense.util.NotificationAccess
import com.xm.expense.util.ShizukuGrant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

/**
 * 自动记账捕获（v0.14 重排）。
 *
 * 三层信息，按「我现在要做什么」排：
 *  1. 开关 —— 开/关这件事只有一次，放在最上面；
 *  2. 权限状态 —— 「已授予 / 未授予」贴着开关，不给用户猜；
 *  3. 重活 —— 授权入口、清空记录，放在状态下面。
 *
 * 无障碍是可选能力，而且能看到整屏文字，所以单独折叠、默认收起：
 * 不能因为用户开了通知捕获就顺带把它也打开。
 */
@Composable
fun CapturePanel(state: AppState, onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val granted = state.captureGranted
    val a11yOn = state.a11yGranted && state.prefs.a11yEnabled
    var shizukuGranted by remember { mutableStateOf<Boolean?>(null) }

    DisposableEffect(Unit) {
        val listener = Shizuku.OnRequestPermissionResultListener { code, result ->
            if (code == ShizukuGrant.REQUEST_CODE) {
                shizukuGranted = result == PackageManager.PERMISSION_GRANTED
            }
        }
        ShizukuGrant.addPermissionListener(listener)
        onDispose { ShizukuGrant.removePermissionListener(listener) }
    }

    LaunchedEffect(shizukuGranted) {
        if (shizukuGranted != true) return@LaunchedEffect
        val ok = withContext(Dispatchers.IO) { ShizukuGrant.grantNotificationAccess() }
        state.refresh()
        onMessage(
            if (ok && state.captureGranted) "已通过 Shizuku 授予通知使用权"
            else "Shizuku 没能授权成功，请手动去系统设置里勾选"
        )
        shizukuGranted = null
    }

    fun grantByShizuku() {
        when {
            !ShizukuGrant.isAvailable() ->
                onMessage("没检测到正在运行的 Shizuku")
            !ShizukuGrant.hasPermission() -> {
                ShizukuGrant.requestPermission()
                onMessage("请在 Shizuku 弹窗里点允许")
            }
            else -> scope.launch {
                val ok = withContext(Dispatchers.IO) { ShizukuGrant.grantNotificationAccess() }
                state.refresh()
                onMessage(
                    if (ok && state.captureGranted) "已通过 Shizuku 授予通知使用权"
                    else "Shizuku 没能授权成功，请手动去系统设置里勾选"
                )
            }
        }
    }

    fun toggleCapture(next: Boolean) {
        if (next && !granted) {
            onMessage("先授予通知使用权，再开捕获")
            return
        }
        state.setCaptureEnabled(next)
        onMessage(if (next) "已开启通知捕获" else "已关闭通知捕获")
    }

    SettingsGroup(title = "自动记账捕获", borderColor = if (granted) Palette.Line else Palette.Flex) {
        SettingToggleRow(
            title = "通知捕获",
            checked = state.prefs.captureEnabled,
            onCheckedChange = { toggleCapture(it) },
            desc = if (granted) "通知使用权：已授予" else "通知使用权：未授予"
        )

        Spacer(Modifier.height(10.dp))
        if (!granted) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(
                    "去授权",
                    onClick = {
                        runCatching { context.startActivity(NotificationAccess.settingsIntent()) }
                            .onFailure { onMessage("打不开系统设置，请手动到「通知使用权」里开启") }
                    },
                    modifier = Modifier.weight(1f)
                )
                GhostButton(
                    "重新检查",
                    onClick = {
                        state.refresh()
                        onMessage(if (state.captureGranted) "权限正常" else "还没授权")
                    },
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "也可以在 Shizuku 里一键授权（没装 Shizuku 就用上面的系统设置）。",
                style = LabelStyle,
                color = Palette.Muted
            )
            Spacer(Modifier.height(4.dp))
            GhostButton(
                "用 Shizuku 一键授权",
                onClick = { grantByShizuku() },
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            GhostButton(
                "重新检查权限",
                onClick = {
                    state.refresh()
                    onMessage(if (state.captureGranted) "权限正常" else "权限被收回了")
                },
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(Modifier.height(10.dp))
        GhostButton(
            "清空捕获记录（${state.captures.size}）",
            onClick = {
                state.clearCaptures()
                onMessage("已清空捕获记录")
            },
            enabled = state.captures.isNotEmpty(),
            modifier = Modifier.fillMaxWidth()
        )

        DividerLine()

        FoldSection(
            title = "无障碍捕获",
            hint = if (a11yOn) "已开" else "可选"
        ) {
            Text(
                when {
                    !state.a11yGranted -> "无障碍服务：未启用"
                    state.prefs.a11yEnabled -> "无障碍服务：已启用 · 捕获已开"
                    else -> "无障碍服务：已启用 · 捕获已关"
                },
                style = LabelStyle,
                color = if (a11yOn) Palette.Base else Palette.Muted
            )
            Text(
                "只在通知捕获失效时用它兜底：直接读微信支付、支付宝、云闪付的支付结果页。\n" +
                    "范围在系统配置里定死，其他应用的事件不会发过来；只读文字，不点击、不输入，" +
                    "看到的内容不保存，只留金额、商户和时间。捕获结果同样只进「待确认」。",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted
            )
            SettingToggleRow(
                title = "读支付结果页",
                checked = state.prefs.a11yEnabled,
                onCheckedChange = { next ->
                    if (next && !state.a11yGranted) {
                        onMessage("先在系统无障碍里启用 XM记账 的服务")
                    } else {
                        state.setA11yEnabled(next)
                        onMessage(if (next) "已开启无障碍捕获" else "已关闭无障碍捕获")
                    }
                }
            )
            if (!state.a11yGranted) {
                PrimaryButton(
                    "去无障碍设置启用",
                    onClick = {
                        runCatching { context.startActivity(A11yAccess.settingsIntent()) }
                            .onFailure { onMessage("打不开系统设置，请手动到「无障碍」里启用 XM记账") }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                GhostButton(
                    "检查无障碍权限",
                    onClick = {
                        state.refresh()
                        onMessage(
                            if (state.a11yGranted) "无障碍服务正常"
                            else "无障碍服务被关掉了，需要重新启用"
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    // ---------- 通知捕获的边界说明（不进折叠：这是隐私承诺，要一直看得见） ----------
    Spacer(Modifier.height(6.dp))
    Text(
        "只解析微信支付、支付宝、云闪付；只存金额、商户、时间；不联网、不上传。",
        style = LabelStyle,
        color = Palette.Muted,
        modifier = Modifier.fillMaxWidth()
    )
}
