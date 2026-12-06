package com.xm.expense.domain

/** 三个池子。账期一到账就按这个切分，互不挪用。 */
enum class Pool {
    /** 固定必扣池：确定要花的钱（房租、话费、还款），到账先预留，不参与日常日均。 */
    FIXED,

    /** 基础生存池：吃饭、通勤等刚需。唯一参与「日均」计算的池子，红线。 */
    BASE,

    /** 弹性快乐池：网购、聚餐、加餐。独立总额、不摊日均，花光即禁此类消费。 */
    FLEX
}

/**
 * 刚需 / 弹性标记。
 *
 * 这是整套规则的基石：红色拦截、强制走弹性池、破防打标签全都依赖它。
 * 注意 **分类 ≠ 刚需属性**：加餐、聚餐按分类是餐饮，但按定义属于弹性。
 * 所以分类只给默认值，每笔账单都能单独改。
 */
enum class NeedType { NEED, FLEX }

enum class BillType { EXPENSE, INCOME }

/**
 * 账期：一次生活费到账日 → 下次到账日。
 *
 * 不用自然月：生活费不一定 1 号到账。汇总、破防统计、日均全部按账期算，
 * 否则「到下次发钱前」和「月底汇总」两套周期会对不上。
 */
data class Period(
    val id: String,
    val name: String,
    /** yyyy-MM-dd，含 */
    val startDate: String,
    /** yyyy-MM-dd，含（即下次到账日的前一天或当天，由用户填） */
    val endDate: String,
    /** 到账总额（分） */
    val incomeCents: Long,
    /** 固定必扣池预留（分） */
    val fixedCents: Long,
    /** 基础生存池（分） */
    val baseCents: Long,
    /** 弹性快乐池（分） */
    val flexCents: Long,
    /** 保底吃饭线（分/天），可配置，默认 2500 = 25 元/天 */
    val floorDailyCents: Long = 2500L,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
) {
    /** 三池合计不得超过到账总额。 */
    val allocated: Long get() = fixedCents + baseCents + flexCents

    /** 未分配余额（到账 - 三池）。允许 > 0（留作机动），不允许 < 0。 */
    val unallocated: Long get() = incomeCents - allocated

    /**
     * 这个账期的数据是否自洽、能否参与计算。
     *
     * ⚠️ 日期格式必须一并校验。v0.3 的血泪教训：当时只比字符串大小，
     * 用户填 `2026-1-5` 也能写进库，随后 `Dates.parse` 在每次启动的
     * `refresh()` 里抛 DateTimeParseException —— App 直接启动即崩、永远打不开。
     * 坏数据一旦落库就是永久性的，所以**写入前必须挡住，读取时必须容错**。
     */
    fun isValid(): Boolean =
        incomeCents > 0 && fixedCents >= 0 && baseCents >= 0 && flexCents >= 0 &&
            allocated <= incomeCents && floorDailyCents > 0 &&
            Dates.isValid(startDate) && Dates.isValid(endDate) &&
            endDate > startDate

    /** 只看日期是否可用：读取路径用它决定「能不能算」，不涉及金额。 */
    fun hasUsableDates(): Boolean =
        Dates.isValid(startDate) && Dates.isValid(endDate) && endDate > startDate
}

/**
 * 固定必扣池里的一条明细：话费 55、电费 200、开卡 199……
 *
 * 必扣池原本只有一个总额，用户看不出「为什么预留了这么多」，
 * 也无法在账单里逐项勾掉。拆成条目后：合计自动汇总、每一项都能单独看到。
 * 金额单位同样是整数分。
 */
data class FixedItem(
    val id: String,
    val periodId: String,
    val name: String,
    val amountCents: Long,
    val sortOrder: Int = 0,
    val createdAt: Long = 0L
)

/** 一笔账单。 */
data class Bill(
    val id: String,
    val periodId: String,
    /** 账单发生日 yyyy-MM-dd（统计按这个归因，不是录入时间） */
    val date: String,
    val amountCents: Long,
    val categoryId: String,
    val type: BillType = BillType.EXPENSE,
    /** 刚需 / 弹性，逐笔可改 */
    val needType: NeedType = NeedType.NEED,
    /** 实际从哪个池扣 */
    val pool: Pool = Pool.BASE,
    val note: String = "",
    /** 是否为「打破预算事件」：非刚需击穿预算时自动打标 */
    val isBreach: Boolean = false,
    val breachReason: String = "",
    /**
     * 是否由「导入账单」写入。
     *
     * 导入的是**历史事实**，不是本账期的预算决策：把它算进三池会瞬间把
     * 基础池吃穿，日均直接变负数，用户会以为 App 算错了。
     * 所以导入的账单默认只出现在流水/报表/日历，不参与三池与提醒。
     */
    val imported: Boolean = false,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

/** 分类只提供刚需/弹性的默认值，不决定最终归属。 */
data class Category(
    val id: String,
    val name: String,
    val defaultNeed: NeedType,
    val sortOrder: Int = 0,
    /** 收入分类：只在记收入时可选，不参与三池与日均计算。 */
    val isIncome: Boolean = false
)

enum class IntentStatus { PENDING, CONVERTED, DROPPED }

/** 通知捕获到的收支方向。 */
enum class CaptureKind { EXPENSE, INCOME, REFUND }

enum class CaptureStatus { PENDING, ACCEPTED, IGNORED }

/**
 * 从支付通知里捕获到的一条「待确认」消费。
 *
 * 关键设计：**捕获不等于记账**。
 * 三池模型要求每笔都明确「刚需 / 弹性」，而通知里只有金额和商户，判不出来。
 * 所以通知只落这张待确认表，由用户点确认、选分类和刚需/弹性之后才真正入账。
 *
 * 隐私：只存金额、商户、时间、来源和通知标题，**不存通知全文**，也不联网。
 */
data class Capture(
    val id: String,
    /** 去重指纹：来源包名 + 金额 + 方向 + 商户 */
    val fingerprint: String,
    /** 来源中文名：微信支付 / 支付宝 / 云闪付 */
    val source: String,
    val packageName: String,
    val amountCents: Long,
    val merchant: String = "",
    /** 消费发生日 yyyy-MM-dd（取通知时间） */
    val date: String,
    val capturedAt: Long,
    val kind: CaptureKind = CaptureKind.EXPENSE,
    val title: String = "",
    val status: CaptureStatus = CaptureStatus.PENDING
)

/**
 * 延迟支付缓冲：想买的东西先标记意向，延后到下一个账期扣款。
 *
 * 不占本期基础生活费——这是它存在的全部意义。
 * 约束：targetPeriodId 必须是未来的账期，否则等于本期提前扣款。
 */
data class IntentItem(
    val id: String,
    val title: String,
    val amountCents: Long,
    val categoryId: String = "",
    val createdPeriodId: String,
    /** 计划扣款的账期；空 = 尚未指定 */
    val targetPeriodId: String = "",
    val status: IntentStatus = IntentStatus.PENDING,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

/** 默认分类：id → (名称, 默认刚需/弹性)。 */
object DefaultCategories {
    val SEED: List<Category> = listOf(
        Category("c_meal", "三餐", NeedType.NEED, 0),
        Category("c_commute", "通勤", NeedType.NEED, 1),
        Category("c_daily", "日用", NeedType.NEED, 2),
        Category("c_study", "学习", NeedType.NEED, 3),
        Category("c_phone", "话费", NeedType.NEED, 4),
        Category("c_shop", "网购", NeedType.FLEX, 5),
        Category("c_dine", "聚餐", NeedType.FLEX, 6),
        Category("c_snack", "加餐", NeedType.FLEX, 7),
        Category("c_fun", "娱乐", NeedType.FLEX, 8),
        Category("c_cloth", "服饰", NeedType.FLEX, 9),
        Category("c_other", "其他", NeedType.FLEX, 10)
    )

    /**
     * 收入分类。
     *
     * 收入不进三池：生活费到账已经在「账期」里拆分过了，
     * 再记一笔收入会让同一笔钱被算两次。收入只在流水/报表/日历里出现，
     * 用来回答「这个月到底进账多少、花了多少」。
     */
    val INCOME_SEED: List<Category> = listOf(
        Category("i_allowance", "生活费", NeedType.NEED, 100, isIncome = true),
        Category("i_parttime", "兼职", NeedType.NEED, 101, isIncome = true),
        Category("i_scholarship", "奖学金", NeedType.NEED, 102, isIncome = true),
        Category("i_refund", "退款", NeedType.NEED, 103, isIncome = true),
        Category("i_gift", "礼金", NeedType.NEED, 104, isIncome = true),
        Category("i_other", "其他收入", NeedType.NEED, 105, isIncome = true)
    )

    /** 建库时一次性写入的全部种子。 */
    val ALL: List<Category> = SEED + INCOME_SEED

    fun name(id: String): String = ALL.firstOrNull { it.id == id }?.name ?: "未分类"

    fun isIncome(id: String): Boolean = ALL.firstOrNull { it.id == id }?.isIncome ?: false
}

/** 日期工具：全部基于 yyyy-MM-dd 字符串，零时区风险。 */
object Dates {
    private val FORMAT = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd")

    /**
     * 解析用的严格格式器。
     *
     * 默认的 SMART 解析会把 `2026-02-30` 悄悄修正成 `2026-02-28`，
     * 于是「非法日期」被当成合法日期写进库——这正是 v0.3 闪退的源头之一。
     * 必须用 STRICT + `uuuu`，让非法日期直接失败。
     */
    private val STRICT = java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd")
        .withResolverStyle(java.time.format.ResolverStyle.STRICT)

    fun today(): String = java.time.LocalDate.now().format(FORMAT)

    fun parse(date: String): java.time.LocalDate = java.time.LocalDate.parse(date, STRICT)

    /**
     * 安全解析：格式不对返回 null，绝不抛异常。
     *
     * 读取路径（读库、算快照、聚合报表）**一律走这里**。
     * v0.3 的闪退就是坏日期在 `refresh()` 里抛异常导致的——
     * 界面层崩一次只是白屏，启动路径崩一次就是「再也打不开」。
     */
    fun parseOrNull(date: String): java.time.LocalDate? =
        if (date.length != 10) null
        else runCatching { java.time.LocalDate.parse(date, STRICT) }.getOrNull()

    /** 是否是严格的 yyyy-MM-dd（且是真实存在的日期，如 2026-02-30 会被判否）。 */
    fun isValid(date: String): Boolean = parseOrNull(date) != null

    fun format(date: java.time.LocalDate): String = date.format(FORMAT)

    /** 含首尾的天数；日期不可用时返回 null，交给调用方决定降级策略。 */
    fun daysInclusiveOrNull(start: String, end: String): Int? {
        val s = parseOrNull(start) ?: return null
        val e = parseOrNull(end) ?: return null
        return (java.time.temporal.ChronoUnit.DAYS.between(s, e) + 1).toInt()
    }

    /** 含首尾的天数。日期非法时抛异常——仅供已校验过的调用方使用。 */
    fun daysInclusive(start: String, end: String): Int =
        (java.time.temporal.ChronoUnit.DAYS.between(parse(start), parse(end)) + 1).toInt()

    fun plusDays(date: String, days: Int): String = format(parse(date).plusDays(days.toLong()))

    /** 安全的加天数：日期非法时原样返回。 */
    fun plusDaysOrNull(date: String, days: Int): String? =
        parseOrNull(date)?.let { format(it.plusDays(days.toLong())) }

    fun isBefore(a: String, b: String): Boolean = a < b

    /** 毫秒时间戳 → 本地时区的 yyyy-MM-dd。通知捕获按通知时间归因。 */
    fun fromEpochMillis(ms: Long): String =
        java.time.Instant.ofEpochMilli(ms)
            .atZone(java.time.ZoneId.systemDefault())
            .toLocalDate()
            .format(FORMAT)

    // ---------------- 年月维度 ----------------

    private val YM_FORMAT = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM")

    /** 今天所在的年月，yyyy-MM。 */
    fun currentYearMonth(): String = java.time.LocalDate.now().format(YM_FORMAT)

    /** 从 yyyy-MM-dd 取 yyyy-MM。 */
    fun yearMonthOf(date: String): String = date.take(7)

    /** 从 yyyy-MM-dd 取年份。 */
    fun yearOf(date: String): String = date.take(4)

    /** 年月偏移：2026-12 往前 1 个月 → 2026-11。 */
    fun shiftYearMonth(ym: String, deltaMonths: Long): String =
        java.time.YearMonth.parse(ym, YM_FORMAT).plusMonths(deltaMonths).format(YM_FORMAT)

    /** 该年月的第一天与最后一天。 */
    fun monthRange(ym: String): Pair<String, String> {
        val m = java.time.YearMonth.parse(ym, YM_FORMAT)
        return format(m.atDay(1)) to format(m.atEndOfMonth())
    }

    /** 该年月共多少天。 */
    fun daysInMonth(ym: String): Int = java.time.YearMonth.parse(ym, YM_FORMAT).lengthOfMonth()

    /** 该年月的 1 号是星期几（周一 = 0 … 周日 = 6），用于排日历格子。 */
    fun firstWeekdayOffset(ym: String): Int =
        java.time.YearMonth.parse(ym, YM_FORMAT).atDay(1).dayOfWeek.value - 1

    /** 拼出某年月的某一天：2026-12 + 5 → 2026-12-05。 */
    fun dayOf(ym: String, day: Int): String {
        val m = java.time.YearMonth.parse(ym, YM_FORMAT)
        return format(m.atDay(day.coerceIn(1, m.lengthOfMonth())))
    }
}
