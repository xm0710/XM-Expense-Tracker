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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.xm.expense.domain.DocKind
import com.xm.expense.domain.Money
import kotlinx.coroutines.delay

/**
 * 「近期更新公告」最多显示几条。
 *
 * 五条是刻意的：一屏折叠区里能扫完，且刚好覆盖「最近这几个版本改了什么」；
 * 再往前的东西用户不会在关于页里翻——真要看，GitHub 的 Release 页全都在。
 */
private const val RECENT_ANNOUNCEMENT_COUNT = 5


/**
 * 「设置」页（v0.14 整体重构）。
 *
 * 排序原则：**按打开设置的真实频率排**，不是按功能重要程度排。
 * 每天会动的只有底线和提醒；导入导出一个月一次；清空数据一辈子一次——所以它垫底且红框。
 *
 * 三条交互约定（这次重构的主要工作量）：
 *  1. 开关和数值改动**立刻落库、立刻回显**，没有「保存」按钮，也不需要退出重进；
 *  2. 不常用但确实存在的（无障碍捕获、历史公告）折叠起来，默认收起；
 *  3. 说明只留一句，长的进折叠面板——一屏塞满解释文字，等于什么都没说。
 *
 * 早前试过的「厂商私有通知协议适配」已整体移除：那条路依赖私有字段与设备白名单，
 * 个人分发包走不通，留着只会让人以为还要装什么。现在只发标准通知。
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
            center = { Text("设置", style = MaterialTheme.typography.titleMedium) },
            trailing = { }
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(Space.group)
        ) {
            // ---------- 顶部：版本 + 简介 + 折叠公告 ----------
            SettingsGroup(title = "关于") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "XM记账",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Tag("v$localVersion")
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "纯离线单机记账，仅版本检查访问 GitHub。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted
                )
                // 近期公告：**只显示最近 5 条**。
                //
                // 上一版把 documents 表全量倒出来（帮助文档也混在里面），
                // 而且公告只种到 v0.9.1 就没再更新——列表看着像「断更」，
                // 点进去还是整屏 Markdown 源码。现在只取公告类、按新到旧 5 条。
                val docs = state.documents
                    .filter { it.kind == DocKind.ANNOUNCEMENT }
                    .sortedWith(compareBy({ it.sortOrder }, { -it.publishedAt }))
                    .take(RECENT_ANNOUNCEMENT_COUNT)
                if (docs.isNotEmpty()) {
                    DividerLine()
                    FoldSection(
                        title = "近期更新公告",
                        hint = "最近 ${docs.size} 条"
                    ) {
                        Column {
                            docs.forEachIndexed { i, d ->
                                DocRow(
                                    title = d.title,
                                    subtitle = if (d.versionTag.isBlank()) "" else d.versionTag,
                                    unread = !d.isRead,
                                    onClick = { onOpenDoc(d.id) }
                                )
                                if (i != docs.lastIndex) {
                                    DividerLine()
                                }
                            }
                        }
                    }
                }
            }

            // ---------- 0. 主题（v0.27）：界面与桌面各选一份 ----------
            //
            // 放在「关于」下面、预算底线上面：它是**外观**，不属于任何一项业务设置，
            // 但又是用户第一眼想找的东西。再往下塞进「通知」「数据」之间就找不到了。
            ThemePanel(state = state, onMessage = onMessage)

            // ---------- 1. 预算底线（最高频） ----------
            SettingsGroup(title = "预算底线") {
                Text("每日吃饭保底", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(6.dp))

                // v0.28：保底可以「按账期自动算」，也可以手填。
                // 自动口径写在这里，避免用户猜：到账 ÷ 账期天数。
                SettingToggleRow(
                    title = "按账期自动算",
                    checked = state.floorAuto,
                    onCheckedChange = { next ->
                        state.setFloorAutoMode(next)
                        onMessage(
                            if (next) "已改为自动：保底 = 本账期到账 ÷ 账期天数"
                            else "已改为手填：沿用下面的数字"
                        )
                    },
                    desc = if (state.floorAuto) {
                        "保底每天随账期金额自动摊平，月底前不留下一天缺口"
                    } else {
                        "用下面这个手填值，账期换了也不变"
                    }
                )
                Spacer(Modifier.height(8.dp))

                if (state.floorAuto) {
                    // 自动模式把算式摊开给用户看：数字是从哪来的，一眼能核
                    val snap = state.snapshot
                    val daily = snap?.mealFloorDailyCents ?: state.prefs.floorDailyCents
                    Text(
                        if (snap != null && snap.totalDays > 0) {
                            "${Money.formatYuan(snap.period.incomeCents)} ÷ ${snap.totalDays} 天 = " +
                                "${Money.formatYuan(daily)}/天"
                        } else {
                            "这个账期还没有可用日期，暂时按 ${Money.formatYuan(daily)}/天 算"
                        },
                        style = MoneySmall,
                        color = Palette.Accent
                    )
                } else {
                    FloorDailyField(state = state, onMessage = onMessage)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(1500L, 2000L, 2500L, 3000L, 4000L).forEach { v ->
                            ChoiceChip(
                                (v / 100).toString(),
                                state.prefs.floorDailyCents == v,
                                Palette.Ink,
                                modifier = Modifier.weight(1f)
                            ) {
                                state.setFloorDaily(v)
                                onMessage("每日吃饭保底已改为 ${Money.formatYuan(v)}")
                            }
                        }
                    }
                }

                // 每日可花 = 可自由支配 ÷ 还要吃饭的天数（v0.29.4：天数可手动改小）
                state.snapshot?.let { snap ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "每日可花 ${Money.formatYuan(snap.dailyFreeCents)}" +
                            "（自由支配 ${Money.formatYuan(snap.freeCents)} ÷ " +
                            "${if (snap.floorDaysManual) "手动" else "剩余"} ${snap.floorDays} 天）",
                        style = LabelStyle,
                        color = Palette.Muted
                    )
                }

                DividerLine()

                SettingToggleRow(
                    title = "保护吃饭底线",
                    checked = state.protectFloorEnabled,
                    onCheckedChange = { next ->
                        state.setProtectMealFloor(next)
                        onMessage(
                            if (next) "已开启：非吃饭支出触底线会先确认"
                            else "已关闭：不再校验底线，底线仅作展示"
                        )
                    },
                    desc = if (state.protectFloorEnabled) {
                        "非吃饭支出触底线时弹风险确认；吃饭支出不受限制"
                    } else {
                        "仅展示底线数字，任何消费都不拦截"
                    }
                )
            }

            // ---------- 2. 通知提醒（三类卡片共用一个开关） ----------
            NotifyPanel(state = state, onMessage = onMessage)

            // ---------- 3. 自动记账捕获 ----------
            CapturePanel(state = state, onMessage = onMessage)

            // ---------- 4. 桌面小组件 ----------
            WidgetPanel(state = state, onMessage = onMessage)

            // ---------- 5. 数据管理 ----------
            SettingsGroup(title = "数据管理") {
                Text(
                    "没有云同步，导出是唯一的数据携带方式。JSON 用于备份，CSV 方便用表格看。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GhostButton("导出 JSON", onExportJson, modifier = Modifier.weight(1f))
                    GhostButton("导出 CSV", onExportCsv, modifier = Modifier.weight(1f))
                }

                DividerLine()

                GhostButton(
                    "导入账单（xlsx / csv / 压缩包）",
                    onImport,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "支持钱迹、微信支付、支付宝导出的账单；带密码的压缩包会在导入时问密码。",
                    style = LabelStyle,
                    color = Palette.Muted
                )

                DividerLine()

                GhostButton(
                    "导出故障报告",
                    onExportBugReport,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "打不开或数据不对时发给我；只含堆栈和设备信息，不含任何账本金额。",
                    style = LabelStyle,
                    color = Palette.Muted
                )
            }

            // ---------- 6. 版本与更新 ----------
            UpdatePanel(
                context = context,
                localVersion = localVersion,
                localCode = localCode,
                prefs = state.prefs,
                onPrompt = onUpdatePrompt,
                onMessage = onMessage
            )

            // ---------- 危险区：垫底、和上面拉开距离 ----------
            //
            // v0.17：**整张卡不再描红框**。上一版是一整圈红边把「清空全部数据」框起来，
            // 在一屏浅色卡片里它就是最亮的东西——而它其实是个一辈子点一次的按钮。
            // 现在红只出现在标题与按钮上，卡面仍是普通白卡，靠上下留白和它拉开距离。
            Spacer(Modifier.height(12.dp))
            SettingsGroup(title = "危险操作") {
                Text(
                    "清空全部数据",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = Palette.Red
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "删掉所有账期与账单，无法恢复。先导出备份再动这一步。",
                    style = HintStyle,
                    color = Palette.Muted
                )
                Spacer(Modifier.height(12.dp))
                DangerButton("清空全部数据", onClearAll, modifier = Modifier.fillMaxWidth())
            }

            Spacer(Modifier.height(28.dp))
        }
    }
}

/**
 * 每日吃饭保底的输入框。
 *
 * 两条硬约束：
 *  - **输入即保存**：停手 350ms 就落库，绝不要求用户找「保存」按钮；
 *    点上面快捷档位时，这里也会跟着变（外部值变了才回填，避免打断正在输入的数字）。
 *  - 只收 1~9999 元、最多两位小数：低于 1 元算不出有意义的底线，
 *    超了多半是手滑多打一位，静默接受还不如让输入框自己挡掉。
 */
@Composable
private fun FloorDailyField(state: AppState, onMessage: (String) -> Unit) {
    var text by remember { mutableStateOf(Money.toPlain(state.prefs.floorDailyCents)) }

    // 外部改动（快捷档位、别的页面改了账期保底）→ 回填。数值相同就不动，避免打断输入。
    LaunchedEffect(state.prefs.floorDailyCents) {
        val cents = state.prefs.floorDailyCents
        if (Money.parseYuan(text) != cents) {
            text = Money.toPlain(cents)
        }
    }

    // 输入落库：停手 350ms 提交一次，连续敲字不会每一下都写库。
    LaunchedEffect(text) {
        delay(350)
        val cents = Money.parseYuan(text) ?: return@LaunchedEffect
        if (cents < 100L || cents > 999_900L) return@LaunchedEffect
        if (cents != state.prefs.floorDailyCents) state.setFloorDaily(cents)
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("¥", style = MoneySmall, color = Palette.Ink, modifier = Modifier.padding(end = 8.dp))
        OutlinedTextField(
            value = text,
            onValueChange = { raw ->
                // 只允许数字 + 最多两位小数；多余字符直接不进输入框，比事后报错友好
                if (raw.length <= 8 && raw.matches(Regex("""\d{0,4}(\.\d{0,2})?"""))) text = raw
            },
            singleLine = true,
            textStyle = MoneySmall,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier
                .weight(1f)
                .onFocusChanged { focus ->
                    if (!focus.isFocused) {
                        val cents = Money.parseYuan(text)
                        if (cents != null && cents in 100L..999_900L) {
                            onMessage("每日吃饭保底已设为 ${Money.formatYuan(cents)}")
                        }
                    }
                }
        )
        Text(
            "/ 天",
            style = LabelStyle,
            color = Palette.Muted,
            modifier = Modifier.padding(start = 8.dp)
        )
    }
}
