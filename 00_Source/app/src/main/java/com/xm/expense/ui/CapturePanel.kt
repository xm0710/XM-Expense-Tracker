package com.xm.expense.ui

import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Arrangement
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
 * 自动记账捕获。
 *
 * v0.33 beta 起把无障碍读支付结果页作为主路径：通知监听只在页面信息不全或
 * 无障碍尚未读到时提供占位，不能决定无障碍是否工作。无障碍权限面更大，
 * 因此仍单独授权、单独开关，默认关闭。
 */
@Composable
fun CapturePanel(state: AppState, onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val granted = state.captureGranted
    val a11yOn = state.a11yGranted && state.prefs.a11yEnabled
    var shizukuGranted by remember { mutableStateOf<Boolean?>(null) }
    var pendingA11yEnable by remember { mutableStateOf(false) }
    var pendingNotificationEnable by remember { mutableStateOf(false) }

    LaunchedEffect(state.a11yGranted) {
        if (pendingA11yEnable && state.a11yGranted) {
            pendingA11yEnable = false
            state.setA11yEnabled(true)
            onMessage("无障碍授权成功，已开启读支付结果页")
        }
    }

    LaunchedEffect(state.captureGranted) {
        if (pendingNotificationEnable && state.captureGranted) {
            pendingNotificationEnable = false
            state.setCaptureEnabled(true)
            onMessage("通知使用权授权成功，已开启占位捕获")
        }
    }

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

    fun openNotificationSettings() {
        pendingNotificationEnable = true
        runCatching { context.startActivity(NotificationAccess.settingsIntent()) }
            .onFailure {
                pendingNotificationEnable = false
                onMessage("打不开系统设置，请手动到「通知使用权」里开启")
            }
    }

    fun toggleCapture(next: Boolean) {
        if (next && !granted) {
            openNotificationSettings()
            onMessage("请在系统设置中允许通知使用权，返回后会自动开启捕获")
            return
        }
        state.setCaptureEnabled(next)
        onMessage(if (next) "已开启通知占位捕获" else "已关闭通知捕获")
    }

    SettingsGroup(title = "自动记账捕获", borderColor = if (granted || a11yOn) Palette.Line else Palette.Flex) {
        FoldSection(
            title = "无障碍捕获（主路径）",
            hint = if (a11yOn) "已开" else "需授权",
            startOpen = true
        ) {
            Text(
                when {
                    !state.a11yGranted -> "无障碍服务：未启用"
                    state.prefs.a11yEnabled -> "无障碍服务：已启用 · 支付结果页读取已开"
                    else -> "无障碍服务：已启用 · 读取已关"
                },
                style = LabelStyle,
                color = if (a11yOn) Palette.Base else Palette.Muted
            )
            Text(
                "开启后，无论通知捕获是否成功，都会直接读取微信、支付宝、云闪付的支付结果页和账单详情。\n" +
                    "通知只在页面信息不全时作为占位补充；范围在系统配置里定死，其他应用的事件不会发过来。" +
                    "服务只读文字，不点击、不输入，看到的内容不保存，只留金额、商户和时间，结果同样只进「待确认」。",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted
            )
            SettingToggleRow(
                title = "直接读支付结果页",
                checked = state.prefs.a11yEnabled,
                onCheckedChange = { next ->
                    if (next && !state.a11yGranted) {
                        pendingA11yEnable = true
                        runCatching { context.startActivity(A11yAccess.settingsIntent()) }
                            .onFailure {
                                pendingA11yEnable = false
                                onMessage("打不开系统设置，请手动到「无障碍」里启用 XM记账")
                            }
                        onMessage("请在系统无障碍中启用 XM记账，返回后会自动开启读取")
                    } else {
                        state.setA11yEnabled(next)
                        onMessage(if (next) "已开启无障碍主路径捕获" else "已关闭无障碍捕获")
                    }
                }
            )
            if (!state.a11yGranted) {
                PrimaryButton(
                    "去无障碍设置启用",
                    onClick = {
                        pendingA11yEnable = true
                        runCatching { context.startActivity(A11yAccess.settingsIntent()) }
                            .onFailure {
                                pendingA11yEnable = false
                                onMessage("打不开系统设置，请手动到「无障碍」里启用 XM记账")
                            }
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

        DividerLine()

        FoldSection(
            title = "通知捕获（占位补充）",
            hint = if (granted) "已授权" else "未授权"
        ) {
            SettingToggleRow(
                title = "支付通知占位",
                checked = state.prefs.captureEnabled,
                onCheckedChange = { toggleCapture(it) },
                desc = if (granted) "通知使用权：已授予" else "通知使用权：未授予"
            )

            if (!granted) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton(
                        "去授权",
                        onClick = { openNotificationSettings() },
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
                Text(
                    "也可以在 Shizuku 里一键授权（没装 Shizuku 就用上面的系统设置）。",
                    style = LabelStyle,
                    color = Palette.Muted
                )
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
    }

    // ---------- 隐私边界说明（不进折叠：这是隐私承诺，要一直看得见） ----------
    Spacer(Modifier.height(6.dp))
    Text(
        "只解析微信支付、支付宝、云闪付；只存金额、商户、时间；不联网、不上传。",
        style = LabelStyle,
        color = Palette.Muted,
        modifier = Modifier.fillMaxWidth()
    )
}
