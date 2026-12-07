package com.xm.expense.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.xm.expense.domain.Money

/**
 * 「设置 · 关于」页。
 *
 * 这些内容原来全塞在抽屉里，一屏放不下、也说不清分组。现在抽屉只负责导航，
 * 设置项集中到这一页：从上到下按「我为什么打开设置」排——
 * 先看公告和版本，再调规则，最后才是导入导出这种重操作。
 *
 * 危险动作（清空）永远在最后一屏，且红框：手上滑着点错的人不该删掉账本。
 */
@Composable
fun SettingsPage(
    state: AppState,
    localVersion: String,
    localCode: Int,
    onBack: () -> Unit,
    onExportJson: () -> Unit,
    onExportCsv: () -> Unit,
    onImport: () -> Unit,
    onExportBugReport: () -> Unit,
    onClearAll: () -> Unit,
    onOpenDoc: (String) -> Unit,
    onUpdatePrompt: (com.xm.expense.domain.UpdateChecker.Release) -> Unit,
    onMessage: (String) -> Unit
) {
    val context = LocalContext.current

    Column(modifier = Modifier.fillMaxSize()) {
        TopBar(
            leading = { IconSquare(Icons.Outlined.ArrowBack, "返回", onBack) },
            center = { Text("设置 · 关于", style = MaterialTheme.typography.titleMedium) },
            trailing = { }
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // ---------- 关于 ----------
            BrutalCard {
                Text("XM记账", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(2.dp))
                Text("版本 $localVersion（$localCode）", style = LabelStyle, color = Palette.Muted)
                Spacer(Modifier.height(8.dp))
                Text(
                    "纯离线单机记账。没有账号、没有云同步，账本只在这台手机上；" +
                        "唯一联网的动作是检查更新，且只访问 GitHub 的版本号。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted
                )
            }

            // ---------- 公告与帮助 ----------
            val docs = state.documents
            if (docs.isNotEmpty()) {
                BrutalCard {
                    Text("公告与帮助", style = LabelStyle, color = Palette.Muted)
                    Spacer(Modifier.height(4.dp))
                    Column {
                        docs.forEachIndexed { i, d ->
                            DocRow(
                                title = d.title,
                                subtitle = if (d.versionTag.isBlank()) "" else d.versionTag,
                                unread = !d.isRead,
                                onClick = { onOpenDoc(d.id) }
                            )
                            if (i != docs.lastIndex) {
                                HorizontalDivider(
                                    thickness = 1.dp,
                                    color = Palette.Line.copy(alpha = 0.12f)
                                )
                            }
                        }
                    }
                }
            }

            // ---------- 保底吃饭线 ----------
            BrutalCard {
                Text("每日吃饭保底", style = LabelStyle, color = Palette.Muted)
                Spacer(Modifier.height(6.dp))
                Text(Money.formatYuan(state.prefs.floorDailyCents) + " / 天", style = MoneySmall)
                Spacer(Modifier.height(6.dp))
                Text(
                    "安全底线 = 剩余天数 × 本值。底线内的钱只有吃饭消费能自由消耗；" +
                        "换城市、涨价都能调，当前账期在账本页里改。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1500L, 2000L, 2500L, 3000L, 4000L).forEach { v ->
                        GhostButton(
                            Money.format(v),
                            onClick = { state.setFloorDaily(v) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // ---------- 保护吃饭底线 ----------
            BrutalCard(borderColor = if (state.protectFloorEnabled) Palette.Base else Palette.Muted) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "保护吃饭底线",
                        style = LabelStyle,
                        color = Palette.Muted,
                        modifier = Modifier.weight(1f)
                    )
                    Tag(
                        if (state.protectFloorEnabled) "已开启" else "已关闭",
                        if (state.protectFloorEnabled) Palette.Base else Palette.Muted
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "开启：非吃饭消费会把余额压到安全底线以下时，先弹风险提示、由你确认后才记；" +
                        "吃饭支出不受限制，可以消耗底线内的资金。\n" +
                        "关闭：全部消费不校验底线、无提醒，底线数字仅作展示参考。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChoiceChip("保护：开", state.protectFloorEnabled, Palette.Base) {
                        state.setProtectMealFloor(true)
                        onMessage("已开启底线保护")
                    }
                    ChoiceChip("保护：关", !state.protectFloorEnabled, Palette.Muted) {
                        state.setProtectMealFloor(false)
                        onMessage("已关闭底线保护，不再校验底线")
                    }
                }
            }

            // ---------- 预算提醒上岛 ----------
            BrutalCard(borderColor = if (state.budgetIslandEnabled) Palette.Flex else Palette.Muted) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "预算提醒上岛",
                        style = LabelStyle,
                        color = Palette.Muted,
                        modifier = Modifier.weight(1f)
                    )
                    Tag(
                        if (state.budgetIslandEnabled) "已开启" else "已关闭",
                        if (state.budgetIslandEnabled) Palette.Flex else Palette.Muted
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "开启后每笔收入、支出发生时推一次超级岛：展示收支类型、金额、当前安全底线与" +
                        "可自由支配额度；触线时额外标注风险。点击通知展开明细，无持续常驻告警。\n" +
                        "没有超级岛权限的机型自动降级为普通通知，记账校验逻辑不变。" +
                        "关闭则不推送，仅内部记录。本开关独立于上面的底线保护。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChoiceChip("上岛：开", state.budgetIslandEnabled, Palette.Flex) {
                        state.setBudgetIslandEnabled(true)
                        onMessage("已开启预算提醒上岛")
                    }
                    ChoiceChip("上岛：关", !state.budgetIslandEnabled, Palette.Muted) {
                        state.setBudgetIslandEnabled(false)
                        onMessage("已关闭上岛提醒，不再推送")
                    }
                }
            }

            // ---------- 通知记账 ----------
            CapturePanel(state = state, onMessage = onMessage)

            // ---------- 每日核对提醒 ----------
            ReminderPanel(state = state, onMessage = onMessage)

            // ---------- 桌面小组件 / 超级岛 ----------
            WidgetPanel(state = state, onMessage = onMessage)

            // ---------- 数据 ----------
            BrutalCard {
                Text("离线导出 / 导入", style = LabelStyle, color = Palette.Muted)
                Spacer(Modifier.height(6.dp))
                Text(
                    "本应用没有云同步，导出是唯一的数据携带方式。JSON 可用于备份，CSV 方便用表格看。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GhostButton("导出 JSON", onExportJson, modifier = Modifier.weight(1f))
                    GhostButton("导出 CSV", onExportCsv, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                GhostButton("导入账单（xlsx / csv / 压缩包）", onImport, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                Text(
                    "支持钱迹、微信支付、支付宝导出的账单。带密码的压缩包可以在导入时填密码。",
                    style = LabelStyle,
                    color = Palette.Muted
                )
            }

            // ---------- 故障报告 ----------
            BrutalCard {
                Text("故障报告", style = LabelStyle, color = Palette.Muted)
                Spacer(Modifier.height(6.dp))
                Text(
                    "App 打不开或者数据不对时，导出这份报告发给我，能直接定位问题。" +
                        "报告只含崩溃堆栈和设备信息，不含任何账本金额。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted
                )
                Spacer(Modifier.height(10.dp))
                GhostButton("导出故障报告", onExportBugReport, modifier = Modifier.fillMaxWidth())
            }

            // ---------- 更新 ----------
            UpdatePanel(
                context = context,
                localVersion = localVersion,
                localCode = localCode,
                prefs = state.prefs,
                onPrompt = onUpdatePrompt,
                onMessage = onMessage
            )

            // ---------- 危险操作 ----------
            BrutalCard(borderColor = Palette.Red) {
                Text("清空全部数据", style = LabelStyle, color = Palette.Red)
                Spacer(Modifier.height(6.dp))
                Text(
                    "删掉所有账期与账单，且无法恢复。导出备份后再做这一步。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted
                )
                Spacer(Modifier.height(10.dp))
                GhostButton("清空", onClearAll, modifier = Modifier.fillMaxWidth())
            }

            Spacer(Modifier.height(28.dp))
        }
    }
}
