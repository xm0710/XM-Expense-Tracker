package com.xm.expense.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xm.expense.domain.Capture
import com.xm.expense.domain.CaptureStatus
import com.xm.expense.domain.Money

/**
 * 待核对：捕获到的支付记录集中在这里。
 *
 * 为什么不放在首页：捕获是「待办」，不是「预算」。混在首页会让一屏待确认
 * 把三池顶下去，而用户打开首页 90% 是为了看还能花多少。
 * 单独一页 + 底部角标，既不打扰首页，也不会让待办藏起来。
 *
 * 这里对每条记录都能改：金额、日期、分类、刚需/弹性、备注、标签。
 * 通知里只有金额和商户，剩下全是人的判断——所以「确认」从来不是一键入账，
 * 而是打开弹窗把该补的补齐。
 */
@Composable
fun CapturesScreen(
    state: AppState,
    onOpenDrawer: () -> Unit,
    onConfirm: (Capture) -> Unit,
    onOpenSettings: () -> Unit,
    onMessage: (String) -> Unit,
    /** 点一笔导入待核对的账单时打开编辑弹窗；null = 不显示该区。 */
    onEditBill: ((com.xm.expense.domain.Bill) -> Unit)? = null
) {
    val pending = state.pendingCaptures
    val handled = state.captures.filter { it.status != CaptureStatus.PENDING }
        .sortedByDescending { it.capturedAt }
    var askIgnoreAll by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        TopBar(
            leading = { IconSquare(Icons.Outlined.Menu, "菜单", onOpenDrawer) },
            center = { Text("待核对", style = MaterialTheme.typography.titleMedium) },
            trailing = {
                if (pending.isNotEmpty()) {
                    Text(
                        "全忽略",
                        style = LabelStyle,
                        color = Palette.Muted,
                        modifier = Modifier
                            .clickable { askIgnoreAll = true }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // ---------- 待确认 ----------
            BrutalCard(borderColor = if (pending.isEmpty()) Palette.Line else Palette.Flex) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "待确认",
                        style = LabelStyle,
                        color = Palette.Muted,
                        modifier = Modifier.weight(1f)
                    )
                    Tag("${pending.size} 笔", if (pending.isEmpty()) Palette.Muted else Palette.Flex)
                }
                Spacer(Modifier.height(6.dp))
                if (pending.isEmpty()) {
                    Text(
                        "没有待核对的记录。开启通知捕获或无障碍后，微信支付/支付宝/云闪付的付款会先落到这里。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.Muted
                    )
                } else {
                    Text(
                        "捕获不等于记账。点「核对」会打开记账弹窗，金额、分类、刚需/弹性、标签都能改，" +
                            "保存后才真正入账。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.Muted
                    )
                    Spacer(Modifier.height(6.dp))
                    pending.sortedByDescending { it.capturedAt }.forEach { c ->
                        CaptureRow(
                            c = c,
                            confirmLabel = "核对",
                            onConfirm = { onConfirm(c) },
                            onIgnore = {
                                state.ignoreCapture(c.id)
                                onMessage("已忽略这笔捕获")
                            }
                        )
                    }
                }
            }

            // ---------- 每日提醒 ----------
            // v0.16：这里看的是「每日核对这一类到底会不会响」——总闸与本类开关都得开
            val checkOn = state.notifyEnabled && state.notifyCheck
            BrutalCard(borderColor = if (checkOn) Palette.Base else Palette.Muted) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("每日核对提醒", style = LabelStyle, color = Palette.Muted, modifier = Modifier.weight(1f))
                    Tag(
                        if (checkOn) "每天 ${state.reminderLabel()}" else "通知已关",
                        if (checkOn) Palette.Base else Palette.Muted
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "到点只在真的有待核对记录时提醒，没有就不打扰。" +
                        "它和收支回执、待确认合在设置页「通知提醒」里，总开关管全部，三类各有自己的开关。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GhostButton("去设置", onOpenSettings, modifier = Modifier.weight(1f))
                    if (checkOn) {
                        GhostButton(
                            "现在提醒一次",
                            onClick = {
                                val count = pending.size
                                onMessage(
                                    if (state.remindNow()) "已发提醒（$count 笔待核对）"
                                    else "通知权限没开，系统会拦掉提醒"
                                )
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // ---------- 已处理 ----------
            if (handled.isNotEmpty()) {
                BrutalCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "已处理",
                            style = LabelStyle,
                            color = Palette.Muted,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "清空记录",
                            style = LabelStyle,
                            color = Palette.Muted,
                            modifier = Modifier
                                .clickable {
                                    state.clearCaptures()
                                    onMessage("已清空捕获记录")
                                }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "这些记录已经处理完，只留作对照。删掉不影响已经入账的账单。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.Muted
                    )
                    Spacer(Modifier.height(4.dp))
                    handled.take(30).forEach { c ->
                        CaptureHistoryRow(c = c, onDelete = { state.deleteCapture(c.id) })
                    }
                    if (handled.size > 30) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "只显示最近 30 条，共 ${handled.size} 条。",
                            style = LabelStyle,
                            color = Palette.Muted
                        )
                    }
                }
            }

            // ---------- 导入待核对 ----------
            // 导入时解析器没认出来的账单（落「其他」）挂这个标签进来。
            // 它们已经入账、已经占池——这里只是提醒「这笔是我猜的，你来定案」。
            val toVerify = state.billsToVerify()
            if (toVerify.isNotEmpty() && onEditBill != null) {
                BrutalCard(borderColor = Palette.Orange) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "导入待核对",
                            style = LabelStyle,
                            color = Palette.Orange,
                            modifier = Modifier.weight(1f)
                        )
                        Tag("${toVerify.size} 笔", Palette.Orange)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "这些账单导入时没认出分类，先归了「其他」。点一笔改分类，改完标记自动摘掉。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.Muted
                    )
                    Spacer(Modifier.height(4.dp))
                    toVerify.take(30).forEach { b ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onEditBill(b) }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(b.note.ifBlank { "备注为空" }, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "${b.date} · 当前归「其他」",
                                    style = LabelStyle, color = Palette.Muted
                                )
                            }
                            Text(Money.formatYuan(b.amountCents), style = MoneySmall)
                        }
                    }
                    if (toVerify.size > 30) {
                        Text("只显示最近 30 笔", style = LabelStyle, color = Palette.Muted)
                    }
                }
            }

            // ---------- 隐私边界 ----------
            BrutalCard(borderColor = Palette.Muted) {
                Text("这些记录是怎么来的", style = LabelStyle, color = Palette.Muted)
                Spacer(Modifier.height(6.dp))
                Text(
                    "只认微信支付、支付宝、云闪付三个来源；只保存金额、商户、时间，不保存通知全文。" +
                        "全部在本机，不联网、不上传。要关掉捕获，去设置页把开关关掉即可。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted
                )
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    if (askIgnoreAll) {
        ConfirmDialog(
            title = "忽略全部待核对？",
            body = "这 ${pending.size} 笔捕获会被标记为已忽略，不会入账。" +
                "如果其中有真实消费，之后就得手动补记。",
            confirmLabel = "全部忽略",
            onConfirm = {
                pending.forEach { state.ignoreCapture(it.id) }
                onMessage("已忽略 ${pending.size} 笔")
            },
            onDismiss = { askIgnoreAll = false }
        )
    }
}

/** 已处理的一条：只读，带一个删除出口。 */
@Composable
private fun CaptureHistoryRow(c: Capture, onDelete: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(c.source, style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.width(6.dp))
                Tag(
                    if (c.status == CaptureStatus.ACCEPTED) "已入账" else "已忽略",
                    if (c.status == CaptureStatus.ACCEPTED) Palette.Base else Palette.Muted
                )
            }
            Text(
                listOf(c.merchant.ifBlank { "未识别商户" }, c.date).joinToString(" · "),
                style = LabelStyle,
                color = Palette.Muted
            )
        }
        Text(Money.formatYuan(c.amountCents), style = MoneySmall)
        Spacer(Modifier.width(8.dp))
        Text(
            "删",
            style = LabelStyle,
            color = Palette.Muted,
            modifier = Modifier
                .clickable { onDelete() }
                .padding(horizontal = 6.dp, vertical = 4.dp)
        )
    }
}
