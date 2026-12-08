package com.xm.expense.ui

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xm.expense.R
import com.xm.expense.ui.widget.DailyWidgetProvider
import com.xm.expense.util.ShizukuGrant
import com.xm.expense.util.island.IslandLab
import com.xm.expense.util.island.IslandStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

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
    val scope = rememberCoroutineScope()

    // 上岛链路状态：v0.13.1 只「检查」Shizuku 有没有授权，从没主动要过，
    // 用户开了开关也一直卡在未授权，界面上还看不出来。这里把状态摊开、把授权入口给出来。
    var islandState by remember { mutableStateOf(IslandStatus.read(context)) }
    var islandTesting by remember { mutableStateOf(false) }

    // 实验台：四条通道分别打一发，用排除法定位卡在哪一层
    val clipboard = LocalClipboardManager.current
    var labResult by remember { mutableStateOf("") }
    var labBusy by remember { mutableStateOf(false) }

    /** 实验台统一入口：放到 IO 上跑，结果留在卡片里可复制。 */
    fun runLab(label: String, block: (Context) -> String) {
        if (labBusy) return
        labBusy = true
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching { block(context) }.getOrElse { "$label 异常：${it.message}" }
            }
            labResult = "$label → $text"
            labBusy = false
        }
    }

    DisposableEffect(Unit) {
        val listener = Shizuku.OnRequestPermissionResultListener { code, result ->
            if (code == ShizukuGrant.REQUEST_CODE &&
                result == PackageManager.PERMISSION_GRANTED
            ) {
                islandState = IslandStatus.read(context)
            }
        }
        ShizukuGrant.addPermissionListener(listener)
        onDispose { ShizukuGrant.removePermissionListener(listener) }
    }

    val islandTag = when (islandState.level) {
        IslandStatus.Level.READY -> "可用"
        IslandStatus.Level.NEED_PERMISSION -> "待授权"
        IslandStatus.Level.NEED_SERVICE, IslandStatus.Level.NEED_INSTALL -> "缺 Shizuku"
        IslandStatus.Level.NOT_SUPPORTED -> "本机不支持"
    }

    BrutalCard {
        Text("桌面小组件", style = LabelStyle, color = Palette.Muted)
        Spacer(Modifier.height(6.dp))
        Text(
            "每日视图（2×2）：余额是主角，下面两行是安全底线和可自由支配。账本一变组件就跟着变，不用手动刷新。",
            style = MaterialTheme.typography.bodyMedium,
            color = Palette.Muted
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "余额低于底线时，数字、底线和右上角标签会一起变红，右上角改成「已触线」。",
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

    BrutalCard(borderColor = if (islandState.level == IslandStatus.Level.READY) Palette.Flex else Palette.Line) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                context.getString(R.string.island_title),
                style = LabelStyle,
                color = Palette.Muted,
                modifier = Modifier.weight(1f)
            )
            Tag(islandTag, Palette.Muted)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            context.getString(R.string.island_body),
            style = MaterialTheme.typography.bodyMedium,
            color = Palette.Muted
        )
        Spacer(Modifier.height(8.dp))
        Text(
            islandState.title,
            style = LabelStyle,
            color = if (islandState.level == IslandStatus.Level.READY) Palette.Flex else Palette.Ink
        )
        Spacer(Modifier.height(2.dp))
        Text(islandState.detail, style = LabelStyle, color = Palette.Muted)

        if (islandState.canRequest) {
            Spacer(Modifier.height(8.dp))
            GhostButton("授予 Shizuku 权限", onClick = {
                ShizukuGrant.requestPermission()
                onMessage("请在 Shizuku 弹窗里点「允许」")
            })
        }
        Spacer(Modifier.height(8.dp))
        GhostButton(if (islandTesting) "自检中…" else "自检上岛链路", onClick = {
            if (islandTesting) return@GhostButton
            islandTesting = true
            scope.launch {
                val report = withContext(Dispatchers.IO) { IslandStatus.selfTest(context) }
                islandTesting = false
                islandState = IslandStatus.read(context)
                onMessage(report.replace("\n", " · "))
            }
        })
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

    BrutalCard(borderColor = Palette.Line) {
        Text("岛链路实验台（生产用媒体通道）", style = LabelStyle, color = Palette.Muted)
        Spacer(Modifier.height(6.dp))
        Text(
            "真机结论：焦点参数、官方实况、防聚合全部只当普通通知弹；唯一稳定出岛的是媒体通道。v0.13.12 新加三条：灵动复刻（extras 变了但仍不上岛）、灵动·前台服务（改成 FGS 通知）、媒体+superx（给能上岛的媒体卡换皮肤）。",
            style = MaterialTheme.typography.bodyMedium,
            color = Palette.Muted
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GhostButton("基线", onClick = { runLab("基线") { IslandLab.postStandard(it) } })
            GhostButton("焦点参数", onClick = { runLab("焦点") { IslandLab.postFocus(it) } })
            GhostButton("媒体", onClick = { runLab("媒体") { IslandLab.postMedia(it) } })
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GhostButton("焦点·完整", onClick = { runLab("焦点完整") { IslandLab.postFocusFull(it) } })
            GhostButton("焦点·退后台", onClick = { runLab("焦点退后台") { IslandLab.postFocusFullRetreat(it) } })
            GhostButton("媒体·退后台", onClick = { runLab("媒体退后台") { IslandLab.postMediaRetreat(it) } })
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GhostButton("灵动复刻", onClick = { runLab("灵动复刻") { IslandLab.postSuperx(it) } })
            GhostButton("授权提升通知", onClick = { runLab("授权提升通知") { IslandLab.requestPromoted(it) } })
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GhostButton("灵动·前台服务", onClick = { runLab("灵动前台服务") { IslandLab.postSuperxService(it) } })
            GhostButton("媒体+superx", onClick = { runLab("媒体叠加") { IslandLab.postMediaSuperx(it) } })
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GhostButton("防聚合", onClick = { runLab("防聚合") { IslandLab.postGrouped(it) } })
            GhostButton("官方实况 16+", onClick = { runLab("官方实况") { IslandLab.postPromoted(it) } })
            GhostButton("抓 extras", onClick = { runLab("抓extras") { IslandLab.dumpExtras(it) } })
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GhostButton("系统判定", onClick = { runLab("系统判定") { IslandLab.systemVerdict(it) } })
            GhostButton("复制结果", onClick = {
                if (labResult.isNotBlank()) {
                    clipboard.setText(AnnotatedString(labResult))
                    onMessage("已复制，发我就行")
                } else onMessage("先跑一条再看")
            })
        }
        if (labResult.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(labResult, style = LabelStyle, color = Palette.Ink)
        }
    }
}
