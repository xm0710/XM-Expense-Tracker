package com.xm.expense.domain

/**
 * 四个预算池。账期一到账就按这个切分，互不挪用。
 *
 * ⚠️ **v0.10 起多池预算废弃**：预算模型改为「单一余额 + 吃饭安全底线」（见
 * [FloorBudget]）。本枚举与账期/账单上的池字段仅作为老库列的兼容载体保留，
 * 不再参与任何计算；新写入的账单恒为 [BASE]。
 * 历史值说明：`FLEX` 是 v0.7 及以前的「弹性快乐池」，v8 迁移已把老账单改写成 DAILY。
 */
enum class Pool {
    /** 固定必扣池：确定要花的钱（房租、话费、学费），到账先预留，不参与日常日均。 */
    FIXED,

    /** 基础生存池：吃饭、通勤等刚需。唯一参与「日均」计算的池子，红线。 */
    BASE,

    /** 日常弹性池：奶茶、零食、小额网购。可随手花，独立总额、不摊日均。 */
    DAILY,

    /** 弹性享乐池：大额娱乐冲动消费。前两池没耗尽时不允许优先扣这里。 */
    PLEASURE;

    companion object {
        /**
         * 从库里存的字符串还原。
         *
         * `FLEX` 是 v0.7 及以前的「弹性快乐池」。迁移 SQL 已把老账单改写成 DAILY，
         * 但**不能假设它一定改成了**：旧 JSON 备份、升级中途进程被杀、用户手改过库，
         * 都可能再遇到 FLEX。所以这里做容错映射，未知值一律落到 DAILY ——
         * 宁可归类偏保守，也不能让一个认不出的枚举把账单读成「打不开」。
         */
        fun ofStored(raw: String): Pool = when (raw.trim().uppercase()) {
            "FIXED" -> FIXED
            "BASE" -> BASE
            "PLEASURE" -> PLEASURE
            else -> DAILY
        }
    }
}

/**
 * 刚需 / 弹性标记。
 *
 * v0.10 起不再决定扣款池与拦截规则（底线校验只看「吃饭 / 非吃饭」分类，
 * 见 [FloorBudget.isMeal]），仅作为报表筛选与展示的标签保留：
 * 分类给默认值，逐笔可改。
 */
enum class NeedType { NEED, FLEX }

/**
 * 流水方向。
 *
 * `REFUND` 是 v0.8 加的：**退款不是收入**。
 *
 * 记成收入的话，它会出现在「这个月进账多少」里，把兼职、奖学金那些真收入冲淡；
 * 而它真正该做的是**把当初花掉的那笔额度退回原池**。
 * 所以退款单独一种方向，预算上按负数冲减，统计上单列一行，两边都不串。
 */
enum class BillType {
    EXPENSE,

    INCOME,

    /** 退款/回款：不是收入，冲减余额里的支出（v0.10 起不再挂池）。 */
    REFUND
}

/**
 * 账期：一次生活费到账日 → 下次到账日。
 *
 * 不用自然月：生活费不一定 1 号到账。
 * v0.10 起账期只承载三件与预算有关的事：**到账总额（余额的来源）**、
 * **起止日期（剩余天数 → 安全底线）**、**每日吃饭保底（底线的单价）**。
 * 四个池金额字段仅作老库列兼容保留，新账期恒写 0，不参与计算。
 */
data class Period(
    val id: String,
    val name: String,
    /** yyyy-MM-dd，含 */
    val startDate: String,
    /** yyyy-MM-dd，含（即下次到账日的前一天或当天，由用户填） */
    val endDate: String,
    /** 到账总额（分）。余额的来源：余额 = 到账 − 已计入支出。 */
    val incomeCents: Long,
    /** 遗留列：多池废弃后新账期恒写 0，仅作老库兼容。 */
    val fixedCents: Long = 0L,
    /** 遗留列：多池废弃后新账期恒写 0，仅作老库兼容。 */
    val baseCents: Long = 0L,
    /**
     * 遗留列：多池废弃后新账期恒写 0，仅作老库兼容。
     *
     * 库里仍保留 `flex_cents` 老列不删（只 ALTER 不 DROP）。
     */
    val dailyCents: Long = 0L,
    /** 遗留列：多池废弃后新账期恒写 0，仅作老库兼容。 */
    val pleasureCents: Long = 0L,
    /**
     * **每日吃饭保底**（分/天），可配置，默认 2500 = 25 元/天。
     *
     * v0.10 起这是预算模型里唯一的金额参数：
     * **吃饭安全底线 = 剩余天数（含今天）× 本值**（见 [FloorBudget]）。
     * v0.7–v0.9 时代它曾身兼「红色拦截保底线」与「吃饭最低档」两个旧身份，
     * 那两套拦截/档位逻辑已随多池一并废弃。
     */
    val floorDailyCents: Long = 2500L,
    /**
     * **本期还需要吃饭的天数**（v0.29.4）。0 = 自动，等于「剩余天数（含今天）」。
     *
     * 为什么要它：剩余天数是日历算出来的，但「还要花钱吃饭的天」不是——
     * 放假回家、军训、连吃食堂囤的泡面，都会让实际天数比日历天数少。
     * 硬用剩余天数会把底线估高，可自由支配被压成负数，用户只能反过来把保底调低，
     * 那就把「每顿饭要留多少钱」这个基准也污染了。
     *
     * 只影响 `安全底线` / `每日可花`，不影响余额、已计入支出与到账。
     */
    val floorDaysOverride: Int = 0,
    /**
     * **这个手动天数是哪一天设的**（v0.31，`yyyy-MM-dd`；空 = 没记 / 老数据）。
     *
     * 用户原话：「首页余额的吃饭保底手填单价应该每天自动减一，吓我一跳，我说怎么天天负债」。
     * 以前 [floorDaysOverride] 是个死数：12-13 填了「还要吃 14 天」，到了 12-16 它还是 14 天，
     * 安全底线不降，可余额天天被吃饭扣——可自由支配就越扣越负。
     *
     * 现在口径：**填的是「从设定那天起还要吃几天」，每过一天自动减 1**。
     * 设定当天 = N，次日 N−1……减到 0 就按 0 天算（不再预留饭钱），但仍算手动
     * （不会悄悄跳回「剩余天数」，不然底线会突然涨一大截）。
     */
    val floorDaysSetOn: String = "",
    /**
     * 遗留列：吃饭「吃好档」（v0.7–v0.9 双档位），v0.10 起废弃，新账期恒写 0。
     */
    val mealTargetDailyCents: Long = 0L,
    /**
     * 遗留列：黄色预警阈值（v0.5–v0.9 三级提醒），v0.10 起废弃。
     */
    val warnFlexRatio: Int = 70,
    /** 遗留列：连续超支天数（v0.5–v0.9 三级提醒），v0.10 起废弃。 */
    val orangeStreakDays: Int = 2,
    /** 备注模板：新建账单时预填，空 = 不用模板。 */
    val noteTemplate: String = "",
    /** 配置从哪个账期继承来的（仅用于「沿用自 X」提示，不影响计算）。 */
    val configFromPeriodId: String = "",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
) {
    /** 遗留兼容：四池合计（多池废弃后新账期恒为 0）。 */
    val allocated: Long get() = fixedCents + baseCents + dailyCents + pleasureCents

    /** 遗留兼容：到账 − 四池。多池废弃后等于到账全额。 */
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
        incomeCents > 0 && fixedCents >= 0 && baseCents >= 0 &&
            dailyCents >= 0 && pleasureCents >= 0 &&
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
    /**
     * 实际扣款来源（遗留列）。
     *
     * v0.10 起多池废弃：所有支出都从同一个余额扣，本字段不再参与任何计算，
     * 新写入恒为 [Pool.BASE]；老库列 NOT NULL，保留写入以兼容。
     */
    val pool: Pool = Pool.BASE,
    val note: String = "",
    /**
     * 自定义标签，逗号分隔（如 `请客,可报销`）。
     *
     * 为什么不用一张 bill_tags 关联表：标签是**贴着这一笔的备注**，
     * 不是需要跨账单聚合的实体——用不上联表查询、也用不上标签自己的属性。
     * 一个字段就够，且升级迁移只是加一列，不会碰到历史数据。
     *
     * 存归一化之后的形态（见 [Tags.normalize]）：去空格、去重、限量，
     * 保证「请客」「请客 」不会变成两个标签。
     */
    val tags: String = "",
    /**
     * 遗留列：v0.10 起破防体系废弃（底线校验改为「触线确认」，确认结果不落库），
     * 新写入恒 false / 空串；历史破防标记只在流水里作为展示保留。
     */
    val isBreach: Boolean = false,
    val breachReason: String = "",
    /**
     * 是否由「导入账单」写入。
     *
     * 导入的是**历史事实**，不是本账期的预算决策：把它算进余额会瞬间把
     * 生活费扣穿，用户会以为 App 算错了。
     * 所以导入的账单默认只出现在流水/报表/日历，不参与余额与底线（见 [FloorBudget]）。
     */
    val imported: Boolean = false,

    // ---- v0.5 记账口径 ----

    /**
     * 不计入本账期（报销 / 垫付 / 他人代付 / 一次性支出）。
     *
     * 语义边界要拎清：**钱确实从账户出去了，所以流水里留着**，
     * 但它不算进本账期的支出合计、趋势、饼图，也不扣余额（见 [FloorBudget]）。
     * 只影响「统计」，不影响「记录」——记账应用最忌讳把用户记过的东西藏起来。
     *
     * 数据层 v0.5 就有这一列且计算层一直在过滤，**但记账界面到 v0.8 才给勾选框**：
     * 之前用户根本没法设置它，这个能力等于不存在。
     */
    val excludedFromPeriod: Boolean = false,
    /** 排除原因：已报销 / 待报销 / 他人代付 / 一次性支出。自由文本，见 [ExcludeReasons]。 */
    val excludeReason: String = "",
    /** 付款账户（花呗、银行卡……）；空 = 未指定，不参与账户余额计算。 */
    val accountId: String = "",
    /** 结算状态：花呗这类负债账户消费为 PENDING，还款后置 SETTLED。 */
    val settleStatus: SettleStatus = SettleStatus.SETTLED,
    /** 被哪次还款结算；删除还款时据此回滚为 PENDING。 */
    val repaymentId: String = "",
    /** 报销收入指向的原支出 id。 */
    val reimburseRefId: String = "",
    /**
     * 退款指向的原消费账单 id。
     *
     * 决定这笔钱退回哪个池：**匹配到原单就退回原单的池**（原路返回），
     * 匹配不上（订单缺失、原账单被删）就归弹性享乐池——
     * 绝不能归基础生存池，否则「退款」会变成偷偷给伙食费加额度。
     */
    val refundOfBillId: String = "",
    /** 交易订单号：导入去重的唯一键，同时用于「重复导入全部跳过」。 */
    val sourceOrderNo: String = "",
    /** 导入批次 id：用于「撤销本次导入」。 */
    val importBatchId: String = "",
    /** 精确时间 `yyyy-MM-dd HH:mm:ss`；[date] 仍是唯一归因日，这个只用于同日排序与展示。 */
    val dateTime: String = "",
    /** 导入时日期不在所属账期区间内（兜底塞入），用于提示与排查，不参与计算。 */
    val periodMismatch: Boolean = false,

    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

/** 结算状态：花呗这类「消费挂账、还款结算」的账户专用。 */
enum class SettleStatus {
    /** 已消费未还款：欠款已形成，预算池已受影响。 */
    PENDING,

    /** 已结算：对应还款已发生。 */
    SETTLED
}

/** 排除原因的固定选项（自由文本仍可写别的，这四项是常用。 */
object ExcludeReasons {
    const val REIMBURSED = "已报销"
    const val PENDING_REIMBURSE = "待报销"
    const val PAID_BY_OTHER = "他人代付"
    const val ONE_OFF = "一次性支出"

    val ALL = listOf(REIMBURSED, PENDING_REIMBURSE, PAID_BY_OTHER, ONE_OFF)
}

/**
 * 账单标签的解析与归一化。
 *
 * 输入来源有两个：用户手打（可能带空格、全角逗号、顿号、井号），
 * 以及点「常用标签」芯片（会把已有标签塞回来）。两条路都进这里，
 * 落库的永远是同一种形态，否则屏幕上会出现 `请客`、`请客 `、`#请客` 三种写法。
 */
object Tags {

    /** 导入低置信账单的系统保留标签；用户显式保存编辑后自动移除。 */
    const val REVIEW = "待核对"

    /** 单个标签最长字符数。再长就不是标签，是备注了。 */
    const val MAX_LEN = 12

    /** 一笔账单最多挂几个标签。超过就是没重点，反而搜不出来。 */
    const val MAX_COUNT = 6

    private val SEPARATORS = Regex("""[,，、;；\s#]+""")

    /** 拆分 + 去空 + 截断 + 去重（保持输入顺序）。 */
    fun list(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        val out = LinkedHashSet<String>()
        for (part in raw.split(SEPARATORS)) {
            val t = part.trim().take(MAX_LEN)
            if (t.isNotEmpty()) out += t
            if (out.size >= MAX_COUNT) break
        }
        return out.toList()
    }

    /** 落库形态：`,` 连接。空输入 → 空串（不是空白字符串）。 */
    fun normalize(raw: String): String = list(raw).joinToString(",")

    /** 展示形态：带 # 前缀，用空格隔开。 */
    fun display(raw: String): String = list(raw).joinToString(" ") { "#$it" }

    /** 点一下芯片：已有就删掉，没有就加上（受 [MAX_COUNT] 限制）。 */
    fun toggle(raw: String, tag: String): String {
        val t = tag.trim().take(MAX_LEN)
        if (t.isEmpty()) return normalize(raw)
        val cur = list(raw).toMutableList()
        if (!cur.remove(t) && cur.size < MAX_COUNT) cur += t
        return cur.joinToString(",")
    }
}

/** 账户类型：资产（余额、银行卡）/ 负债（花呗、白条、信用卡）。 */
enum class AccountKind {
    /** 正数 = 可用余额。 */
    ASSET,

    /** 正数 = 欠款。 */
    LIABILITY
}

/**
 * 账户。
 *
 * 为什么有它：花呗消费当场看不出钱少了，等到还款那天才肉疼。
 * 把「消费挂账」和「还款结算」拆成两件事，才不会出现「本期支出 456 却显示还了 354.85」这种账。
 *
 * 余额不落冗余字段，实时由流水算（见 [Ledger]）：多存一份余额就多一处会不一致的地方。
 */
data class Account(
    val id: String,
    val name: String,
    val kind: AccountKind = AccountKind.ASSET,
    /** 期初余额；负债账户表示期初欠款。 */
    val initialCents: Long = 0L,
    val sortOrder: Int = 0,
    val archived: Boolean = false,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

/**
 * 一次还款。
 *
 * **还款本身不是支出**——钱是还欠款，不是新消费。把它算进支出会让本期金额凭空涨一截，
 * 而且下个月导入上期账单时会再算一次，重复计数。
 */
data class Repayment(
    val id: String,
    val periodId: String,
    /** 被还的负债账户。 */
    val accountId: String,
    val date: String,
    val amountCents: Long,
    /** 还款额 − 被结算消费合计。只还最低、含分期手续费时不为 0。 */
    val diffCents: Long = 0L,
    /** 差额原因：最低还款 / 分期手续费 / 上期尾款。 */
    val diffReason: String = "",
    val note: String = "",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
) {
    /** 差额是否为「多还」——多还的部分其实是预付下期，提示文案要不一样。 */
    val isOverpaid: Boolean get() = diffCents > 0L
}

/** 分类规则的适用方向：支出规则和收入规则不混用。 */
enum class RuleDirection { EXPENSE, INCOME }

/**
 * 关键词 → 分类 的映射规则。
 *
 * v0.4 把映射写死在代码里，害处很直接：用户永远改不了，且匹配顺序靠源码顺序，
 * 「库迪咖啡」会被「咖啡」抢先判成刚需三餐。所以搬进表、给显式优先级：
 * **priority 小的先匹配**，先写具体词，再写泛词。
 */
data class CategoryRule(
    val id: String,
    val keyword: String,
    val categoryId: String,
    val needType: NeedType = NeedType.NEED,
    val pool: Pool = Pool.BASE,
    val direction: RuleDirection = RuleDirection.EXPENSE,
    /** 越小越先匹配。具体词（库迪咖啡）必须小于泛词（咖啡）。 */
    val priority: Int = 100,
    val enabled: Boolean = true,
    /** 内置规则：用户可停用，但重置时能恢复。 */
    val builtin: Boolean = true,
    /** 命中次数：「记住这笔」时用来判断哪条规则更该保留。 */
    val hitCount: Int = 0,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

/**
 * 一次导入的批次记录。
 *
 * 存在的唯一目的：**能撤销**。导入最怕「手滑选了错文件」，而一次性写进去几百笔
 * 靠人手删是灾难。按 batchId 一条 DELETE 就全撤了。
 */
data class ImportBatch(
    val id: String,
    val fileName: String,
    /** wxpay / alipay / appcsv / unknown */
    val sourceKind: String,
    /** 表头在第几行（1-based），排查「没找到表头」时第一眼要看这个。 */
    val headerRow: Int = 0,
    val totalRows: Int = 0,
    val importedRows: Int = 0,
    val skipZero: Int = 0,
    val skipDup: Int = 0,
    val skipClosed: Int = 0,
    val skipOther: Int = 0,
    val expenseCents: Long = 0L,
    val incomeCents: Long = 0L,
    val periodId: String = "",
    val undone: Boolean = false,
    val createdAt: Long = 0L
)

enum class DocKind { ANNOUNCEMENT, HELP }

/**
 * 本地 Markdown 长文：更新公告、帮助说明。
 *
 * 存 md 原文而不是渲染结果：渲染规则会变（字号、深浅色），原文不该跟着变。
 * 也不存 HTML——HTML 一旦能存进来，就等于给 XSS 开了门。
 */
data class DocPage(
    val id: String,
    val kind: DocKind = DocKind.ANNOUNCEMENT,
    val title: String,
    val bodyMd: String = "",
    /** 归属版本，如 v0.5；用于幂等写入与「这条公告看过没」。 */
    val versionTag: String = "",
    val sortOrder: Int = 0,
    val isRead: Boolean = false,
    val publishedAt: Long = 0L,
    val updatedAt: Long = 0L
)

/** 分类只提供刚需/弹性的默认值，不决定最终归属。 */
data class Category(
    val id: String,
    val name: String,
    val defaultNeed: NeedType,
    val sortOrder: Int = 0,
    /** 收入分类：只在记收入时可选；生活费不重复计、其他收入计入余额。 */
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
    val status: CaptureStatus = CaptureStatus.PENDING,
    /**
     * 交易单号（v0.29.0）——**这一笔的身份，不再只是指纹里的一小段**。
     *
     * 详情页读到就写在这里，并受 `(package_name, order_no)` 唯一索引保护：
     * 同一笔无论被通知、结果页、详情页读到几次，库里只可能有一行。
     * 空串 = 没读到（通知占位就是这个状态）。
     */
    val orderNo: String = "",
    /** 真实支付时刻（毫秒）。0 = 没读到，只有 [capturedAt] 这个「读到的时间」。 */
    val paidAt: Long = 0L,
    /** [paidAt] 的出处，见 [TIME_DETAIL] / [TIME_ASSUMED]。 */
    val paidAtSource: String = "",
    /** 商户全称（详情页「商户全称 / 收款方全称」）；[merchant] 仍然是展示用的那个。 */
    val merchantFull: String = "",
    /**
     * 是不是「通知占位」：通知先到、只记了金额和到达时间，等详情页来补全。
     *
     * 占位行**不许直接入账**——它的时间、商户、单号都还不准。
     * 详情页那条到了会就地把这一行升级掉，所以用户在待核对里看不到两份。
     */
    val placeholder: Boolean = false,
    /**
     * 页面指纹（v0.29.1，见 [PageMark]）：这一笔是从**哪一页**读出来的。
     *
     * 同一页被读几枪、或用户退出去又切回来重读，指纹一模一样，入库时直接判重。
     * 空串 = 不是读屏来的（通知那条没有「页面」这个概念）。
     */
    val pageMark: String = ""
) {
    /**
     * 是否来自**无障碍读屏**（账单详情页 / 支付结果页），而不是通知。
     *
     * 靠标题前缀判断，是为了不再加一个数据库列：这一位只影响入库时的取舍
     * （详情页那条比通知那条准，见 [com.xm.expense.data.Repository.insertCaptureIfNew]），
     * 不参与任何账本口径，没必要为它改表结构。
     */
    val fromScreen: Boolean
        get() = title.startsWith(TITLE_SCREEN_PREFIX)

    companion object {
        /** 无障碍捕获的标题前缀，服务端与仓库共用同一个字面量。 */
        const val TITLE_SCREEN_PREFIX = "无障碍捕获"

        /** paidAt 来自详情页上的「支付时间 / 交易时间」——这是唯一准的那个。 */
        const val TIME_DETAIL = "detail"

        /** paidAt 只知道日期、时刻是按 00:00 兜的（结果页常见）。 */
        const val TIME_ASSUMED = "assumed"
    }
}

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
        Category("c_other", "其他", NeedType.FLEX, 10),
        // v0.9 饮品四分：咖啡/奶茶/饮料走日常弹性，水是刚需进基础生存池。
        // 拆出来的原因：拿铁 8.9 混进三餐会把吃饭红线撑虚高，直饮水混进日用
        // 又让「家里交的水费」和「喝的水」分不开。口径见需求文档第十节。
        Category("c_coffee", "咖啡", NeedType.FLEX, 11),
        Category("c_milktea", "奶茶", NeedType.FLEX, 12),
        Category("c_drink", "饮料", NeedType.FLEX, 13),
        Category("c_water", "水", NeedType.NEED, 14)
    )

    /**
     * 收入分类。
     *
     * 生活费对应账期里的「到账总额」，不重复进余额；
     * 其他收入（兼职、奖学金、礼金、其他收入）会计入余额（v0.32）。
     * 所有收入仍进流水/报表/日历，用来回答「这个月到底进账多少、花了多少」。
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

/**
 * 账期配置的修改留痕（v0.9）。
 *
 * 「预算为什么变了」必须能回答：改了哪个字段、从多少改成多少、什么时候改的。
 * 值统一存字符串——金额是元、日期是 yyyy-MM-dd、比例是整数，字段名说明一切。
 */
data class ConfigLogEntry(
    val id: String,
    val periodId: String,
    val field: String,
    val oldValue: String,
    val newValue: String,
    val changedAt: Long
)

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

    /**
     * 详情页上的「日期 + 时刻」拼成毫秒时间戳（v0.29.0）。
     *
     * `2026-12-09` + `19:25:44` → 那一秒的真实时刻。任一不可解析就返回 0，
     * 由调用方退回「只知道日期」的口径——**绝不拿 00:00 冒充真实时间**。
     */
    fun epochOfOrZero(date: String, time: String): Long {
        val d = parseOrNull(date) ?: return 0L
        val t = runCatching { java.time.LocalTime.parse(time.trim()) }.getOrNull() ?: return 0L
        return d.atTime(t).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    }

    /** 毫秒时间戳 → 本地时区的 HH:mm:ss（展示用）。 */
    fun timeOf(ms: Long): String =
        java.time.Instant.ofEpochMilli(ms)
            .atZone(java.time.ZoneId.systemDefault())
            .toLocalTime()
            .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"))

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
