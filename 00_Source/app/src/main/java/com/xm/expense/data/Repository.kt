package com.xm.expense.data

import android.content.ContentValues
import android.content.Context
import com.xm.expense.domain.Bill
import com.xm.expense.domain.BillType
import com.xm.expense.domain.Category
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

    private fun readPeriod(c: android.database.Cursor) = Period(
        id = c.getString(c.getColumnIndexOrThrow("id")),
        name = c.getString(c.getColumnIndexOrThrow("name")),
        startDate = c.getString(c.getColumnIndexOrThrow("start_date")),
        endDate = c.getString(c.getColumnIndexOrThrow("end_date")),
        incomeCents = c.getLong(c.getColumnIndexOrThrow("income_cents")),
        fixedCents = c.getLong(c.getColumnIndexOrThrow("fixed_cents")),
        baseCents = c.getLong(c.getColumnIndexOrThrow("base_cents")),
        flexCents = c.getLong(c.getColumnIndexOrThrow("flex_cents")),
        floorDailyCents = c.getLong(c.getColumnIndexOrThrow("floor_daily_cents")),
        createdAt = c.getLong(c.getColumnIndexOrThrow("created_at")),
        updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at"))
    )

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
        type: BillType = BillType.EXPENSE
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
            createdAt = now(),
            updatedAt = now()
        )
        helper.writableDatabase.insertOrThrow("bills", null, billValues(b))
        return b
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
        createdAt = c.getLong(c.getColumnIndexOrThrow("created_at")),
        updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at"))
    )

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
                    sortOrder = c.getInt(c.getColumnIndexOrThrow("sort_order"))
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

    // ---------------- 导出 / 清空 ----------------

    fun clearAll() {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            db.delete("bills", null, null)
            db.delete("intents", null, null)
            db.delete("periods", null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun close() = helper.close()
}
