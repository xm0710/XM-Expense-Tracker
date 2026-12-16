package com.xm.expense.data

import android.content.ContentValues
import android.content.Context
import com.xm.expense.domain.Account
import com.xm.expense.domain.AccountKind
import com.xm.expense.domain.Bill
import com.xm.expense.domain.ConfigLogEntry
import com.xm.expense.domain.BillType
import com.xm.expense.domain.Capture
import com.xm.expense.domain.CaptureKind
import com.xm.expense.domain.CaptureStatus
import com.xm.expense.domain.Category
import com.xm.expense.domain.CategoryRule
import com.xm.expense.domain.Dates
import com.xm.expense.domain.DocKind
import com.xm.expense.domain.DocPage
import com.xm.expense.domain.FixedItem
import com.xm.expense.domain.ImportBatch
import com.xm.expense.domain.IntentItem
import com.xm.expense.domain.IntentStatus
import com.xm.expense.domain.NeedType
import com.xm.expense.domain.PageMark
import com.xm.expense.domain.Period
import com.xm.expense.domain.Pool
import com.xm.expense.domain.Repayment
import com.xm.expense.domain.RuleDirection
import com.xm.expense.domain.SettleStatus
import com.xm.expense.domain.Tags
import java.util.UUID

/** 账本读写：全部走本地 SQLite，无网络。 */
class Repository(context: Context) {

    private val helper = DbHelper(context.applicationContext)

    private fun now() = System.currentTimeMillis()

    private fun newId(prefix: String) = "$prefix-${UUID.randomUUID()}"

    // ---------------- 账期 ----------------

    /**
     * 新建账期（v0.10）：只有到账总额、起止日期、每日吃饭保底。
     * 四个池金额列仍写入（老库列 NOT NULL），但恒为 0，不参与任何计算。
     */
    fun insertPeriod(
        name: String,
        startDate: String,
        endDate: String,
        incomeCents: Long,
        /** 每日吃饭保底（分/天）：安全底线 = 剩余天数 × 本值。 */
        floorDailyCents: Long,
        noteTemplate: String = "",
        configFromPeriodId: String = ""
    ): Period {
        val p = Period(
            id = newId("p"),
            name = name,
            startDate = startDate,
            endDate = endDate,
            incomeCents = incomeCents,
            fixedCents = 0L,
            baseCents = 0L,
            dailyCents = 0L,
            pleasureCents = 0L,
            floorDailyCents = floorDailyCents,
            noteTemplate = noteTemplate,
            configFromPeriodId = configFromPeriodId,
            createdAt = now(),
            updatedAt = now()
        )
        helper.writableDatabase.insertOrThrow("periods", null, periodValues(p))
        return p
    }

    fun updatePeriod(p: Period) {
        helper.writableDatabase.update(
            "periods", periodValues(p.copy(updatedAt = now())),
            "id = ?", arrayOf(p.id)
        )
    }

    fun deletePeriod(id: String) {
        helper.writableDatabase.delete("periods", "id = ?", arrayOf(id))
    }

    fun periods(): List<Period> {
        val out = mutableListOf<Period>()
        helper.readableDatabase.rawQuery(
            "SELECT * FROM periods ORDER BY start_date DESC", null
        ).use { c ->
            while (c.moveToNext()) out += readPeriod(c)
        }
        return out
    }

    fun period(id: String): Period? {
        if (id.isBlank()) return null
        helper.readableDatabase.rawQuery(
            "SELECT * FROM periods WHERE id = ?", arrayOf(id)
        ).use { c -> return if (c.moveToNext()) readPeriod(c) else null }
    }

    private fun periodValues(p: Period) = ContentValues().apply {
        put("id", p.id)
        put("name", p.name)
        put("start_date", p.startDate)
        put("end_date", p.endDate)
        put("income_cents", p.incomeCents)
        put("fixed_cents", p.fixedCents)
        put("base_cents", p.baseCents)
        // 老列 flex_cents 继续写「日常弹性」的值：万一哪天要回退到旧版本，
        // 旧版还能读到一个合理的弹性额度，而不是 0。
        put("flex_cents", p.dailyCents)
        put("daily_cents", p.dailyCents)
        put("pleasure_cents", p.pleasureCents)
        put("floor_daily_cents", p.floorDailyCents)
        put("floor_days_override", p.floorDaysOverride)
        put("floor_days_set_on", p.floorDaysSetOn)
        put("meal_target_daily_cents", p.mealTargetDailyCents)
        put("warn_flex_ratio", p.warnFlexRatio)
        put("orange_streak_days", p.orangeStreakDays)
        put("note_template", p.noteTemplate)
        put("config_from_period_id", p.configFromPeriodId)
        put("created_at", p.createdAt)
        put("updated_at", p.updatedAt)
    }

    /**
     * 读一行账期。
     *
     * 每一列都单独兜底：任何一列读不到都退化成安全默认值，
     * 绝不让一条脏数据把整个 App 拖崩——v0.3 的闪退就是从这里开始的。
     * 池金额列读上来仅作展示兼容，计算层（FloorBudget）不使用。
     */
    private fun readPeriod(c: android.database.Cursor) = Period(
        id = c.str("id"),
        name = c.str("name"),
        startDate = c.str("start_date"),
        endDate = c.str("end_date"),
        incomeCents = c.long("income_cents"),
        fixedCents = c.long("fixed_cents"),
        baseCents = c.long("base_cents"),
        // 兜底读老列：理论上迁移已经抄过值，但列缺失时退回 flex_cents 比读成 0 安全——
        // 显示「弹性 0 元」会让用户以为额度被吃光，那比报错还吓人。
        dailyCents = c.long("daily_cents", c.long("flex_cents")),
        pleasureCents = c.long("pleasure_cents", 0L),
        floorDailyCents = c.long("floor_daily_cents", 2500L).coerceAtLeast(1L),
        // 0 = 自动算（等于剩余天数）。缺失列/脏值一律退回自动，宁可保守也不要凭空缩预算。
        floorDaysOverride = c.int("floor_days_override", 0).coerceIn(0, 400),
        // v0.31：手填天数的设定日（yyyy-MM-dd）。空 = 老数据没记，按「今天设的」处理。
        floorDaysSetOn = c.str("floor_days_set_on").takeIf { Dates.isValid(it) }.orEmpty(),
        // 0 = 未启用；不 coerceAtLeast(1)，否则「没设」会变成「1 分/天」
        mealTargetDailyCents = c.long("meal_target_daily_cents", 0L).coerceAtLeast(0L),
        warnFlexRatio = c.int("warn_flex_ratio", 70).coerceIn(1, 100),
        orangeStreakDays = c.int("orange_streak_days", 2).coerceAtLeast(1),
        noteTemplate = c.str("note_template"),
        configFromPeriodId = c.str("config_from_period_id"),
        createdAt = c.long("created_at"),
        updatedAt = c.long("updated_at")
    )

    private fun android.database.Cursor.str(col: String): String =
        runCatching { getString(getColumnIndexOrThrow(col)) ?: "" }.getOrDefault("")

    private fun android.database.Cursor.long(col: String, fallback: Long = 0L): Long =
        runCatching { getLong(getColumnIndexOrThrow(col)) }.getOrDefault(fallback)

    private fun android.database.Cursor.int(col: String, fallback: Int = 0): Int =
        runCatching { getInt(getColumnIndexOrThrow(col)) }.getOrDefault(fallback)

    private fun android.database.Cursor.bool(col: String, fallback: Boolean = false): Boolean =
        runCatching { getInt(getColumnIndexOrThrow(col)) == 1 }.getOrDefault(fallback)

    // ---------------- 账单 ----------------

    fun insertBill(
        periodId: String,
        date: String,
        amountCents: Long,
        categoryId: String,
        needType: NeedType,
        pool: Pool,
        note: String = "",
        tags: String = "",
        isBreach: Boolean = false,
        breachReason: String = "",
        type: BillType = BillType.EXPENSE,
        imported: Boolean = false,
        excludedFromPeriod: Boolean = false,
        excludeReason: String = "",
        accountId: String = "",
        settleStatus: SettleStatus = SettleStatus.SETTLED,
        repaymentId: String = "",
        reimburseRefId: String = "",
        refundOfBillId: String = "",
        sourceOrderNo: String = "",
        importBatchId: String = "",
        dateTime: String = "",
        periodMismatch: Boolean = false
    ): Bill {
        val b = Bill(
            id = newId("b"),
            periodId = periodId,
            date = date,
            amountCents = amountCents,
            categoryId = categoryId,
            type = type,
            needType = needType,
            pool = pool,
            note = note,
            tags = Tags.normalize(tags),
            isBreach = isBreach,
            breachReason = breachReason,
            imported = imported,
            excludedFromPeriod = excludedFromPeriod,
            excludeReason = excludeReason,
            accountId = accountId,
            settleStatus = settleStatus,
            repaymentId = repaymentId,
            reimburseRefId = reimburseRefId,
            refundOfBillId = refundOfBillId,
            sourceOrderNo = sourceOrderNo,
            importBatchId = importBatchId,
            dateTime = dateTime,
            periodMismatch = periodMismatch,
            createdAt = now(),
            updatedAt = now()
        )
        helper.writableDatabase.insertOrThrow("bills", null, billValues(b))
        return b
    }

    /** 批量写入导入的账单：一次事务，要么全进要么全不进。 */
    fun insertBills(bills: List<Bill>) {
        if (bills.isEmpty()) return
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            for (b in bills) {
                db.insertOrThrow(
                    "bills", null,
                    billValues(b.copy(createdAt = now(), updatedAt = now()))
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun updateBill(b: Bill) {
        helper.writableDatabase.update(
            "bills", billValues(b.copy(updatedAt = now())), "id = ?", arrayOf(b.id)
        )
    }

    fun deleteBill(id: String) {
        helper.writableDatabase.delete("bills", "id = ?", arrayOf(id))
    }

    fun bills(periodId: String): List<Bill> {
        val out = mutableListOf<Bill>()
        if (periodId.isBlank()) return out
        helper.readableDatabase.rawQuery(
            "SELECT * FROM bills WHERE period_id = ? ORDER BY date DESC, created_at DESC",
            arrayOf(periodId)
        ).use { c ->
            while (c.moveToNext()) out += readBill(c)
        }
        return out
    }

    fun allBills(): List<Bill> {
        val out = mutableListOf<Bill>()
        helper.readableDatabase.rawQuery(
            "SELECT * FROM bills ORDER BY date DESC, created_at DESC", null
        ).use { c ->
            while (c.moveToNext()) out += readBill(c)
        }
        return out
    }

    private fun billValues(b: Bill) = ContentValues().apply {
        put("id", b.id)
        put("period_id", b.periodId)
        put("date", b.date)
        put("amount_cents", b.amountCents)
        put("category_id", b.categoryId)
        put("type", b.type.name)
        put("need_type", b.needType.name)
        put("pool", b.pool.name)
        put("note", b.note)
        put("tags", Tags.normalize(b.tags))
        put("is_breach", if (b.isBreach) 1 else 0)
        put("breach_reason", b.breachReason)
        put("imported", if (b.imported) 1 else 0)
        put("excluded_from_period", if (b.excludedFromPeriod) 1 else 0)
        put("exclude_reason", b.excludeReason)
        put("account_id", b.accountId)
        put("settle_status", b.settleStatus.name)
        put("repayment_id", b.repaymentId)
        put("reimburse_ref_id", b.reimburseRefId)
        put("refund_of_bill_id", b.refundOfBillId)
        put("source_order_no", b.sourceOrderNo)
        put("import_batch_id", b.importBatchId)
        put("date_time", b.dateTime)
        put("period_mismatch", if (b.periodMismatch) 1 else 0)
        put("created_at", b.createdAt)
        put("updated_at", b.updatedAt)
    }

    private fun readBill(c: android.database.Cursor) = Bill(
        id = c.getString(c.getColumnIndexOrThrow("id")),
        periodId = c.getString(c.getColumnIndexOrThrow("period_id")),
        date = c.getString(c.getColumnIndexOrThrow("date")),
        amountCents = c.getLong(c.getColumnIndexOrThrow("amount_cents")),
        categoryId = c.getString(c.getColumnIndexOrThrow("category_id")),
        type = runCatching {
            BillType.valueOf(c.getString(c.getColumnIndexOrThrow("type")))
        }.getOrDefault(BillType.EXPENSE),
        needType = runCatching {
            NeedType.valueOf(c.getString(c.getColumnIndexOrThrow("need_type")))
        }.getOrDefault(NeedType.NEED),
        // 用 ofStored 而不是 valueOf：旧库、旧 JSON 里还可能有 'FLEX'，
        // valueOf 会在启动路径抛 IllegalArgumentException —— 那是「打不开」级别的事故。
        pool = Pool.ofStored(c.str("pool").ifBlank { Pool.BASE.name }),
        note = c.getString(c.getColumnIndexOrThrow("note")) ?: "",
        // 同 imported：老库升级失败时这列可能不存在，读不到就当没有标签
        tags = c.str("tags"),
        isBreach = c.getInt(c.getColumnIndexOrThrow("is_breach")) == 1,
        breachReason = c.getString(c.getColumnIndexOrThrow("breach_reason")) ?: "",
        // 老库升级失败时这一列可能不存在，读不到就按「非导入」处理，绝不崩
        imported = runCatching {
            c.getInt(c.getColumnIndexOrThrow("imported")) == 1
        }.getOrDefault(false),
        excludedFromPeriod = c.bool("excluded_from_period"),
        excludeReason = c.str("exclude_reason"),
        accountId = c.str("account_id"),
        settleStatus = runCatching {
            SettleStatus.valueOf(c.getString(c.getColumnIndexOrThrow("settle_status")))
        }.getOrDefault(SettleStatus.SETTLED),
        repaymentId = c.str("repayment_id"),
        refundOfBillId = c.str("refund_of_bill_id"),
        reimburseRefId = c.str("reimburse_ref_id"),
        sourceOrderNo = c.str("source_order_no"),
        importBatchId = c.str("import_batch_id"),
        dateTime = c.str("date_time"),
        periodMismatch = c.bool("period_mismatch"),
        createdAt = c.getLong(c.getColumnIndexOrThrow("created_at")),
        updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at"))
    )

    // ---------------- 固定必扣条目（遗留） ----------------

    /**
     * 必扣池条目随多池废弃（v0.10）。表与历史数据保留，仅不再被界面使用；
     * 只保留只读查询供排查，不再提供覆盖写入。
     */
    fun fixedItems(periodId: String): List<FixedItem> {
        val out = mutableListOf<FixedItem>()
        if (periodId.isBlank()) return out
        helper.readableDatabase.rawQuery(
            "SELECT * FROM fixed_items WHERE period_id = ? ORDER BY sort_order ASC",
            arrayOf(periodId)
        ).use { c ->
            while (c.moveToNext()) {
                out += FixedItem(
                    id = c.getString(c.getColumnIndexOrThrow("id")),
                    periodId = c.getString(c.getColumnIndexOrThrow("period_id")),
                    name = c.getString(c.getColumnIndexOrThrow("name")),
                    amountCents = c.getLong(c.getColumnIndexOrThrow("amount_cents")),
                    sortOrder = c.getInt(c.getColumnIndexOrThrow("sort_order")),
                    createdAt = c.getLong(c.getColumnIndexOrThrow("created_at"))
                )
            }
        }
        return out
    }

    // ---------------- 分类 ----------------

    fun categories(): List<Category> {
        val out = mutableListOf<Category>()
        helper.readableDatabase.rawQuery(
            "SELECT * FROM categories ORDER BY sort_order ASC", null
        ).use { c ->
            while (c.moveToNext()) {
                out += Category(
                    id = c.getString(c.getColumnIndexOrThrow("id")),
                    name = c.getString(c.getColumnIndexOrThrow("name")),
                    defaultNeed = runCatching {
                        NeedType.valueOf(c.getString(c.getColumnIndexOrThrow("default_need")))
                    }.getOrDefault(NeedType.NEED),
                    sortOrder = c.getInt(c.getColumnIndexOrThrow("sort_order")),
                    isIncome = runCatching {
                        c.getInt(c.getColumnIndexOrThrow("is_income")) == 1
                    }.getOrDefault(false)
                )
            }
        }
        return out
    }

    // ---------------- 意向缓冲 ----------------

    fun insertIntent(
        title: String,
        amountCents: Long,
        categoryId: String,
        createdPeriodId: String,
        targetPeriodId: String
    ): IntentItem {
        val it = IntentItem(
            id = newId("i"),
            title = title,
            amountCents = amountCents,
            categoryId = categoryId,
            createdPeriodId = createdPeriodId,
            targetPeriodId = targetPeriodId,
            status = IntentStatus.PENDING,
            createdAt = now(),
            updatedAt = now()
        )
        helper.writableDatabase.insertOrThrow("intents", null, intentValues(it))
        return it
    }

    fun updateIntent(item: IntentItem) {
        helper.writableDatabase.update(
            "intents", intentValues(item.copy(updatedAt = now())), "id = ?", arrayOf(item.id)
        )
    }

    fun deleteIntent(id: String) {
        helper.writableDatabase.delete("intents", "id = ?", arrayOf(id))
    }

    fun intents(): List<IntentItem> {
        val out = mutableListOf<IntentItem>()
        helper.readableDatabase.rawQuery(
            "SELECT * FROM intents ORDER BY created_at DESC", null
        ).use { c ->
            while (c.moveToNext()) {
                out += IntentItem(
                    id = c.getString(c.getColumnIndexOrThrow("id")),
                    title = c.getString(c.getColumnIndexOrThrow("title")),
                    amountCents = c.getLong(c.getColumnIndexOrThrow("amount_cents")),
                    categoryId = c.getString(c.getColumnIndexOrThrow("category_id")) ?: "",
                    createdPeriodId = c.getString(c.getColumnIndexOrThrow("created_period_id")),
                    targetPeriodId = c.getString(c.getColumnIndexOrThrow("target_period_id")) ?: "",
                    status = runCatching {
                        IntentStatus.valueOf(c.getString(c.getColumnIndexOrThrow("status")))
                    }.getOrDefault(IntentStatus.PENDING),
                    createdAt = c.getLong(c.getColumnIndexOrThrow("created_at")),
                    updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at"))
                )
            }
        }
        return out
    }

    private fun intentValues(i: IntentItem) = ContentValues().apply {
        put("id", i.id)
        put("title", i.title)
        put("amount_cents", i.amountCents)
        put("category_id", i.categoryId)
        put("created_period_id", i.createdPeriodId)
        put("target_period_id", i.targetPeriodId)
        put("status", i.status.name)
        put("created_at", i.createdAt)
        put("updated_at", i.updatedAt)
    }

    // ---------------- 通知捕获（待确认） ----------------

    /**
     * 落一条捕获记录。
     *
     * 去重分层判定，顺序就是可靠度顺序（v0.29.0 起；v0.30 / v0.31 两次收紧）：
     *
     *  ① **单号硬键**：`captures.order_no` 全局唯一索引 + 入库前再查 bills。
     *     同一笔在通知、结果页、详情页各被读到一次，最终只可能有一行。
     *  ② **占位合并**：通知先落地的那条（`placeholder = 1`）被详情页读到后**就地升级**，
     *     补上单号、真实支付时间、商户全称，而不是再插一行。
     *  ③ **页面指纹闸**（v0.29.1；v0.31 改成不看窗口）：同一页 / 同一次读数
     *     （[PageMark.sameReading]）再看几遍都只算一笔——**不看隔了多久，也不看日期**。
     *     用户原话：「每次打开微信最近的一笔订单就要被重新记录一次」——病根就在这里。
     *  ④ **同指纹时间窗**：同一条通知重复推送（无单号时）。
     *  ⑤ **跨来源近重复**：同一天同金额同方向 30 分钟内
     *     （已核对 / 已忽略的那一笔不看时间）。
     *
     * 最后仍靠唯一索引兜底：两个线程同时通过检查时，数据库只会让一个成功。
     *
     * @return true = 新增成功；false = 判定为重复（或被合并进已有记录）
     */
    fun insertCaptureIfNew(input: Capture, dedupeWindowMs: Long = DEDUPE_WINDOW_MS): Boolean {
        val db = helper.writableDatabase
        // v0.30：单号在比较与入库前统一成「去掉所有空白」。
        // 详情页读出来的单号偶尔带空格（无障碍把一行字拆成两个节点），
        // 同一个单号因此对不上唯一索引，是「同一笔又冒一条」的来源之一。
        val c = input.copy(orderNo = input.orderNo.replace(WHITESPACE, ""))
        val order = c.orderNo

        // ① 这一单已经在了（待核对里，或用户已经确认入账）→ 什么都不做
        if (order.isNotEmpty()) {
            if (orderSeen(db, order)) return false
            // ② 通知占位还空着，就等这一笔来补 → 就地升级
            findPlaceholder(db, c)?.let { id ->
                upgradeCapture(id, c)
                return false
            }
        }

        // ③ 页面指纹闸（v0.29.1 借自钱迹 billMark；v0.31 起不看窗口、跨天也认）。
        //    必须排在「占位查找」之后：占位行没有 page_mark，进不了这道闸；
        //    而新读到单号的那一笔要优先升级它自己的占位，而不是去改别的旧行。
        if (c.pageMark.isNotBlank() && sameReadingSeen(db, c)) return false

        if (order.isEmpty()) {
            // ④ 同指纹重复推送
            db.rawQuery(
                "SELECT id FROM captures WHERE fingerprint = ? AND captured_at BETWEEN ? AND ? LIMIT 1",
                arrayOf(
                    c.fingerprint,
                    (c.capturedAt - dedupeWindowMs).toString(),
                    (c.capturedAt + dedupeWindowMs).toString()
                )
            ).use { cur -> if (cur.moveToFirst()) return false }
        }

        // ⑤ 同日同金额同方向：找一条能和这一笔合成同一单的旧记录。
        //    v0.30 重写，因为它就是「反复识别」的主要出口：
        //     · 窗口 90 秒 → 30 分钟：用户付完先忙别的、几分钟后才点开账单详情；
        //     · 「已核对 / 已忽略」的旧记录**不设时间上限**：用户对那一笔的结论已经下了，
        //       再读一遍同一页不该又变成一条新待办（这正是「核对完还重复」）；
        //     · 秒级时刻不同的两张详情页 = 两笔真消费，明确放行。
        if (mergeNearby(db, c)) return false

        return try {
            db.insertOrThrow("captures", null, captureValues(c.copy(id = newId("cap"))))
            true
        } catch (e: android.database.sqlite.SQLiteConstraintException) {
            // 并发下另一个线程刚插了同一单号：唯一索引赢了，把这条的信息并进去
            if (order.isNotEmpty()) {
                db.rawQuery(
                    "SELECT id FROM captures WHERE package_name = ? AND order_no = ? LIMIT 1",
                    arrayOf(c.packageName, order)
                ).use { cur -> if (cur.moveToFirst()) upgradeCapture(cur.getString(0), c) }
            }
            false
        }
    }

    /**
     * 这一页是不是已经读过（v0.29.1 的页面指纹闸；v0.31 改成 [PageMark.sameReading] 口径）。
     *
     * 和 v0.29.1 那版的两个区别，正是「打开微信又被重新记一次」的两个漏口：
     *  · **不设窗口期**：以前只认 120 秒（有时刻）/ 10 秒（只有金额）内的重读；
     *    过了窗口，未核对的同一页再打开一次就变成新的一条待核对。
     *  · **不看日期段**：结果页与会话列表读不到日期，日期段是「今天」兜底写进去的，
     *    隔一天日期段就变了——可页面上的字一个都没变。
     *
     * 命中后的处置仍是三条（顺序就是优先级）：
     *  · 两个**不同**单号落在同一页 → 两笔真消费（例如连刷两次同价），
     *    单号是硬凭据，指纹让位，继续往下走；
     *  · 新来的有单号、旧行没有 → 同一笔的更准版本，就地补全，不留第二行；
     *  · 其余 → 就是同一页重读，丢弃。
     */
    private fun sameReadingSeen(db: android.database.sqlite.SQLiteDatabase, c: Capture): Boolean {
        val order = c.orderNo
        val rows = db.rawQuery(
            "SELECT id, order_no, page_mark FROM captures " +
                "WHERE amount_cents = ? AND kind = ? AND page_mark <> '' " +
                "ORDER BY CASE WHEN page_mark = ? THEN 0 ELSE 1 END, ABS(captured_at - ?) ASC",
            arrayOf(
                c.amountCents.toString(),
                c.kind.name,
                c.pageMark,
                c.capturedAt.toString()
            )
        ).use { cur ->
            buildList {
                while (cur.moveToNext()) {
                    add(
                        PageRow(
                            id = cur.getString(0),
                            orderNo = cur.getString(1) ?: "",
                            mark = cur.getString(2) ?: ""
                        )
                    )
                }
            }
        }

        for (row in rows) {
            if (row.mark != c.pageMark && !PageMark.sameReading(row.mark, c.pageMark)) continue
            // 两个不同单号落在同一页：单号赢，指纹让位（真两笔）
            val conflict = order.isNotEmpty() && row.orderNo.isNotBlank() && order != row.orderNo
            if (conflict) continue
            // 新读到单号、旧行没有：就地补全（旧行可能是用户已核对的那一笔）
            if (order.isNotEmpty() && row.orderNo.isBlank()) upgradeCapture(row.id, c)
            return true
        }
        return false
    }

    private class PageRow(val id: String, val orderNo: String, val mark: String)

    /**
     * 「同一单的又一次读数」判定（v0.30）。
     *
     * 这是整套判重里最后、也最宽的一道。放到这里而不是塞进 [insertCaptureIfNew]，
     * 是因为它要做的事比「查一条然后 return」复杂一点：候选可能有几条，
     * 每条都要判断「这是同一笔的重复」还是「当天另一笔同价消费」。
     *
     * 判定顺序（任何一条命中就合并，不新增）：
     *  1. **两张详情页、秒级时刻不同** → 明确是两笔（详情页的指纹带 `HH:mm:ss`），放行；
     *  2. 两边都有单号且不同 → 两笔，放行；
     *  3. 新有单号、旧没有 → 旧行就地补全（旧行可能是通知占位，也可能是用户已核对的那一笔）；
     *  4. 新没单号 / 单号相同 → 同一笔的又一次读数，吞掉。
     *
     * 查询里 `status IN ('ACCEPTED','IGNORED')` 那一支**不带时间条件**：
     * 用户已经核对过的单，不管过多久再读同一页，都不该重新变成待办。
     * 这正是 v0.29 最刺眼的那条重复。
     *
     * 代价（刻意接受的）：当天同价两笔，如果第一笔是从通知确认的（没有单号），
     * 第二笔也没读到单号，会被并进第一笔。**重复要靠用户手动删、漏记只要手动补一笔**，
     * 两害相权，选后者。
     *
     * @return true = 已合并进旧行（调用方不要再插入）
     */
    private fun mergeNearby(db: android.database.sqlite.SQLiteDatabase, c: Capture): Boolean {
        val order = c.orderNo
        val rows = db.rawQuery(
            "SELECT id, title, order_no, status, page_mark, captured_at FROM captures " +
                "WHERE date = ? AND amount_cents = ? AND kind = ? " +
                "AND (captured_at BETWEEN ? AND ? OR status IN ('ACCEPTED', 'IGNORED')) " +
                "ORDER BY CASE WHEN status IN ('ACCEPTED','IGNORED') THEN 0 ELSE 1 END, " +
                "ABS(captured_at - ?) ASC LIMIT 10",
            arrayOf(
                c.date,
                c.amountCents.toString(),
                c.kind.name,
                (c.capturedAt - NEAR_DUP_WINDOW_MS).toString(),
                (c.capturedAt + NEAR_DUP_WINDOW_MS).toString(),
                c.capturedAt.toString()
            )
        ).use { cur ->
            buildList {
                while (cur.moveToNext()) {
                    add(
                        NearRow(
                            id = cur.getString(0),
                            title = cur.getString(1) ?: "",
                            orderNo = cur.getString(2) ?: "",
                            status = cur.getString(3) ?: "",
                            pageMark = cur.getString(4) ?: "",
                            capturedAt = cur.getLong(5)
                        )
                    )
                }
            }
        }

        for (row in rows) {
            // 1) 两张**秒级时刻不同**的详情页：连刷两次同价，指纹的 HH:mm:ss 会不同。
            if (c.pageMark.isNotEmpty() && row.pageMark.isNotEmpty() &&
                PageMark.isTimed(c.pageMark) && PageMark.isTimed(row.pageMark) &&
                c.pageMark != row.pageMark
            ) {
                continue
            }
            // 2) 两边都有单号且不同：硬凭据说这是两笔。
            if (order.isNotEmpty() && row.orderNo.isNotBlank() && order != row.orderNo) continue

            // 3) 新读到单号、旧行没有：就地补全，不新增一行。
            //    旧行可能是通知占位，也可能是**用户已经从通知确认入账的那一笔**——
            //    后者正是「核对完再点开账单详情又冒一条」的来源，这里一起收拾掉。
            if (order.isNotEmpty() && row.orderNo.isBlank()) {
                upgradeCapture(row.id, c)
                return true
            }
            // 4) 其余：没单号（只可能是同一页的又一次读数），或单号相同。
            //    旧行是通知、新行来自详情页时，顺手把更准的商户与时刻补进去。
            if (order.isEmpty() && c.fromScreen && row.orderNo.isBlank() &&
                !row.title.startsWith(Capture.TITLE_SCREEN_PREFIX)
            ) {
                upgradeCapture(row.id, c)
            }
            return true
        }
        return false
    }

    private data class NearRow(
        val id: String,
        val title: String,
        val orderNo: String,
        val status: String,
        val pageMark: String,
        val capturedAt: Long
    )

    /**
     * 这一单是不是已经存在：待核对表与已入账账单表都要查。
     *
     * v0.30：captures 这边**不再按包名过滤**——唯一索引同时收紧成 `order_no` 全局唯一。
     * 同一笔在两个来源里可能落到不同包名上（通知来自微信、详情页来自银行 App），
     * 按「包名 + 单号」查会漏掉，于是同一单又进一条。
     */
    private fun orderSeen(db: android.database.sqlite.SQLiteDatabase, orderNo: String): Boolean {
        db.rawQuery(
            "SELECT id FROM captures WHERE order_no = ? LIMIT 1",
            arrayOf(orderNo)
        ).use { if (it.moveToFirst()) return true }
        db.rawQuery(
            "SELECT id FROM bills WHERE source_order_no = ? LIMIT 1",
            arrayOf(orderNo)
        ).use { if (it.moveToFirst()) return true }
        return false
    }

    /**
     * 找「还空着的通知占位」：同包、同金额、同方向、10 分钟内、没有单号、还没处理。
     *
     * 窗口给 10 分钟，是因为用户可能付完先干别的、过一会儿才点开账单详情；
     * 而「同金额 + 同方向」把误配概率压得足够低。命中后就地升级，不留第二行。
     */
    private fun findPlaceholder(
        db: android.database.sqlite.SQLiteDatabase,
        c: Capture
    ): String? = db.rawQuery(
        "SELECT id FROM captures WHERE placeholder = 1 AND status = 'PENDING' AND order_no = '' " +
            "AND package_name = ? AND amount_cents = ? AND kind = ? " +
            "AND captured_at BETWEEN ? AND ? " +
            "ORDER BY ABS(captured_at - ?) ASC LIMIT 1",
        arrayOf(
            c.packageName,
            c.amountCents.toString(),
            c.kind.name,
            (c.capturedAt - PLACEHOLDER_WINDOW_MS).toString(),
            (c.capturedAt + PLACEHOLDER_WINDOW_MS).toString(),
            c.capturedAt.toString()
        )
    ).use { cur -> if (cur.moveToFirst()) cur.getString(0) else null }

    /**
     * 用详情页读到的那条**升级**已有记录（v0.28.1 起，v0.29.0 扩到占位）。
     *
     * 只补齐信息，不改状态、不动用户已经填过的东西——这条还在 PENDING，
     * 用户可能正看着它，所以这里刷的是「它到底是哪一笔」：商户全称、单号、
     * 真实支付时刻、来源文案。金额与方向已经在近重复判定里确认相同。
     *
     * 单号是空的时候**不许覆盖**已有单号：升级是补信息，不是拿模糊数据洗掉硬键。
     */
    private fun upgradeCapture(id: String, c: Capture) {
        helper.writableDatabase.update(
            "captures",
            ContentValues().apply {
                put("fingerprint", c.fingerprint)
                put("source", c.source)
                put("merchant", c.merchant)
                if (c.merchantFull.isNotBlank()) put("merchant_full", c.merchantFull)
                if (c.orderNo.isNotBlank()) put("order_no", c.orderNo)
                put("date", c.date)
                put("captured_at", c.capturedAt)
                if (c.paidAt > 0L) {
                    put("paid_at", c.paidAt)
                    put("paid_at_source", c.paidAtSource)
                }
                put("title", c.title)
                put("placeholder", 0)
                if (c.pageMark.isNotBlank()) put("page_mark", c.pageMark)
            },
            "id = ?",
            arrayOf(id)
        )
    }

    fun captures(status: CaptureStatus? = null): List<Capture> {
        val out = mutableListOf<Capture>()
        val sql = if (status == null) {
            "SELECT * FROM captures ORDER BY captured_at DESC"
        } else {
            "SELECT * FROM captures WHERE status = ? ORDER BY captured_at DESC"
        }
        val args = status?.let { arrayOf(it.name) }
        helper.readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) out += readCapture(c)
        }
        return out
    }

    /** 按 id 取一条捕获：确认入账时要把单号带给账单，好让「已入账」也参与去重。 */
    fun capture(id: String): Capture? = helper.readableDatabase.rawQuery(
        "SELECT * FROM captures WHERE id = ? LIMIT 1",
        arrayOf(id)
    ).use { c -> if (c.moveToFirst()) readCapture(c) else null }

    fun updateCaptureStatus(id: String, status: CaptureStatus) {
        helper.writableDatabase.update(
            "captures",
            ContentValues().apply { put("status", status.name) },
            "id = ?", arrayOf(id)
        )
    }

    fun deleteCapture(id: String) {
        helper.writableDatabase.delete("captures", "id = ?", arrayOf(id))
    }

    private fun captureValues(c: Capture) = ContentValues().apply {
        put("id", c.id)
        put("fingerprint", c.fingerprint)
        put("source", c.source)
        put("package_name", c.packageName)
        put("amount_cents", c.amountCents)
        put("merchant", c.merchant)
        put("date", c.date)
        put("captured_at", c.capturedAt)
        put("kind", c.kind.name)
        put("title", c.title)
        put("status", c.status.name)
        put("order_no", c.orderNo)
        put("paid_at", c.paidAt)
        put("paid_at_source", c.paidAtSource)
        put("merchant_full", c.merchantFull)
        put("placeholder", if (c.placeholder) 1 else 0)
        put("page_mark", c.pageMark)
    }

    private fun readCapture(c: android.database.Cursor) = Capture(
        id = c.getString(c.getColumnIndexOrThrow("id")),
        fingerprint = c.getString(c.getColumnIndexOrThrow("fingerprint")),
        source = c.getString(c.getColumnIndexOrThrow("source")),
        packageName = c.getString(c.getColumnIndexOrThrow("package_name")),
        amountCents = c.getLong(c.getColumnIndexOrThrow("amount_cents")),
        merchant = c.getString(c.getColumnIndexOrThrow("merchant")) ?: "",
        date = c.getString(c.getColumnIndexOrThrow("date")),
        capturedAt = c.getLong(c.getColumnIndexOrThrow("captured_at")),
        kind = runCatching {
            CaptureKind.valueOf(c.getString(c.getColumnIndexOrThrow("kind")))
        }.getOrDefault(CaptureKind.EXPENSE),
        title = c.getString(c.getColumnIndexOrThrow("title")) ?: "",
        status = runCatching {
            CaptureStatus.valueOf(c.getString(c.getColumnIndexOrThrow("status")))
        }.getOrDefault(CaptureStatus.PENDING),
        orderNo = c.getString(c.getColumnIndexOrThrow("order_no")) ?: "",
        paidAt = c.getLong(c.getColumnIndexOrThrow("paid_at")),
        paidAtSource = c.getString(c.getColumnIndexOrThrow("paid_at_source")) ?: "",
        merchantFull = c.getString(c.getColumnIndexOrThrow("merchant_full")) ?: "",
        placeholder = c.getInt(c.getColumnIndexOrThrow("placeholder")) != 0,
        pageMark = c.getString(c.getColumnIndexOrThrow("page_mark")) ?: ""
    )

    // ---------------- 账户 ----------------

    fun accounts(includeArchived: Boolean = false): List<Account> {
        val out = mutableListOf<Account>()
        val sql = if (includeArchived) {
            "SELECT * FROM accounts ORDER BY sort_order ASC, name ASC"
        } else {
            "SELECT * FROM accounts WHERE archived = 0 ORDER BY sort_order ASC, name ASC"
        }
        helper.readableDatabase.rawQuery(sql, null).use { c ->
            while (c.moveToNext()) out += readAccount(c)
        }
        return out
    }

    fun account(id: String): Account? {
        if (id.isBlank()) return null
        helper.readableDatabase.rawQuery("SELECT * FROM accounts WHERE id = ?", arrayOf(id))
            .use { c -> return if (c.moveToNext()) readAccount(c) else null }
    }

    fun insertAccount(name: String, kind: AccountKind, initialCents: Long = 0L): Account {
        val db = helper.writableDatabase
        val order = db.rawQuery("SELECT IFNULL(MAX(sort_order), -1) + 1 FROM accounts", null)
            .use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
        val a = Account(
            id = newId("a"), name = name, kind = kind, initialCents = initialCents,
            sortOrder = order, archived = false, createdAt = now(), updatedAt = now()
        )
        db.insertOrThrow("accounts", null, accountValues(a))
        return a
    }

    fun updateAccount(a: Account) {
        helper.writableDatabase.update(
            "accounts", accountValues(a.copy(updatedAt = now())), "id = ?", arrayOf(a.id)
        )
    }

    /** 账户不物理删除：账本里可能已经有它的流水，删了会留下悬空引用。归档即可。 */
    fun archiveAccount(id: String, archived: Boolean = true) {
        helper.writableDatabase.update(
            "accounts",
            ContentValues().apply {
                put("archived", if (archived) 1 else 0)
                put("updated_at", now())
            },
            "id = ?", arrayOf(id)
        )
    }

    private fun accountValues(a: Account) = ContentValues().apply {
        put("id", a.id)
        put("name", a.name)
        put("kind", a.kind.name)
        put("initial_cents", a.initialCents)
        put("sort_order", a.sortOrder)
        put("archived", if (a.archived) 1 else 0)
        put("created_at", a.createdAt)
        put("updated_at", a.updatedAt)
    }

    private fun readAccount(c: android.database.Cursor) = Account(
        id = c.str("id"),
        name = c.str("name"),
        kind = runCatching { AccountKind.valueOf(c.str("kind")) }.getOrDefault(AccountKind.ASSET),
        initialCents = c.long("initial_cents"),
        sortOrder = c.int("sort_order"),
        archived = c.bool("archived"),
        createdAt = c.long("created_at"),
        updatedAt = c.long("updated_at")
    )

    // ---------------- 还款 ----------------

    /**
     * 记一次还款。
     *
     * 三步必须在一个事务里，否则中途崩了会出现「还款存在但账单还是欠款」的中间态：
     * ① 落还款记录；② 把该账户截至还款日的 PENDING 账单置 SETTLED；③ 结算差额。
     *
     * 还款**不是支出**，所以它只改负债，不进 bills、不进任何收支统计。
     */
    fun insertRepayment(
        periodId: String,
        accountId: String,
        date: String,
        amountCents: Long,
        note: String = "",
        diffReason: String = ""
    ): Repayment {
        val db = helper.writableDatabase
        val id = newId("rp")
        var settled = 0L
        db.beginTransaction()
        try {
            db.insertOrThrow(
                "repayments", null, ContentValues().apply {
                    put("id", id)
                    put("period_id", periodId)
                    put("account_id", accountId)
                    put("date", date)
                    put("amount_cents", amountCents)
                    put("diff_cents", 0L)
                    put("diff_reason", diffReason)
                    put("note", note)
                    put("created_at", now())
                    put("updated_at", now())
                }
            )
            // 结算：该账户在还款日（含）之前所有未结算的支出
            db.rawQuery(
                "SELECT IFNULL(SUM(amount_cents), 0) FROM bills " +
                    "WHERE account_id = ? AND settle_status = ? AND type = 'EXPENSE' AND date <= ?",
                arrayOf(accountId, SettleStatus.PENDING.name, date)
            ).use { c -> if (c.moveToFirst()) settled = c.getLong(0) }

            db.execSQL(
                "UPDATE bills SET settle_status = ?, repayment_id = ?, updated_at = ? " +
                    "WHERE account_id = ? AND settle_status = ? AND type = 'EXPENSE' AND date <= ?",
                arrayOf(
                    SettleStatus.SETTLED.name, id, now(),
                    accountId, SettleStatus.PENDING.name, date
                )
            )
            // 差额：还款额 − 被结算消费合计。只还最低/含手续费时不为 0，单独记，不摊回消费
            val diff = amountCents - settled
            if (diff != 0L) {
                db.update(
                    "repayments",
                    ContentValues().apply { put("diff_cents", diff) },
                    "id = ?", arrayOf(id)
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return Repayment(
            id = id, periodId = periodId, accountId = accountId, date = date,
            amountCents = amountCents, diffCents = amountCents - settled,
            diffReason = diffReason, note = note, createdAt = now(), updatedAt = now()
        )
    }

    /** 删除还款：关联账单回滚为 PENDING，欠款重新挂上。 */
    fun deleteRepayment(id: String) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            db.execSQL(
                "UPDATE bills SET settle_status = ?, repayment_id = '', updated_at = ? WHERE repayment_id = ?",
                arrayOf(SettleStatus.PENDING.name, now(), id)
            )
            db.delete("repayments", "id = ?", arrayOf(id))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun repayments(): List<Repayment> {
        val out = mutableListOf<Repayment>()
        helper.readableDatabase.rawQuery(
            "SELECT * FROM repayments ORDER BY date DESC, created_at DESC", null
        ).use { c ->
            while (c.moveToNext()) {
                out += Repayment(
                    id = c.str("id"),
                    periodId = c.str("period_id"),
                    accountId = c.str("account_id"),
                    date = c.str("date"),
                    amountCents = c.long("amount_cents"),
                    diffCents = c.long("diff_cents"),
                    diffReason = c.str("diff_reason"),
                    note = c.str("note"),
                    createdAt = c.long("created_at"),
                    updatedAt = c.long("updated_at")
                )
            }
        }
        return out
    }

    // ---------------- 分类规则 ----------------

    fun categoryRules(direction: RuleDirection? = null): List<CategoryRule> {
        val out = mutableListOf<CategoryRule>()
        val sql = if (direction == null) {
            "SELECT * FROM category_rules ORDER BY direction ASC, priority ASC, keyword ASC"
        } else {
            "SELECT * FROM category_rules WHERE direction = ? ORDER BY priority ASC, keyword ASC"
        }
        val args = direction?.let { arrayOf(it.name) }
        helper.readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) out += readRule(c)
        }
        return out
    }

    fun insertRule(r: CategoryRule): CategoryRule {
        val rule = r.copy(id = if (r.id.isBlank()) newId("r") else r.id, createdAt = now(), updatedAt = now())
        helper.writableDatabase.insertOrThrow("category_rules", null, ruleValues(rule))
        return rule
    }

    fun updateRule(r: CategoryRule) {
        helper.writableDatabase.update(
            "category_rules", ruleValues(r.copy(updatedAt = now())), "id = ?", arrayOf(r.id)
        )
    }

    fun deleteRule(id: String) {
        helper.writableDatabase.delete("category_rules", "id = ?", arrayOf(id))
    }

    /**
     * 学习闭环：用户手动改过某笔的分类后，记住「关键词 → 分类」。
     *
     * 学习规则 `builtin=0`、`priority=5`（永远排在内置规则前面——
     * 用户亲手教的，比猜测更可信）。同关键词已存在就改写分类，
     * 不无限堆积。
     */
    fun upsertLearnedRule(keyword: String, categoryId: String): CategoryRule? {
        if (keyword.isBlank() || categoryId.isBlank()) return null
        val kw = keyword.trim().take(20)
        val existing = categoryRules(RuleDirection.EXPENSE)
            .firstOrNull { !it.builtin && it.keyword == kw }
        val (need, pool) = defaultNeedPoolOf(categoryId)
        return if (existing != null) {
            val updated = existing.copy(
                categoryId = categoryId, needType = need, pool = pool, updatedAt = now()
            )
            updateRule(updated)
            updated
        } else {
            insertRule(
                CategoryRule(
                    id = newId("r"),
                    keyword = kw,
                    categoryId = categoryId,
                    needType = need,
                    pool = pool,
                    direction = RuleDirection.EXPENSE,
                    priority = 5,
                    enabled = true,
                    builtin = false
                )
            )
        }
    }

    /** 分类 → 默认刚需/池。与 Database.seedCategoryRules 的内置映射同一份口径。 */
    private fun defaultNeedPoolOf(categoryId: String): Pair<NeedType, Pool> = when (categoryId) {
        "c_fun" -> NeedType.FLEX to Pool.PLEASURE
        "c_snack", "c_coffee", "c_milktea", "c_drink", "c_dine", "c_shop", "c_cloth" ->
            NeedType.FLEX to Pool.DAILY
        "c_meal", "c_daily", "c_water", "c_commute", "c_study", "c_phone" -> NeedType.NEED to Pool.BASE
        else -> NeedType.FLEX to Pool.DAILY
    }

    /** 命中计数：用户在导入预览里确认一条分类时调用，用于「记住这笔」。 */
    fun bumpRuleHit(id: String) {
        if (id.isBlank()) return
        helper.writableDatabase.execSQL(
            "UPDATE category_rules SET hit_count = hit_count + 1, updated_at = ? WHERE id = ?",
            arrayOf(now(), id)
        )
    }

    private fun ruleValues(r: CategoryRule) = ContentValues().apply {
        put("id", r.id)
        put("keyword", r.keyword)
        put("category_id", r.categoryId)
        put("need_type", r.needType.name)
        put("pool", r.pool.name)
        put("direction", r.direction.name)
        put("priority", r.priority)
        put("enabled", if (r.enabled) 1 else 0)
        put("builtin", if (r.builtin) 1 else 0)
        put("hit_count", r.hitCount)
        put("created_at", r.createdAt)
        put("updated_at", r.updatedAt)
    }

    private fun readRule(c: android.database.Cursor) = CategoryRule(
        id = c.str("id"),
        keyword = c.str("keyword"),
        categoryId = c.str("category_id"),
        needType = runCatching { NeedType.valueOf(c.str("need_type")) }.getOrDefault(NeedType.NEED),
        pool = Pool.ofStored(c.str("pool").ifBlank { Pool.BASE.name }),
        direction = runCatching { RuleDirection.valueOf(c.str("direction")) }
            .getOrDefault(RuleDirection.EXPENSE),
        priority = c.int("priority", 100),
        enabled = c.bool("enabled", true),
        builtin = c.bool("builtin", true),
        hitCount = c.int("hit_count"),
        createdAt = c.long("created_at"),
        updatedAt = c.long("updated_at")
    )

    // ---------------- 导入批次 ----------------

    fun insertBatch(b: ImportBatch): ImportBatch {
        val batch = b.copy(id = if (b.id.isBlank()) newId("imp") else b.id, createdAt = now())
        helper.writableDatabase.insertOrThrow(
            "import_batches", null, ContentValues().apply {
                put("id", batch.id)
                put("file_name", batch.fileName)
                put("source_kind", batch.sourceKind)
                put("header_row", batch.headerRow)
                put("total_rows", batch.totalRows)
                put("imported_rows", batch.importedRows)
                put("skip_zero", batch.skipZero)
                put("skip_dup", batch.skipDup)
                put("skip_closed", batch.skipClosed)
                put("skip_other", batch.skipOther)
                put("expense_cents", batch.expenseCents)
                put("income_cents", batch.incomeCents)
                put("period_id", batch.periodId)
                put("undone", if (batch.undone) 1 else 0)
                put("created_at", batch.createdAt)
            }
        )
        return batch
    }

    fun batches(): List<ImportBatch> {
        val out = mutableListOf<ImportBatch>()
        helper.readableDatabase.rawQuery(
            "SELECT * FROM import_batches ORDER BY created_at DESC", null
        ).use { c ->
            while (c.moveToNext()) {
                out += ImportBatch(
                    id = c.str("id"),
                    fileName = c.str("file_name"),
                    sourceKind = c.str("source_kind"),
                    headerRow = c.int("header_row"),
                    totalRows = c.int("total_rows"),
                    importedRows = c.int("imported_rows"),
                    skipZero = c.int("skip_zero"),
                    skipDup = c.int("skip_dup"),
                    skipClosed = c.int("skip_closed"),
                    skipOther = c.int("skip_other"),
                    expenseCents = c.long("expense_cents"),
                    incomeCents = c.long("income_cents"),
                    periodId = c.str("period_id"),
                    undone = c.bool("undone"),
                    createdAt = c.long("created_at")
                )
            }
        }
        return out
    }

    /** 撤销一次导入：删掉该批次写入的账单，批次标记 undone。 */
    fun undoImport(batchId: String) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            db.delete("bills", "import_batch_id = ?", arrayOf(batchId))
            db.update(
                "import_batches",
                ContentValues().apply { put("undone", 1) },
                "id = ?", arrayOf(batchId)
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** 去重用：这批订单号里哪些已经入过库。 */
    fun existingOrderNos(orderNos: List<String>): Set<String> {
        if (orderNos.isEmpty()) return emptySet()
        val out = mutableSetOf<String>()
        val chunks = orderNos.chunked(500) // SQLite 变量上限 999，分批查
        for (chunk in chunks) {
            val marks = chunk.joinToString(",") { "?" }
            helper.readableDatabase.rawQuery(
                "SELECT source_order_no FROM bills WHERE source_order_no IN ($marks)",
                chunk.toTypedArray()
            ).use { c -> while (c.moveToNext()) out += c.getString(0) }
        }
        return out
    }

    // ---------------- 账期配置留痕（v0.9） ----------------

    /**
     * 记一条配置修改。新旧值相同就不写——留痕回答的是「为什么变了」，
     * 没变的东西不产生噪音。
     */
    fun logPeriodConfig(periodId: String, field: String, oldValue: String, newValue: String) {
        if (oldValue == newValue) return
        helper.writableDatabase.insertOrThrow(
            "period_config_log", null,
            ContentValues().apply {
                put("id", newId("pcl"))
                put("period_id", periodId)
                put("field", field)
                put("old_value", oldValue)
                put("new_value", newValue)
                put("changed_at", now())
            }
        )
    }

    /** 某账期的修改记录，最新的在前。 */
    fun periodConfigLog(periodId: String, limit: Int = 100): List<ConfigLogEntry> {
        val out = mutableListOf<ConfigLogEntry>()
        helper.readableDatabase.rawQuery(
            "SELECT id, period_id, field, old_value, new_value, changed_at " +
                "FROM period_config_log WHERE period_id = ? " +
                "ORDER BY changed_at DESC LIMIT ?",
            arrayOf(periodId, limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out += ConfigLogEntry(
                    id = c.getString(0),
                    periodId = c.getString(1),
                    field = c.getString(2),
                    oldValue = c.getString(3),
                    newValue = c.getString(4),
                    changedAt = c.getLong(5)
                )
            }
        }
        return out
    }

    // ---------------- 公告 / 帮助 ----------------

    fun documents(kind: DocKind? = null): List<DocPage> {
        val out = mutableListOf<DocPage>()
        val sql = if (kind == null) {
            "SELECT * FROM documents ORDER BY sort_order ASC, published_at DESC"
        } else {
            "SELECT * FROM documents WHERE kind = ? ORDER BY sort_order ASC, published_at DESC"
        }
        val args = kind?.let { arrayOf(it.name) }
        helper.readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) out += readDoc(c)
        }
        return out
    }

    fun document(id: String): DocPage? {
        helper.readableDatabase.rawQuery("SELECT * FROM documents WHERE id = ?", arrayOf(id))
            .use { c -> return if (c.moveToNext()) readDoc(c) else null }
    }

    fun markDocRead(id: String) {
        helper.writableDatabase.update(
            "documents",
            ContentValues().apply { put("is_read", 1); put("updated_at", now()) },
            "id = ?", arrayOf(id)
        )
    }

    fun unreadDocCount(kind: DocKind = DocKind.ANNOUNCEMENT): Int =
        helper.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM documents WHERE kind = ? AND is_read = 0",
            arrayOf(kind.name)
        ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    private fun readDoc(c: android.database.Cursor) = DocPage(
        id = c.str("id"),
        kind = runCatching { DocKind.valueOf(c.str("kind")) }.getOrDefault(DocKind.ANNOUNCEMENT),
        title = c.str("title"),
        bodyMd = c.str("body_md"),
        versionTag = c.str("version_tag"),
        sortOrder = c.int("sort_order"),
        isRead = c.bool("is_read"),
        publishedAt = c.long("published_at"),
        updatedAt = c.long("updated_at")
    )

    // ---------------- 导出 / 清空 ----------------

    fun clearAll() {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            db.delete("bills", null, null)
            db.delete("intents", null, null)
            db.delete("captures", null, null)
            db.delete("repayments", null, null)
            db.delete("import_batches", null, null)
            db.delete("periods", null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun clearCaptures() {
        helper.writableDatabase.delete("captures", null, null)
    }

    fun close() = helper.close()

    companion object {
        /** 同一条支付通知的重复推送间隔：3 分钟内同指纹视为同一笔。 */
        const val DEDUPE_WINDOW_MS = 3 * 60 * 1000L

        /**
         * 「同一单的又一次读数」窗口（v0.30：90 秒 → 30 分钟）。
         *
         * v0.29 收到 90 秒是为了不把「两杯同价奶茶」并成一笔，代价是**同一笔的重复
         * 只要隔过一分半就变成第二条待核对**——用户付完先锁屏、几分钟后再点开账单详情，
         * 那正是重复最多的一条路。真正的两笔由「秒级时刻不同的详情页」与「不同单号」
         * 放行（见 [mergeNearby]），所以窗口可以放宽到半小时。
         *
         * 已核对 / 已忽略的旧记录不受这个窗口限制（SQL 里是另一支条件）。
         */
        const val NEAR_DUP_WINDOW_MS = 30 * 60 * 1000L

        /**
         * 通知占位等详情页补全的窗口（v0.29.0；v0.30 与近重复窗口对齐到 30 分钟）。
         *
         * 太短会把「付完先忙别的、过一会儿再看账单」的升级弄丢，
         * 于是同一笔先留下一条占位、又插一条带单号的——两条都在待核对里。
         */
        const val PLACEHOLDER_WINDOW_MS = 30 * 60 * 1000L

        /** 单号比较前的归一化：无障碍读到的一行字偶尔被拆成两段，中间会带空格。 */
        private val WHITESPACE = Regex("""\s+""")

        /** 指纹里带这个标记 = 用的单号做幂等键（不受时间窗限制）。 */
        const val ORDER_KEY = "|order|"
    }
}

/**
 * 进程内共享的 Repository。
 *
 * 通知监听服务每条通知都会写库，如果每次都 new 一个 SQLiteOpenHelper，
 * 连接数会跟着通知量涨。界面和后台服务统一走这里。
 */
object Repo {
    @Volatile
    private var instance: Repository? = null

    fun get(context: Context): Repository =
        instance ?: synchronized(this) {
            instance ?: Repository(context.applicationContext).also { instance = it }
        }
}
