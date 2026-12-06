package com.xm.expense.data

import android.content.ContentValues
import android.content.Context
import com.xm.expense.domain.Bill
import com.xm.expense.domain.BillType
import com.xm.expense.domain.Capture
import com.xm.expense.domain.CaptureKind
import com.xm.expense.domain.CaptureStatus
import com.xm.expense.domain.Category
import com.xm.expense.domain.Dates
import com.xm.expense.domain.FixedItem
import com.xm.expense.domain.IntentItem
import com.xm.expense.domain.IntentStatus
import com.xm.expense.domain.NeedType
import com.xm.expense.domain.Period
import com.xm.expense.domain.Pool
import java.util.UUID

/** 账本读写：全部走本地 SQLite，无网络。 */
class Repository(context: Context) {

    private val helper = DbHelper(context.applicationContext)

    private fun now() = System.currentTimeMillis()

    private fun newId(prefix: String) = "$prefix-${UUID.randomUUID()}"

    // ---------------- 账期 ----------------

    fun insertPeriod(
        name: String,
        startDate: String,
        endDate: String,
        incomeCents: Long,
        fixedCents: Long,
        baseCents: Long,
        flexCents: Long,
        floorDailyCents: Long
    ): Period {
        val p = Period(
            id = newId("p"),
            name = name,
            startDate = startDate,
            endDate = endDate,
            incomeCents = incomeCents,
            fixedCents = fixedCents,
            baseCents = baseCents,
            flexCents = flexCents,
            floorDailyCents = floorDailyCents,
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
        put("flex_cents", p.flexCents)
        put("floor_daily_cents", p.floorDailyCents)
        put("created_at", p.createdAt)
        put("updated_at", p.updatedAt)
    }

    /**
     * 读一行账期。
     *
     * 每一列都单独兜底：任何一列读不到都退化成安全默认值，
     * 绝不让一条脏数据把整个 App 拖崩——v0.3 的闪退就是从这里开始的。
     */
    private fun readPeriod(c: android.database.Cursor) = Period(
        id = c.str("id"),
        name = c.str("name"),
        startDate = c.str("start_date"),
        endDate = c.str("end_date"),
        incomeCents = c.long("income_cents"),
        fixedCents = c.long("fixed_cents"),
        baseCents = c.long("base_cents"),
        flexCents = c.long("flex_cents"),
        floorDailyCents = c.long("floor_daily_cents", 2500L).coerceAtLeast(1L),
        createdAt = c.long("created_at"),
        updatedAt = c.long("updated_at")
    )

    private fun android.database.Cursor.str(col: String): String =
        runCatching { getString(getColumnIndexOrThrow(col)) ?: "" }.getOrDefault("")

    private fun android.database.Cursor.long(col: String, fallback: Long = 0L): Long =
        runCatching { getLong(getColumnIndexOrThrow(col)) }.getOrDefault(fallback)

    // ---------------- 账单 ----------------

    fun insertBill(
        periodId: String,
        date: String,
        amountCents: Long,
        categoryId: String,
        needType: NeedType,
        pool: Pool,
        note: String = "",
        isBreach: Boolean = false,
        breachReason: String = "",
        type: BillType = BillType.EXPENSE,
        imported: Boolean = false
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
            isBreach = isBreach,
            breachReason = breachReason,
            imported = imported,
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
        put("is_breach", if (b.isBreach) 1 else 0)
        put("breach_reason", b.breachReason)
        put("imported", if (b.imported) 1 else 0)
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
        pool = runCatching {
            Pool.valueOf(c.getString(c.getColumnIndexOrThrow("pool")))
        }.getOrDefault(Pool.BASE),
        note = c.getString(c.getColumnIndexOrThrow("note")) ?: "",
        isBreach = c.getInt(c.getColumnIndexOrThrow("is_breach")) == 1,
        breachReason = c.getString(c.getColumnIndexOrThrow("breach_reason")) ?: "",
        // 老库升级失败时这一列可能不存在，读不到就按「非导入」处理，绝不崩
        imported = runCatching {
            c.getInt(c.getColumnIndexOrThrow("imported")) == 1
        }.getOrDefault(false),
        createdAt = c.getLong(c.getColumnIndexOrThrow("created_at")),
        updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at"))
    )

    // ---------------- 固定必扣池条目 ----------------

    /** 覆盖式写入某个账期的必扣条目：新建账期时一次性落库。 */
    fun replaceFixedItems(periodId: String, items: List<Pair<String, Long>>) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            db.delete("fixed_items", "period_id = ?", arrayOf(periodId))
            items.forEachIndexed { i, (name, cents) ->
                db.insertOrThrow("fixed_items", null, ContentValues().apply {
                    put("id", newId("f"))
                    put("period_id", periodId)
                    put("name", name)
                    put("amount_cents", cents)
                    put("sort_order", i.toLong())
                    put("created_at", now())
                })
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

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
     * 落一条捕获记录。同一指纹在去重时间窗内已存在则跳过。
     *
     * @return true = 新增成功；false = 判定为重复通知
     */
    fun insertCaptureIfNew(c: Capture, dedupeWindowMs: Long = DEDUPE_WINDOW_MS): Boolean {
        val db = helper.writableDatabase
        db.rawQuery(
            "SELECT id FROM captures WHERE fingerprint = ? AND captured_at BETWEEN ? AND ? LIMIT 1",
            arrayOf(c.fingerprint, (c.capturedAt - dedupeWindowMs).toString(), (c.capturedAt + dedupeWindowMs).toString())
        ).use { cur -> if (cur.moveToFirst()) return false }
        db.insertOrThrow("captures", null, captureValues(c.copy(id = newId("cap"))))
        return true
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
        }.getOrDefault(CaptureStatus.PENDING)
    )

    // ---------------- 导出 / 清空 ----------------

    fun clearAll() {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            db.delete("bills", null, null)
            db.delete("intents", null, null)
            db.delete("captures", null, null)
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
