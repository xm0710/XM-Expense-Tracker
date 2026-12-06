package com.xm.expense.ui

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xm.expense.domain.Money

/**
 * 侧边抽屉：设置与低频操作。
 *
 * 为什么设置不在底部导航：底部四个位置是给「每天都要看的东西」——
 * 首页、流水、报表、日历。设置、更新、导出这些一个月碰一次的，
 * 塞进去会挤掉一个高频入口。左上角汉堡是这类操作的惯常位置。
 */
@Composable
fun SettingsDrawer(
    state: AppState,
    onExportJson: () -> Unit,
    onExportCsv: () -> Unit,
    onNewPeriod: () -> Unit,
    onClearAll: () -> Unit,
    onOpenPeriodSummary: () -> Unit,
    onImport: () -> Unit,
    onExportBugReport: () -> Unit,
    capturePanel: @Composable () -> Unit,
    updatePanel: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Palette.Paper)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("XM记账", style = MaterialTheme.typography.titleLarge)
        Text("纯离线 · 账本只存在这台手机上", style = LabelStyle, color = Palette.Muted)

        // 账期汇总（破防 + 意向）：按账期口径，和报表的自然月口径分开
        BrutalCard {
            Text("账期汇总", style = LabelStyle, color = Palette.Muted)
            Spacer(Modifier.height(6.dp))
            Text(
                "三池消耗、破防事件、意向缓冲。报表按自然月看事实，这里按账期看预算。",
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.Muted
            )
            Spacer(Modifier.height(10.dp))
            GhostButton("查看账期汇总", onOpenPeriodSummary, modifier = Modifier.fillMaxWidth())
        }

        // 账期
        BrutalCard {
            Text("账期", style = LabelStyle, color = Palette.Muted)
            Spacer(Modifier.height(8.dp))
            if (state.periods.isEmpty()) {
                Text("还没有账期。", style = MaterialTheme.typography.bodyMedium, color = Palette.Muted)
            } else {
                state.periods.forEach { p ->
                    val selected = p.id == state.period?.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { state.selectPeriod(p.id) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                p.name,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                            )
                            Text("${p.startDate} ~ ${p.endDate}", style = LabelStyle, color = Palette.Muted)
                        }
                        if (selected) Tag("当前")
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            GhostButton("新建账期", onNewPeriod, modifier = Modifier.fillMaxWidth())
        }

        // 保底线
        BrutalCard {
            Text("保底吃饭线", style = LabelStyle, color = Palette.Muted)
            Spacer(Modifier.height(6.dp))
            Text(Money.formatYuan(state.prefs.floorDailyCents) + " / 天", style = MoneySmall)
            Spacer(Modifier.height(6.dp))
            Text(
                "基础池折算日均低于这条线时，再记非刚需支出会触发红色拦截。换城市、涨价都能调。",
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

        // 通知记账
        capturePanel()

        // 导出 / 导入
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
                style = LabelStyle, color = Palette.Muted
            )
        }

        // 故障报告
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

        // 更新
        updatePanel()

        // 危险操作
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

        Spacer(Modifier.height(32.dp))
    }
}
