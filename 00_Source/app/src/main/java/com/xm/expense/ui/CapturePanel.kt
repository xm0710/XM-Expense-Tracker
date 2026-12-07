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
 * 通知记账面板：权限状态 + 授权入口 + 捕获开关。
 *
 * 三条原则写在界面上，因为读通知这件事必须让用户清楚边界：
 *  只解析微信支付 / 支付宝 / 云闪付；只存金额、商户、时间；不联网、不上传。
 */
@Composable
fun CapturePanel(state: AppState, onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val granted = state.captureGranted
    var shizukuGranted by remember { mutableStateOf<Boolean?>(null) }

    // Shizuku 授权结果回调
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

    BrutalCard(borderColor = if (granted) Palette.Line else Palette.Flex) {
        Text("通知记账", style = LabelStyle, color = Palette.Muted)
        Spacer(Modifier.height(6.dp))
        Text(
            if (granted) "通知使用权：已授予" else "通知使用权：未授予",
            style = MoneySmall,
            color = if (granted) Palette.Base else Palette.Flex
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "开启后，微信支付、支付宝、云闪付的消费通知会被捕获成「待确认」记录，" +
                "你确认后才入账。\n" +
                "只解析这三个来源；只保存金额、商户、时间；不保存通知全文，不联网、不上传。" +
                "不申请无障碍权限——读通知用系统专门的通知使用权就够了。",
            style = MaterialTheme.typography.bodyMedium,
            color = Palette.Muted
        )

        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChoiceChip("捕获：开", state.prefs.captureEnabled, Palette.Ink) {
                if (!granted) {
                    onMessage("先授予通知使用权")
                } else {
                    state.setCaptureEnabled(true)
                    onMessage("已开启通知捕获")
                }
            }
            ChoiceChip("捕获：关", !state.prefs.captureEnabled, Palette.Muted) {
                state.setCaptureEnabled(false)
                onMessage("已关闭通知捕获")
            }
        }

        Spacer(Modifier.height(10.dp))
        if (!granted) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(
                    "去系统设置授权",
                    onClick = {
                        runCatching { context.startActivity(NotificationAccess.settingsIntent()) }
                            .onFailure { onMessage("打不开系统设置，请手动到「通知使用权」里开启") }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                GhostButton(
                    "用 Shizuku 一键授权",
                    onClick = { grantByShizuku() },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "Shizuku 只是替你省掉手动勾选这一步；没装 Shizuku 也能用上面的系统设置授权。" +
                        "也可以在 Shizuku 终端里执行：${NotificationAccess.grantCommand()}",
                    style = LabelStyle,
                    color = Palette.Muted
                )
            }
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

        if (state.captures.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            GhostButton(
                "清空捕获记录（${state.captures.size} 条）",
                onClick = {
                    state.clearCaptures()
                    onMessage("已清空捕获记录")
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    // ---------- 无障碍捕获（可选，默认关） ----------
    //
    // 单独一张卡、单独一个开关：无障碍能看到整屏文字，能力比通知使用权大得多，
    // 不能因为用户开了通知就顺带打开。要开，得他自己再点一次。
    val a11yOn = state.a11yGranted && state.prefs.a11yEnabled
    BrutalCard {
        Text("无障碍捕获（可选）", style = LabelStyle, color = Palette.Muted)
        Spacer(Modifier.height(6.dp))
        Text(
            when {
                !state.a11yGranted -> "无障碍服务：未启用"
                state.prefs.a11yEnabled -> "无障碍服务：已启用 · 捕获已开"
                else -> "无障碍服务：已启用 · 捕获已关"
            },
            style = MoneySmall,
            color = if (a11yOn) Palette.Base else Palette.Muted
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "补的是「把微信/支付宝的支付通知关了」这种情况：直接看支付成功那一屏，读出金额和商户。\n" +
                "只在微信支付、支付宝、云闪付里工作，而且这个范围是在系统配置里定死的——" +
                "别的应用的事件系统根本不会发过来。\n" +
                "只读文字，不点击、不输入、不代替你操作；看到的内容不保存、不上传，只留金额、商户和时间。" +
                "捕获结果同样只进「待确认」，不会自动入账。\n" +
                "不需要它就别开：通知捕获已经够用时，这一项可以一直关着。",
            style = MaterialTheme.typography.bodyMedium,
            color = Palette.Muted
        )

        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChoiceChip("读支付页：开", state.prefs.a11yEnabled, Palette.Ink) {
                if (!state.a11yGranted) {
                    onMessage("先在系统无障碍里启用 XM记账 的服务")
                } else {
                    state.setA11yEnabled(true)
                    onMessage("已开启无障碍捕获")
                }
            }
            ChoiceChip("关", !state.prefs.a11yEnabled, Palette.Muted) {
                state.setA11yEnabled(false)
                onMessage("已关闭无障碍捕获")
            }
        }

        Spacer(Modifier.height(10.dp))
        if (!state.a11yGranted) {
            PrimaryButton(
                "去无障碍设置启用",
                onClick = {
                    runCatching { context.startActivity(A11yAccess.settingsIntent()) }
                        .onFailure { onMessage("打不开系统设置，请手动到「无障碍」里启用 XM记账") }
                },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "路径：设置 → 无障碍 → 已下载的服务 → XM记账 · 支付页读取。\n" +
                    "部分手机会把它归到「已安装的应用」或「无障碍 → 更多」里。",
                style = LabelStyle,
                color = Palette.Muted
            )
        } else {
            GhostButton(
                "重新检查权限",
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
