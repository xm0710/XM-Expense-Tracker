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
