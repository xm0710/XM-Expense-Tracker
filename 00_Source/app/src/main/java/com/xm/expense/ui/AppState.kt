package com.xm.expense.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xm.expense.data.BillImporter
import com.xm.expense.data.Export
import com.xm.expense.data.Prefs
import com.xm.expense.data.Repo
import com.xm.expense.domain.Account
import com.xm.expense.domain.AccountKind
import com.xm.expense.domain.Bill
import com.xm.expense.domain.BillType
import com.xm.expense.domain.Capture
import com.xm.expense.domain.CaptureStatus
import com.xm.expense.domain.Category
import com.xm.expense.domain.ConfigLogEntry
import com.xm.expense.domain.Dates
import com.xm.expense.domain.DocKind
import com.xm.expense.domain.DocPage
import com.xm.expense.domain.FloorBudget
import com.xm.expense.domain.IntentItem
import com.xm.expense.domain.IntentStatus
import com.xm.expense.domain.Ledger
import com.xm.expense.domain.Money
import com.xm.expense.domain.NeedType
import com.xm.expense.domain.Period
import com.xm.expense.domain.PeriodNaming
import com.xm.expense.domain.Pool
import com.xm.expense.domain.Reports
import com.xm.expense.domain.Repayment
import com.xm.expense.domain.SettleStatus
import com.xm.expense.domain.Tags
import com.xm.expense.ui.widget.DailyWidgetProvider
import com.xm.expense.util.A11yAccess
import com.xm.expense.util.CaptureChangeBus
import com.xm.expense.util.CheckReminder
import com.xm.expense.util.NotificationAccess
import com.xm.expense.util.PendingCaptureNotifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * 界面状态持有者。
 *
 * v0.1 不引入 ViewModel：单 Activity + 纯本地数据，状态量小，
 * 用 Compose 的 mutableStateOf 足够，等真的出现跨页面复杂状态再上 ViewModel。
 */
class AppState(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val repo = Repo.get(appContext)
    val prefs = Prefs(appContext)

    var periods by mutableStateOf<List<Period>>(emptyList())
        private set

    /**
     * 日期坏掉、无法参与计算的账期。
     *
     * v0.3 允许把 `2026-1-5` 这类非法日期写进库，之后每次启动都在
     * `Budget.snapshot` 里抛异常——App 直接起不来。这里把它单独隔离出来：
     * 正常账期照常显示，坏账期列在首页的提示卡里让用户删掉或重建。
     * 「能打开」永远优先于「数据完整」。
     */
    var brokenPeriods by mutableStateOf<List<Period>>(emptyList())
        private set

    var period by mutableStateOf<Period?>(null)
        private set
    var bills by mutableStateOf<List<Bill>>(emptyList())
        private set
    /** 跨账期的全部账单：流水/报表/日历按自然月看，必须用它而不是当前账期的账单。 */
    var allBills by mutableStateOf<List<Bill>>(emptyList())
        private set
    var intents by mutableStateOf<List<IntentItem>>(emptyList())
        private set
    var categories by mutableStateOf<List<Category>>(emptyList())
        private set
    var captures by mutableStateOf<List<Capture>>(emptyList())
        private set
    /** 通知使用权是否已授予；回到前台时刷新。 */
    var captureGranted by mutableStateOf(false)
        private set
    /** 无障碍服务是否已在系统里启用；回到前台时刷新。 */
    var a11yGranted by mutableStateOf(false)
        private set
    /** 每日核对提醒的时刻。开关不在这里：三类通知统一由 [notifyEnabled] 管。 */
    var remindHour by mutableStateOf(com.xm.expense.domain.ReminderPlan.DEFAULT_HOUR)
        private set
    var remindMinute by mutableStateOf(com.xm.expense.domain.ReminderPlan.DEFAULT_MINUTE)
        private set
    /**
     * 吃饭安全底线快照（v0.10 取代多池 snapshot）。
     * 余额、底线、可自由支配全在里头；账期日期坏掉时是降级快照。
     */
    var snapshot by mutableStateOf<FloorBudget.Snapshot?>(null)
        private set
    /** 导入时是否保留 0 元流水（导入弹窗的开关，跨次记住）。 */
    var keepZeroImports by mutableStateOf(false)
        private set
    /** 通知提醒总开关：三类卡片（收支回执 / 待确认 / 每日核对）都读它。 */
    var notifyEnabled by mutableStateOf(true)
        private set
    /**
     * 三类分开关（v0.16，只存「本类想不想要」，是否真发还要看总闸）。
     *
     * 保存的是用户的选择而不是「有效值」：总闸关掉再打开时，用户之前单独关掉那类
     * 不该被悄悄重置成开。
     */
    var notifyTransaction by mutableStateOf(true)
        private set
    var notifyCapture by mutableStateOf(true)
        private set
    var notifyCheck by mutableStateOf(true)
        private set
    /** 超级岛停留秒数（v0.29.2）：设置页可调，投递层按它给系统侧到期时间。 */
    var islandHoldSec by mutableStateOf(Prefs.DEFAULT_ISLAND_HOLD_SEC)
        private set
    /** 本地 Markdown 长文：公告与帮助。离线存、离线渲染。 */
    var documents by mutableStateOf<List<DocPage>>(emptyList())
        private set
    /** 未读公告数：抽屉「设置·关于」上的小徽标用它。 */
    var unreadAnnouncements by mutableStateOf(0)
        private set
    /** 账户（现金/银行卡/花呗…）。花呗是负债账户，决定「待还」怎么算。 */
    var accounts by mutableStateOf<List<Account>>(emptyList())
        private set
    var repayments by mutableStateOf<List<Repayment>>(emptyList())
        private set
    /** 底线快照别名：与 snapshot 同一份，语义更直白。 */
    val floorSnapshot: FloorBudget.Snapshot? get() = snapshot

    /**【保护吃饭底线】开关（界面与记账链路都读它）。 */
    val protectFloorEnabled: Boolean get() = prefs.protectMealFloor

    /** 通知提醒总开关（只读镜像，供界面判断）。 */
    val notifyOn: Boolean get() = prefs.notifyEnabled
    var today by mutableStateOf(Dates.today())
        private set

    /**
     * 流水/报表/日历共用的「所选年月」。
     *
     * 与账期是两套维度：账期管预算（到下次发钱前），年月管事实（这个月花了多少）。
     * 三个页面共用同一个值，切换一次全部跟着变。
     */
    var selectedMonth by mutableStateOf(Dates.currentYearMonth())
        private set

    /** 待确认的捕获记录：首页角标和列表都用它。 */
    val pendingCaptures: List<Capture>
        get() = captures.filter { it.status == CaptureStatus.PENDING }

    /** 支出分类：记支出时可选。 */
    val expenseCategories: List<Category>
        get() = categories.filter { !it.isIncome }

    /** 收入分类：记收入时可选。生活费与到账对账不重复计，其他收入加到余额。 */
    val incomeCategories: List<Category>
        get() = categories.filter { it.isIncome }

    /** 所选年月的账单。 */
    fun billsOfMonth(ym: String = selectedMonth): List<Bill> = Reports.inMonth(allBills, ym)

    fun selectMonth(ym: String) {
        selectedMonth = ym
    }

    /** 回到今天所在的年月（首页/日历的「今」按钮）。 */
    fun jumpToCurrentMonth() {
        selectedMonth = Dates.currentYearMonth()
    }

    /**
     * 每日吃饭保底是否按账期自动算（v0.28）。
     *
     * 必须是 Compose state 的镜像：设置页那个开关要立刻回显，
     * 直接读 prefs 不会触发重组，点了像没反应。
     *
     * ⚠️ 必须声明在 `init` **之前**：`init` 里就调了 [refresh]，而 refresh 会写它。
     * 声明在后面，委托字段还是 null，构造阶段直接 NPE（v0.28 踩过一次）。
     */
    var floorAuto by mutableStateOf(false)
        private set

    init {
        // 主题要在第一帧之前恢复：否则先闪一下默认的纸墨再跳到用户选的那套，
        // 冷启动时这一帧是看得见的白闪。
        ThemeState.restore(prefs.appTheme, prefs.widgetTheme)
        categories = runCatching { repo.categories() }.getOrDefault(emptyList())
        refresh()
        scope.launch {
            CaptureChangeBus.changes.collectLatest { refresh() }
        }
    }

    // ---------------- 主题（v0.27） ----------------

    /** 当前 APP 主题。读的是 [ThemeState]，所以换主题后所有页面自动重组。 */
    val appTheme: AppTheme get() = ThemeState.app

    /** 当前小组件主题（桌面上的那张卡）。 */
    val widgetTheme: WidgetTheme get() = ThemeState.widget

    /**
     * 换 APP 主题：先落地 [ThemeState]（界面立刻变），再写偏好（下次启动还是它）。
     *
     * 不调 `refresh()`：主题跟账本数据无关，全量重读一次库只是白等。
     */
    fun setAppTheme(theme: AppTheme) {
        ThemeState.app = theme
        prefs.appTheme = theme.id
    }

    /**
     * 换小组件主题：写偏好后**立刻推一次桌面**。
     *
     * 不推的话要等到下一次记账或 00:05 才变——用户点完看不到任何变化，
     * 会以为这个开关没生效。
     */
    fun setWidgetTheme(theme: WidgetTheme) {
        ThemeState.widget = theme
        prefs.widgetTheme = theme.id
        runCatching { DailyWidgetProvider.refreshAll(appContext) }
    }

    /**
     * 全量重读。
     *
     * 每一段都单独兜底：任何一处读库失败都退化成空列表，而不是让整个 App 崩掉。
     * 启动路径上的异常是「再也打不开」级别的，必须按零容忍处理。
     */
    fun refresh() {
        today = Dates.today()
        keepZeroImports = prefs.keepZeroImports
        notifyEnabled = prefs.notifyEnabled
        notifyTransaction = prefs.notifyTransaction
        notifyCapture = prefs.notifyCapture
        notifyCheck = prefs.notifyCheck
        islandHoldSec = prefs.islandHoldSec
        val all = runCatching { repo.periods() }.getOrDefault(emptyList())
        periods = all.filter { it.hasUsableDates() }
        brokenPeriods = all.filter { !it.hasUsableDates() }

        val cur = periods.firstOrNull { it.id == prefs.currentPeriodId } ?: periods.firstOrNull()
        if (cur != null && prefs.currentPeriodId != cur.id) prefs.currentPeriodId = cur.id
        period = cur
        bills = cur?.let { runCatching { repo.bills(it.id) }.getOrDefault(emptyList()) } ?: emptyList()
        allBills = runCatching { repo.allBills() }.getOrDefault(emptyList())
        intents = runCatching { repo.intents() }.getOrDefault(emptyList())
        captures = runCatching { repo.captures() }.getOrDefault(emptyList())
        documents = runCatching { repo.documents() }.getOrDefault(emptyList())
        unreadAnnouncements = runCatching { repo.unreadDocCount(DocKind.ANNOUNCEMENT) }.getOrDefault(0)
        accounts = runCatching { repo.accounts() }.getOrDefault(emptyList())
        repayments = runCatching { repo.repayments() }.getOrDefault(emptyList())
        captureGranted = NotificationAccess.isGranted(appContext)
        a11yGranted = A11yAccess.isGranted(appContext)
        remindHour = prefs.remindHour
        remindMinute = prefs.remindMinute
        floorAuto = prefs.floorAuto
        snapshot = cur?.let {
            runCatching {
                // v0.28：保底可由账期自动算（到账 ÷ 天数），也可用手填值
                FloorBudget.snapshot(it, bills, today, prefs.protectMealFloor, prefs.floorAuto)
            }.getOrNull()
        }
        // 账本一变就把桌面小组件推一次：不等系统 onUpdate 周期，
        // 否则会出现「组件上还能花 80，点进去已经透支」的两套口径
        runCatching { DailyWidgetProvider.refreshAll(appContext) }
    }

    fun selectPeriod(id: String) {
        prefs.currentPeriodId = id
        refresh()
    }

    // ---------------- 账期 ----------------

    /** 最近一个账期（按结束日），新建账期时拿它做「沿用上期」的模板。没有则 null。 */
    fun latestPeriod(): Period? = periods.maxByOrNull { it.endDate }

    /**
     * 新建账期（v0.10）：只有到账总额、起止日期和每日吃饭保底，不再拆池。
     *
     * @param inheritFromId 从哪个账期沿用了配置；空 = 完全手填。只做追溯与提示，不影响计算。
     * @return 失败原因；null = 成功
     */
    fun createPeriod(
        name: String,
        startDate: String,
        endDate: String,
        incomeCents: Long,
        /** 每日吃饭保底（分/天）。留空取全局默认。 */
        mealFloorDailyCents: Long = prefs.floorDailyCents,
        noteTemplate: String = "",
        inheritFromId: String = ""
    ): String? {
        // ⚠️ 日期格式必须先校验。v0.3 只比字符串大小，坏日期能写进库，
        // 随后每次启动都崩——这是「创建完账期就打不开」的直接原因。
        if (!Dates.isValid(startDate)) return "起始日格式不对，应为 yyyy-MM-dd（例如 2026-12-06）"
        if (!Dates.isValid(endDate)) return "结束日格式不对，应为 yyyy-MM-dd（例如 2027-01-05）"
        if (endDate <= startDate) return "结束日必须晚于起始日"
        if (mealFloorDailyCents <= 0L) return "每日吃饭保底必须大于 0，否则算不出安全底线"

        // 名字留空就按「天数最多的自然月」自动命名：11-30 到 12-31 叫「12月账期」，
        // 而不是「11月账期」——用户认的是钱花在哪个月。
        val autoName = PeriodNaming.suggest(startDate, endDate)
        val finalName = name.ifBlank {
            autoName.ifBlank { "$startDate 账期" }
        }

        val p = repo.insertPeriod(
            name = finalName,
            startDate = startDate,
            endDate = endDate,
            incomeCents = incomeCents,
            floorDailyCents = mealFloorDailyCents.coerceAtLeast(1L),
            noteTemplate = noteTemplate,
            configFromPeriodId = inheritFromId
        )
        prefs.currentPeriodId = p.id
        refresh()
        return null
    }

    /**
     * 改当前账期的每日吃饭保底（底线的单价）。
     *
     * 单独开这个入口而不是逼用户重建账期：重建会连账单一起删，
     * 为了改一个数付这个代价太荒唐。
     */
    fun updateMealFloor(dailyCents: Long): String? {
        val p = period ?: return "先创建一个账期"
        // v0.31：传「今天还剩几天」而不是原始的 floorDaysOverride——
        // 后者是设定当天的数，直接传回去会把倒数重新拨回第一天。
        return updateMealPlan(dailyCents, snapshot?.floorDays ?: p.floorDaysOverride, prefs.floorAuto)
    }

    /**
     * 一次改「保底单价 + 本期吃饭天数」（v0.29.4）。
     *
     * 两个数必须一起保存：分开存会出现「单价改了、天数没改」这种半截状态，
     * 底线会在中途闪一下再变，用户不知道该信哪个数。
     *
     * v0.29.5：**手填的单价必须同时把手填模式打开**。以前这里只写单价，
     * 如果「按账期自动算」是开着的，界面显示 26 元、实际却按 57.57 元算，
     * 用户填了等于没填——同一个窗口里显示的数与生效的数必须是一个数。
     *
     * v0.31：手动天数改成**逐日递减**——填的是「从今天起还要吃几天」，
     * 所以一起写下设定日 [Period.floorDaysSetOn]（今天）；清空（0 = 自动）时把设定日也清掉。
     *
     * @param floorDays 0 = 自动（等于剩余天数）；>0 = 从今天起还剩这么多天，每天减 1
     * @param autoDaily true = 单价继续按「到账 ÷ 账期天数」自动算；false = 用手填的单价
     */
    fun updateMealPlan(dailyCents: Long, floorDays: Int, autoDaily: Boolean): String? {
        val p = period ?: return "先创建一个账期"
        val snap = snapshot ?: return "账期还没算出来，稍后再试"
        if (dailyCents <= 0L) return "每日吃饭保底必须大于 0，否则算不出安全底线"
        if (floorDays < 0) return "天数不能是负数"
        if (floorDays > snap.daysRemaining) {
            return "最多 ${snap.daysRemaining} 天（= 本账期剩余天数），不能更多"
        }
        val oldDays = snap.floorDays
        repo.updatePeriod(
            p.copy(
                floorDailyCents = dailyCents,
                floorDaysOverride = floorDays,
                // 设成几天就从今天重新开始倒数；清空 = 回到自动，不留设定日
                floorDaysSetOn = if (floorDays > 0) today else ""
            )
        )
        prefs.floorDailyCents = dailyCents
        // 手填就把自动模式关掉，否则手填值永远不生效（v0.29.5 修的就是这个）
        if (prefs.floorAuto != autoDaily) {
            prefs.floorAuto = autoDaily
            floorAuto = autoDaily
        }
        if (floorDays != oldDays) {
            repo.logPeriodConfig(p.id, "本期吃饭天数", "$oldDays 天", "$floorDays 天")
        }
        refresh()
        return null
    }

    /**
     * 修改当期账期的全部配置（v0.10）。
     *
     * 三条纪律：
     *  1. **只改配置，不碰流水**。已入账账单的金额、分类一律不回溯；
     *     日期范围调整后，落在新范围外的账单标「错期」，等用户决定挪去哪，
     *     绝不静默删掉或搬走。
     *  2. **每个变化的字段都留痕**（改前值 → 改后值 → 时间），
     *     「预算为什么变了」必须能从记录里查出来。
     *  3. 校验与新建账期同一套：日期 STRICT、保底金额大于 0。
     *
     * @param nameEdited true = 用户这次手动改了名字。自动命名只在新建时算一次，
     *        之后永远尊重用户起的名字，所以这里只留参数位、不改行为。
     */
    fun updatePeriodConfig(
        periodId: String,
        name: String,
        startDate: String,
        endDate: String,
        incomeCents: Long,
        floorDailyCents: Long,
        nameEdited: Boolean = false
    ): String? {
        val old = periods.firstOrNull { it.id == periodId } ?: return "找不到这个账期"
        if (name.isBlank()) return "账期名不能为空"
        if (!Dates.isValid(startDate)) return "起始日格式不对，应为 yyyy-MM-dd（例如 2026-12-06）"
        if (!Dates.isValid(endDate)) return "结束日格式不对，应为 yyyy-MM-dd（例如 2027-01-05）"
        if (endDate <= startDate) return "结束日必须晚于起始日"
        if (floorDailyCents <= 0L) return "每日吃饭保底必须大于 0，否则算不出安全底线"

        val next = old.copy(
            name = name.trim(),
            startDate = startDate,
            endDate = endDate,
            incomeCents = incomeCents,
            floorDailyCents = floorDailyCents
        )

        repo.updatePeriod(next)

        // 逐字段留痕。金额类字段写人类可读的「¥x」——这份记录是给人核对用的，
        // 不是给程序对账用的，格式优先选看得懂。
        fun money(c: Long) = Money.formatYuan(c)
        repo.logPeriodConfig(periodId, "账期名", old.name, next.name)
        repo.logPeriodConfig(periodId, "起始日", old.startDate, next.startDate)
        repo.logPeriodConfig(periodId, "结束日", old.endDate, next.endDate)
        repo.logPeriodConfig(periodId, "到账总额", money(old.incomeCents), money(next.incomeCents))
        repo.logPeriodConfig(periodId, "每日吃饭保底", money(old.floorDailyCents), money(next.floorDailyCents))

        // 日期范围变了：范围外的账单不再「假装在账期内」，标错期等用户处理。
        if (startDate != old.startDate || endDate != old.endDate) {
            val bills = runCatching { repo.bills(periodId) }.getOrDefault(emptyList())
            for (b in bills) {
                val mismatch = b.date < startDate || b.date > endDate
                if (mismatch != b.periodMismatch) {
                    repo.updateBill(b.copy(periodMismatch = mismatch))
                }
            }
        }

        refresh()
        return null
    }

    /** 当期账期的配置修改记录（编辑弹窗里展示），最新的在前。 */
    fun periodConfigLog(periodId: String): List<ConfigLogEntry> =
        runCatching { repo.periodConfigLog(periodId) }.getOrDefault(emptyList())

    /** 删掉一个日期坏掉的账期（连同它的账单）。修数据的兜底出口。 */    fun deleteBrokenPeriod(id: String) {
        repo.deletePeriod(id)
        if (prefs.currentPeriodId == id) prefs.currentPeriodId = ""
        refresh()
    }

    fun deletePeriod(id: String) {
        repo.deletePeriod(id)
        if (prefs.currentPeriodId == id) prefs.currentPeriodId = ""
        refresh()
    }

    fun setFloorDaily(cents: Long) {
        prefs.floorDailyCents = cents
        period?.let { repo.updatePeriod(it.copy(floorDailyCents = cents)) }
        refresh()
    }

    /**
     * 改「本期还要吃几天」（v0.29.4）。
     *
     * 0 = 恢复自动（等于日历剩余天数）。只影响安全底线与每日可花，
     * 余额、已计入支出、到账一个都不动——它不是「改了预算总额」，
     * 而是「这期只有这么几天要在学校吃饭」。
     *
     * v0.31：天数从今天起每天自动减 1，所以设定日要一起写（今天）。
     *
     * @return 失败原因；null = 成功
     */
    fun updateFloorDays(days: Int): String? {
        val p = period ?: return "先创建一个账期"
        val snap = snapshot ?: return "账期还没算出来，稍后再试"
        if (days < 0) return "天数不能是负数"
        if (days > snap.daysRemaining) {
            return "最多 ${snap.daysRemaining} 天（= 本账期剩余天数），不能更多"
        }
        repo.updatePeriod(
            p.copy(
                floorDaysOverride = days,
                floorDaysSetOn = if (days > 0) today else ""
            )
        )
        if (days > 0) repo.logPeriodConfig(p.id, "本期吃饭天数", "${snap.floorDays} 天", "$days 天")
        refresh()
        return null
    }

    // ---------------- 记账 ----------------

    /**
     * 提交一笔账单前的底线评估：返回需要用户确认的风险。
     *
     * 仅当【保护吃饭底线】开启且这笔是非吃饭消费、会把余额压到安全底线以下时触发。
     * 收入与吃饭消费永不触发。
     *
     * @return null = 可以直接记；非 null = 弹风险确认，由人决定记不记
     */
    fun previewBill(amountCents: Long, categoryId: String, type: BillType = BillType.EXPENSE): FloorBudget.Risk? {
        if (type != BillType.EXPENSE) return null
        val snap = snapshot ?: return null
        return FloorBudget.checkExpense(snap, amountCents, categoryId)
    }

    /** 覆盖该日期的账期；没有则返回 null。 */
    private fun periodCovering(date: String): Period? =
        periods.firstOrNull { date >= it.startDate && date <= it.endDate }

    /**
     * 记一笔（v0.10）。
     *
     * 支出只有一个来源：余额。吃饭不吃饭都在内，不再分池；
     * 底线校验由调用方先用 [previewBill] 弹确认（人确认后照记，不在这里二次拦）。
     * 收入中「生活费」与到账对账不重复计，其他收入加到余额（v0.32，见 FloorBudget）；
     * 收入不影响安全底线（底线只在支出时才被问到），
     * 归属到覆盖该日期的账期（没有就挂到当前账期，因为 bills 表有外键）。
     *
     * @return 失败原因；null = 成功
     */
    fun addBill(
        amountCents: Long,
        categoryId: String,
        needType: NeedType,
        date: String,
        note: String,
        type: BillType = BillType.EXPENSE,
        tags: String = "",
        /** 不计入本账期（报销 / 垫付 / 他人代付）。只影响统计，流水照样留着，也不扣余额。 */
        excludedFromPeriod: Boolean = false,
        excludeReason: String = "",
        /** 付款账户 id。指向负债账户（花呗）时这笔是**挂账**：占余额、现金没出去。 */
        accountId: String = "",
        /** 退款指向的原消费账单 id；仅用于溯源展示，退款一律冲减余额。 */
        refundOfBillId: String = "",
        /**
         * 微信/支付宝的交易单号（v0.29.0）。
         *
         * 从捕获确认进来的账要把它带进 bills.source_order_no，
         * 否则「已入账」那一半不参与去重——用户确认后再打开详情页会又抓一条。
         */
        sourceOrderNo: String = "",
        /** 真实支付时刻（毫秒），写进 bills.date_time 的秒级口径用。 */
        paidAt: Long = 0L
    ): String? {
        if (amountCents <= 0L) return "金额必须大于 0"
        if (!Dates.isValid(date)) return "日期格式不对，应为 yyyy-MM-dd"

        // ---- 收入：生活费与到账对账，其他收入计入余额（v0.32） ----
        if (type == BillType.INCOME) {
            val host = periodCovering(date) ?: period ?: return "先创建一个账期"
            repo.insertBill(
                periodId = host.id,
                date = date,
                amountCents = amountCents,
                categoryId = categoryId,
                needType = NeedType.NEED,
                pool = Pool.BASE,
                note = note,
                tags = tags,
                type = BillType.INCOME,
                excludedFromPeriod = excludedFromPeriod,
                excludeReason = excludeReason,
                sourceOrderNo = sourceOrderNo,
                dateTime = if (paidAt > 0L) "$date ${Dates.timeOf(paidAt)}" else ""
            )
            refresh()
            return null
        }

        val p = period ?: return "先创建一个账期"
        if (date < p.startDate || date > p.endDate) {
            return "日期必须落在账期内（${p.startDate} ~ ${p.endDate}）"
        }

        // 挂账判定：付款账户是负债账户（花呗/白条）→ 这笔还没真付钱，等还款结算。
        val isLiability = accounts.any {
            it.id == accountId && it.kind == AccountKind.LIABILITY
        }
        repo.insertBill(
            periodId = p.id,
            date = date,
            amountCents = amountCents,
            categoryId = categoryId,
            needType = needType,
            pool = Pool.BASE,
            note = note,
            tags = tags,
            type = type,
            refundOfBillId = refundOfBillId,
            excludedFromPeriod = excludedFromPeriod,
            excludeReason = excludeReason,
            accountId = accountId,
            settleStatus = if (isLiability) SettleStatus.PENDING else SettleStatus.SETTLED,
            sourceOrderNo = sourceOrderNo,
            dateTime = if (paidAt > 0L) "$date ${Dates.timeOf(paidAt)}" else ""
        )
        refresh()
        return null
    }

    /**
     * 改一笔已经记下的账单（v0.10）。
     *
     * 金额直接增减余额，不再有池归属要重算；底线校验由调用方（弹窗）先用
     * [previewBill] 弹确认。日期只允许在本账单所属账期内移动（跨账期等于
     * 换了一笔预算，应当删掉重记）；收入没有这个限制，因为它不参与余额。
     *
     * @return 失败原因；null = 成功
     */
    fun updateBill(
        id: String,
        amountCents: Long,
        categoryId: String,
        needType: NeedType,
        date: String,
        note: String,
        tags: String,
        /** 不计入本账期。null = 不动（这批流水和「别碰」是两件事）。 */
        excludedFromPeriod: Boolean? = null,
        excludeReason: String? = null,
        /**
         * 付款账户；null = 不动，空串 = 显式清空。
         * 收入/退款不使用付款账户，切换类型时会一并清空。
         */
        accountId: String? = null,
        /** 目标账单类型；null = 保持原类型。编辑弹窗允许在支出/收入/退款间切换。 */
        type: BillType? = null,
        /** 退款关联原账单；null = 不动，空串 = 解除关联。切出退款时会清空。 */
        refundOfBillId: String? = null
    ): String? {
        val old = allBills.firstOrNull { it.id == id } ?: return "这笔账单已经不在了"
        if (amountCents <= 0L) return "金额必须大于 0"
        if (!Dates.isValid(date)) return "日期格式不对，应为 yyyy-MM-dd"

        val targetType = type ?: old.type
        val host = if (targetType == BillType.INCOME) {
            periodCovering(date) ?: period ?: return "先创建一个账期"
        } else {
            periods.firstOrNull { it.id == old.periodId }
                ?: return "找不到这笔账单所属的账期"
        }
        if (targetType != BillType.INCOME && (date < host.startDate || date > host.endDate)) {
            return "日期必须落在账期内（${host.startDate} ~ ${host.endDate}）"
        }

        val newExcluded = excludedFromPeriod ?: old.excludedFromPeriod
        val newReason = excludeReason ?: old.excludeReason
        val requestedAccount = accountId ?: old.accountId
        // 收入和退款不挂负债账户；从支出切过来时不能把旧 accountId/结算状态一起带过来。
        val newAccount = if (targetType == BillType.EXPENSE) requestedAccount else ""
        val isLiability = accounts.any { it.id == newAccount && it.kind == AccountKind.LIABILITY }
        val newNeedType = when (targetType) {
            BillType.INCOME -> NeedType.NEED
            BillType.REFUND -> NeedType.FLEX
            BillType.EXPENSE -> needType
        }
        val newRefundOfBillId = when (targetType) {
            BillType.REFUND -> refundOfBillId ?: old.refundOfBillId
            else -> ""
        }
        val reviewedTags = Tags.list(tags)
            .filterNot { it == Tags.REVIEW }
            .joinToString(",")

        repo.updateBill(
            old.copy(
                periodId = host.id,
                date = date,
                amountCents = amountCents,
                categoryId = categoryId,
                type = targetType,
                needType = newNeedType,
                pool = Pool.BASE,
                note = note,
                tags = reviewedTags,
                excludedFromPeriod = newExcluded,
                excludeReason = newReason,
                accountId = newAccount,
                settleStatus = when {
                    targetType != BillType.EXPENSE -> SettleStatus.SETTLED
                    newAccount != old.accountId && isLiability -> SettleStatus.PENDING
                    newAccount != old.accountId -> SettleStatus.SETTLED
                    else -> old.settleStatus
                },
                refundOfBillId = newRefundOfBillId,
                periodMismatch = false
            )
        )
        if (old.imported && targetType == BillType.EXPENSE && old.categoryId != categoryId) {
            learnRule(note.ifBlank { old.note }, categoryId)
        }
        refresh()
        return null
    }

    /**
     * 批量修改的字段集合。**null = 这一项不动**，不要用空串表达「不改」——
     * 「把标签清空」和「别碰标签」是两件事，混在一起会让用户改一笔就把标签全抹掉。
     * v0.10 起不再提供「批量改池」：所有支出从同一个余额扣，池已废弃。
     */
    data class BulkEdit(
        val categoryId: String? = null,
        val tags: String? = null,
        val note: String? = null,
        /**
         * 不计入本账期：null = 不动。
         *
         * 批量改这一位是真实需求：报销下来之后，一批垫付要一起从统计里摘出去。
         * 但它**不只是个显示标记**——勾上就等于这批钱不再扣余额、不进统计，
         * 批量把它从「算」改成「不算」会一次性放出很多可用额度，所以校验码不能跳过。
         */
        val excludedFromPeriod: Boolean? = null,
        val excludeReason: String? = null
    ) {
        val isEmpty: Boolean
            get() = categoryId == null && tags == null && note == null &&
                excludedFromPeriod == null && excludeReason == null
    }

    /**
     * 批量改账单（v0.10）。
     *
     * 收入/退款只改分类、标签、备注；支出额外支持「计入/不计入本账期」。
     * 改分类不再触发池重算与破防重算（多池已废弃）。
     */
    fun bulkUpdate(ids: Collection<String>, edit: BulkEdit): String? {
        if (ids.isEmpty()) return "先选中要改的账单"
        if (edit.isEmpty) return "没有选中任何要改的字段"
        val targets = allBills.filter { it.id in ids }
        if (targets.isEmpty()) return "选中的账单已经不在了"

        var changed = 0
        for (old in targets) {
            val newCategory = edit.categoryId ?: old.categoryId
            val newTags = edit.tags?.let { Tags.normalize(it) } ?: old.tags
            val newNote = edit.note ?: old.note
            val newExcluded = edit.excludedFromPeriod ?: old.excludedFromPeriod
            val newReason = edit.excludeReason ?: old.excludeReason

            repo.updateBill(
                old.copy(
                    categoryId = newCategory,
                    tags = newTags,
                    note = newNote,
                    excludedFromPeriod = newExcluded,
                    excludeReason = newReason
                )
            )
            changed++
        }
        refresh()
        return if (changed == 0) "没有可改的账单" else null
    }

    /** 历史用过的标签，按出现次数排序——编辑弹窗的「常用」芯片就用它。 */
    fun allTags(): List<String> = allBills
        .flatMap { Tags.list(it.tags) }
        .groupingBy { it }
        .eachCount()
        .entries
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        .map { it.key }
        .take(12)

    fun deleteBill(id: String) {
        repo.deleteBill(id)
        refresh()
    }

    // ---------------- 通知捕获 ----------------

    fun setCaptureEnabled(enabled: Boolean) {
        prefs.captureEnabled = enabled
        refresh()
    }

    fun setA11yEnabled(enabled: Boolean) {
        prefs.a11yEnabled = enabled
        refresh()
    }

    // ---------------- 通知提醒（总闸 + 三类分开关） ----------------

    /**
     * 开/关三类通知卡片（总闸）。
     *
     * 关掉时连闹钟和已弹出的核对提醒一起撤掉：总闸关掉就不能留下
     * 「开关关了、定时器还在排」的半开状态，否则用户会在某个晚上
     * 又收到一条他以为已经关掉的提醒。
     *
     * 重新打开时按「每日核对」自己的开关决定要不要恢复闹钟——
     * 用户单独关掉的那类，不该被总闸重开悄悄带回。
     */
    fun applyNotifyEnabled(enabled: Boolean) {
        prefs.notifyEnabled = enabled
        notifyEnabled = enabled
        if (enabled && prefs.notifyCheck) {
            CheckReminder.schedule(appContext, prefs)
        } else {
            CheckReminder.cancel(appContext)
        }
    }

    /** 收支回执分开关：不影响另外两类，也不改总闸。 */
    fun applyNotifyTransaction(enabled: Boolean) {
        prefs.notifyTransaction = enabled
        notifyTransaction = enabled
    }

    /** 待确认分开关；若每日核对也关着，顺手撤掉当前待核对通知。 */
    fun applyNotifyCapture(enabled: Boolean) {
        prefs.notifyCapture = enabled
        notifyCapture = enabled
        if (!enabled && !notifyCheck) PendingCaptureNotifier.cancel(appContext)
    }

    /** 每日核对分开关：关掉要立刻撤闹钟；即时捕获仍开启时保留同一条待办通知。 */
    fun applyNotifyCheck(enabled: Boolean) {
        prefs.notifyCheck = enabled
        notifyCheck = enabled
        if (enabled && prefs.notifyEnabled) {
            CheckReminder.schedule(appContext, prefs)
        } else {
            CheckReminder.cancelAlarm(appContext)
            if (!notifyCapture) PendingCaptureNotifier.cancel(appContext)
        }
    }

    /**
     * 超级岛停留秒数（v0.29.2）：写偏好 + 刷新状态。
     *
     * 只影响**下一张**卡——已经在岛上的那张按它自己投递时那个时长走，
     * 这里不去重排已经在跑的 postDelayed 与系统侧 setTimeoutAfter。
     */
    fun applyIslandHold(sec: Int) {
        prefs.islandHoldSec = sec
        islandHoldSec = prefs.islandHoldSec
    }

    fun setReminderTime(hour: Int, minute: Int) {
        prefs.remindHour = hour
        prefs.remindMinute = minute
        if (prefs.notifyEnabled && prefs.notifyCheck) CheckReminder.schedule(appContext, prefs)
        refresh()
    }

    /** 设置页「现在提醒一次」：验证每日提醒渠道与通知权限。 */
    fun remindNow(): Boolean = CheckReminder.notifyNow(appContext, pendingCaptures.size)

    /** 设置页「发测试通知」：主动验证当前待核对高优先级通知渠道。 */
    fun testCaptureNotification(): Boolean =
        PendingCaptureNotifier.notifyTest(appContext)

    /**
     * 设置页「岛自检」：用生产同一条路径发一张样本岛卡片。
     *
     * 返回值：挂上的岛键数量（正常 8），-1 = 没有通知权限，0 = 投递失败。
     */
    fun islandSelfTest(): Int =
        com.xm.expense.util.island.PromotedIsland.selfTest(appContext)

    /** 这台机器要不要「提升通知」权限（Android 16+ 才需要）。 */
    fun needsPromotedPermission(): Boolean =
        com.xm.expense.util.island.PromotedIsland.needsPromotedPermission(appContext)

    /** 掐网闸门状态（上岛靠它断小米服务框架的网）。 */
    fun islandGateNote(): String =
        com.xm.expense.util.island.PromotedIsland.gateNote()

    /** 最近一次提升通知申请的结果。 */
    fun islandPromoteNote(): String =
        com.xm.expense.util.island.PromotedIsland.promoteNote()

    fun reminderLabel(): String =
        com.xm.expense.domain.ReminderPlan.label(remindHour, remindMinute)

    /**
     * 确认一条捕获记录 → 转成账单。
     *
     * 走的是和手动记账完全相同的路径（底线风险确认在弹窗里先行判定，
     * 这里只负责落库与标记已确认），捕获只是替用户省了「抄金额」这一步。
     */
    fun acceptCapture(
        captureId: String,
        amountCents: Long,
        categoryId: String,
        needType: NeedType,
        date: String,
        note: String,
        type: BillType = BillType.EXPENSE,
        tags: String = "",
        excludedFromPeriod: Boolean = false,
        excludeReason: String = "",
        accountId: String = "",
        refundOfBillId: String = ""
    ): String? {
        // 一条路走到底：捕获确认和手动记账**必须是同一套规则**，
        // 否则「捕获的挂账」和「手记的挂账」会算出两种余额。
        // v0.29.0：把捕获读到的单号与真实支付时刻带进账单——
        // 账单也参与去重，否则确认之后再打开详情页会又抓一条。
        val c = repo.capture(captureId)
        val err = addBill(
            amountCents, categoryId, needType, date, note,
            type = type, tags = tags,
            excludedFromPeriod = excludedFromPeriod,
            excludeReason = excludeReason,
            accountId = accountId,
            refundOfBillId = refundOfBillId,
            sourceOrderNo = c?.orderNo.orEmpty(),
            paidAt = c?.paidAt ?: 0L
        )
        if (err != null) return err
        repo.updateCaptureStatus(captureId, CaptureStatus.ACCEPTED)
        refresh()
        PendingCaptureNotifier.syncAfterDataChange(appContext)
        return null
    }

    /** 设置开关：保护吃饭底线。 */
    fun setProtectMealFloor(enabled: Boolean) {
        prefs.protectMealFloor = enabled
        refresh()
    }

    /**
     * 每日吃饭保底：自动按账期算 / 手填（v0.28）。
     *
     * 切到自动时**不动**用户手填的那个数：切回来还要用，界面上也还在。
     */
    fun setFloorAutoMode(enabled: Boolean) {
        prefs.floorAuto = enabled
        floorAuto = enabled
        refresh()
    }

    fun ignoreCapture(id: String) {
        repo.updateCaptureStatus(id, CaptureStatus.IGNORED)
        refresh()
        PendingCaptureNotifier.syncAfterDataChange(appContext)
    }

    fun deleteCapture(id: String) {
        repo.deleteCapture(id)
        refresh()
        PendingCaptureNotifier.syncAfterDataChange(appContext)
    }

    fun clearCaptures() {
        repo.clearCaptures()
        refresh()
        PendingCaptureNotifier.cancel(appContext)
    }

    // ---------------- 意向缓冲 ----------------

    fun addIntent(title: String, amountCents: Long, categoryId: String): String? {
        val p = period ?: return "先创建一个账期"
        if (title.isBlank()) return "填一下想买什么"
        if (amountCents <= 0L) return "金额必须大于 0"
        repo.insertIntent(title.trim(), amountCents, categoryId, p.id, "")
        refresh()
        return null
    }

    fun dropIntent(id: String) {
        repo.intents().firstOrNull { it.id == id }?.let {
            repo.updateIntent(it.copy(status = IntentStatus.DROPPED))
        }
        refresh()
    }

    fun deleteIntent(id: String) {
        repo.deleteIntent(id)
        refresh()
    }

    // ---------------- 导出 / 清空 ----------------

    fun exportJson(): String = Export.toJson(periods, repo.allBills(), intents)

    fun exportCsv(): String = Export.toCsv(periods, repo.allBills())

    fun clearAll() {
        repo.clearAll()
        prefs.currentPeriodId = ""
        refresh()
    }

    fun categoryName(id: String): String =
        categories.firstOrNull { it.id == id }?.name ?: "未分类"

    // ---------------- 公告 / 帮助 ----------------

    /** 打开一篇公告/帮助时标记已读，抽屉上的未读徽标随之消失。 */
    fun markDocRead(id: String) {
        if (documents.firstOrNull { it.id == id }?.isRead == true) return
        runCatching { repo.markDocRead(id) }
        refresh()
    }

    fun announcement(): DocPage? = documents.firstOrNull { it.kind == DocKind.ANNOUNCEMENT }

    fun helps(): List<DocPage> = documents.filter { it.kind == DocKind.HELP }

    // ---------------- 账户与负债 ----------------

    /** 负债账户（花呗等），「待还」只统计这些。 */
    val liabilityAccounts: List<Account>
        get() = accounts.filter { it.kind == AccountKind.LIABILITY && !it.archived }

    /** 某负债账户当前欠款；允许为负（多还了），界面如实显示。 */
    fun debtOf(account: Account): Long = Ledger.debtOf(account, allBills, repayments)

    /** 全部负债合计。 */
    fun totalDebt(): Long = Ledger.totalDebt(accounts, allBills, repayments)

    /**
     * 某个负债账户的「待还计划」：还没被还款勾销的挂账消费，按发生日从早到晚。
     *
     * 这就是用户说的「未结算的消费挂在账本里、却没有入口计算」的那个入口。
     * 它不另存一张台账表——[Bill] 上的 `settleStatus` 就是状态本身，
     * 多存一份就多一处会不一致的地方。
     */
    fun pendingBillsOf(accountId: String): List<Bill> = allBills
        .filter {
            it.accountId == accountId && it.type == BillType.EXPENSE &&
                it.settleStatus == SettleStatus.PENDING
        }
        .sortedWith(compareBy({ it.date }, { it.createdAt }))

    /** 最近一个还款日之前会勾销多少笔 / 多少钱，用于还款弹窗的预览。 */
    fun willSettleOf(accountId: String, onDate: String): Pair<Int, Long> {
        val bills = Ledger.willSettleOn(allBills, accountId, onDate)
        return bills.size to bills.sumOf { it.amountCents }
    }

    /**
     * 记一次还款。
     *
     * **还款不是支出**：它只把「挂账」变成「已付」，不动任何池、不进收支统计。
     * 这正是需求里「后续还款不再重复计入支出」的落点——
     * 挂账那天额度已经扣过了，还款这天再扣一次就是双倍。
     *
     * @return 失败原因；null = 成功
     */
    fun recordRepayment(
        accountId: String,
        date: String,
        amountCents: Long,
        note: String = ""
    ): String? {
        if (accountId.isBlank()) return "先选一个要还的账户"
        if (amountCents <= 0L) return "还款金额必须大于 0"
        if (!Dates.isValid(date)) return "日期格式不对，应为 yyyy-MM-dd"
        val host = periodCovering(date) ?: period ?: return "先创建一个账期"
        repo.insertRepayment(host.id, accountId, date, amountCents, note)
        refresh()
        return null
    }

    fun money(cents: Long): String = Money.formatYuan(cents)

    // ---------------- 导入账单 ----------------

    /** 记住导入时「保留 0 元流水」的选择，下次打开弹窗还是它。 */
    fun rememberKeepZeroImports(value: Boolean) {
        prefs.keepZeroImports = value
        keepZeroImports = value
    }

    /**
     * 解析导入文件。纯函数，不写库；失败抛 [BillImporter.ImportException]。
     * 密码为空时遇到加密包会抛异常，UI 据此提示用户填密码。
     */    fun parseImport(
        fileName: String,
        bytes: ByteArray,
        password: String,
        keepZeroAmount: Boolean = prefs.keepZeroImports
    ): BillImporter.Result =
        BillImporter.parse(fileName, bytes, password, keepZeroAmount)

    /**
     * 把解析好的账单写进账本。
     *
     * @param countInBudget 是否让这些账单扣余额（参与底线计算）。默认 false：
     *   导入的是历史事实，不该把本期余额瞬间扣穿。
     * @return 失败原因；null = 成功
     */
    private fun hasVerifyTag(tags: String): Boolean = Tags.list(tags).contains(Tags.REVIEW)

    /**
     * 导入入库（v0.10）。
     *
     * 两个保留行为：
     *  1. **学习规则优先**：用户改账单时教过的「商户 → 分类」先于静态映射生效——
     *     教一次就别再问第二遍。
     *  2. **低置信度打「待核对」**：解析器谁也没认出来的行（落「其他」），
     *     挂上标记留在待核对队列里，不假装自己猜对了。
     * 池归属不再计算：统一写 BASE，余额参与与否只看 imported。
     */
    fun importBills(rows: List<BillImporter.Row>, countInBudget: Boolean): String? {
        if (rows.isEmpty()) return "没有可导入的账单"
        val cur = period ?: return "先创建一个账期，导入的账单需要挂在一个账期上"
        val learned = runCatching {
            repo.categoryRules(com.xm.expense.domain.RuleDirection.EXPENSE).filter { !it.builtin }
        }.getOrDefault(emptyList())

        val bills = rows.map { r ->
            // 优先挂到覆盖该日期的账期；没有就挂当前账期（bills 表有外键，不能悬空）
            val host = periodCovering(r.date) ?: cur
            // 学习规则：命中即覆盖静态映射的结论
            val hit = learned.firstOrNull { r.note.contains(it.keyword) }
            val categoryId = hit?.categoryId ?: r.categoryId
            val needType = hit?.needType ?: r.needType
            val lowConfidence = r.confidence == BillImporter.Confidence.LOW &&
                hit == null &&
                !r.manuallySet
            val baseTags = if (lowConfidence) Tags.REVIEW else ""
            Bill(
                id = "b-${java.util.UUID.randomUUID()}",
                periodId = host.id,
                date = r.date,
                amountCents = r.amountCents,
                categoryId = categoryId,
                type = r.type,
                needType = needType,
                pool = Pool.BASE,
                note = r.note,
                imported = !countInBudget,
                tags = baseTags
            )
        }
        runCatching { repo.insertBills(bills) }
            .onFailure { return "写入失败：${it.message}" }
        refresh()
        return null
    }

    /**
     * 学习闭环：手动改账单分类时记住「商户 → 分类」。
     * 只对导入账单生效——手动从零记的账，分类本来就是用户选的，没有「纠正」可言。
     * 导入预览里逐笔改分类也走这里。
     */
    fun learnRule(note: String, categoryId: String) {
        if (note.isBlank()) return
        // 导入备注是「商户 · 商品」结构，商户是第一段；普通备注直接整段截断当关键词
        val keyword = note.split(" · ").first().trim()
        runCatching { repo.upsertLearnedRule(keyword, categoryId) }
    }

    /**
     * 手动记账的分类预选：按备注文本查学习规则。
     * 命中返回分类 id，没命中返回 null（弹窗保持默认，不猜）。
     */
    fun suggestCategory(text: String): String? {
        if (text.isBlank()) return null
        val learned = runCatching {
            repo.categoryRules(com.xm.expense.domain.RuleDirection.EXPENSE).filter { !it.builtin }
        }.getOrDefault(emptyList())
        return learned.firstOrNull { text.contains(it.keyword) }?.categoryId
    }

    /** 待核对队列里的导入账单（打了「待核对」标签的），最新的在前。 */
    fun billsToVerify(): List<Bill> =
        allBills.filter { hasVerifyTag(it.tags) }.sortedByDescending { it.date }

    // ---------------- 故障报告 ----------------

    /** 结构健康度：只给数量，不给金额与明细。 */
    fun healthStats(): Map<String, String> = linkedMapOf(
        "账期数" to "${periods.size}",
        "异常账期数" to "${brokenPeriods.size}",
        "账单总数" to "${allBills.size}",
        "导入账单数" to "${allBills.count { it.imported }}",
        "意向数" to "${intents.size}",
        "待确认捕获" to "${pendingCaptures.size}",
        "当前账期" to (period?.let { "${it.startDate} ~ ${it.endDate}" } ?: "无")
    )
}
