package com.xm.expense.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.xm.expense.domain.DefaultCategories

/**
 * 本地 SQLite：纯离线账本的唯一数据源。
 *
 * 设计取舍（与钱迹那套云端模型的差别）：
 *  - 金额一律整数分（integer），不用 real；
 *  - 没有 synced / updatedAt 冲突判定 / member / 账号字段——没有服务端就不需要；
 *  - 仍然保留 created_at / updated_at，但只用于排序与导出，不参与同步；
 *  - 软删除不需要：单机没有「删除要传播给其他端」的问题，直接物理删除。
 */
class DbHelper(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    companion object {
        const val DB_NAME = "xmexpense.db"
        const val DB_VERSION = 4
    }

    /**
     * SQLite 默认 foreign_keys = OFF，光在 CREATE TABLE 里写 ON DELETE CASCADE 不生效。
     * 开启后删账期会级联删掉它的账单——这正是我们要的（账期删了，留着孤儿账单没意义）。
     */
    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        // DEFAULT 用 1/0 而不是 true/false：SQLite 3.23 才支持 TRUE/FALSE 字面量，
        // minSdk 24 的 SQLite 3.9 会把 true 当标识符，CREATE TABLE 直接失败。
        db.execSQL(
            """CREATE TABLE periods (
                id text PRIMARY KEY NOT NULL,
                name text NOT NULL,
                start_date text NOT NULL,
                end_date text NOT NULL,
                income_cents integer NOT NULL,
                fixed_cents integer NOT NULL,
                base_cents integer NOT NULL,
                flex_cents integer NOT NULL,
                floor_daily_cents integer DEFAULT 2500 NOT NULL,
                created_at integer NOT NULL,
                updated_at integer NOT NULL
            )"""
        )
        db.execSQL(
            """CREATE TABLE bills (
                id text PRIMARY KEY NOT NULL,
                period_id text NOT NULL,
                date text NOT NULL,
                amount_cents integer NOT NULL,
                category_id text NOT NULL,
                type text DEFAULT 'EXPENSE' NOT NULL,
                need_type text NOT NULL,
                pool text NOT NULL,
                note text DEFAULT '' NOT NULL,
                is_breach integer DEFAULT 0 NOT NULL,
                breach_reason text DEFAULT '' NOT NULL,
                imported integer DEFAULT 0 NOT NULL,
                created_at integer NOT NULL,
                updated_at integer NOT NULL,
                FOREIGN KEY (period_id) REFERENCES periods(id) ON DELETE cascade
            )"""
        )
        db.execSQL("CREATE INDEX bills_period_idx ON bills(period_id)")
        db.execSQL("CREATE INDEX bills_date_idx ON bills(date)")
        db.execSQL(
            """CREATE TABLE categories (
                id text PRIMARY KEY NOT NULL,
                name text NOT NULL,
                default_need text NOT NULL,
                sort_order integer DEFAULT 0 NOT NULL,
                is_income integer DEFAULT 0 NOT NULL
            )"""
        )
        db.execSQL(
            """CREATE TABLE intents (
                id text PRIMARY KEY NOT NULL,
                title text NOT NULL,
                amount_cents integer NOT NULL,
                category_id text DEFAULT '' NOT NULL,
                created_period_id text NOT NULL,
                target_period_id text DEFAULT '' NOT NULL,
                status text DEFAULT 'PENDING' NOT NULL,
                created_at integer NOT NULL,
                updated_at integer NOT NULL
            )"""
        )
        seedCategories(db)
        createCaptures(db)
        createFixedItems(db)
    }

    /** 固定必扣池的条目明细：话费、电费、开卡费……合计就是必扣池总额。 */
    private fun createFixedItems(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS fixed_items (
                id text PRIMARY KEY NOT NULL,
                period_id text NOT NULL,
                name text NOT NULL,
                amount_cents integer NOT NULL,
                sort_order integer DEFAULT 0 NOT NULL,
                created_at integer NOT NULL,
                FOREIGN KEY (period_id) REFERENCES periods(id) ON DELETE cascade
            )"""
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS fixed_items_period_idx ON fixed_items(period_id)")
    }

    /** 通知捕获的待确认记录：捕获 ≠ 记账，用户确认后才转成账单。 */
    private fun createCaptures(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS captures (
                id text PRIMARY KEY NOT NULL,
                fingerprint text NOT NULL,
                source text NOT NULL,
                package_name text NOT NULL,
                amount_cents integer NOT NULL,
                merchant text DEFAULT '' NOT NULL,
                date text NOT NULL,
                captured_at integer NOT NULL,
                kind text NOT NULL,
                title text DEFAULT '' NOT NULL,
                status text DEFAULT 'PENDING' NOT NULL
            )"""
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS captures_status_idx ON captures(status)")
        db.execSQL("CREATE INDEX IF NOT EXISTS captures_fp_idx ON captures(fingerprint, captured_at)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // 逐级 ALTER，绝不删表重建——那会清空用户的账本。
        if (oldVersion < 2) createCaptures(db)
        if (oldVersion < 3) addIncomeCategories(db)
        if (oldVersion < 4) addV4Columns(db)
    }

    /**
     * v4：必扣池条目表 + bills.imported 标记。
     *
     * imported 用来区分「导入的历史账单」和「本账期的预算决策」：
     * 导入的账单只作为流水事实存在，不参与三池与提醒，
     * 否则导一个月历史账单会瞬间把基础池吃穿。
     */
    private fun addV4Columns(db: SQLiteDatabase) {
        createFixedItems(db)
        if (!hasColumn(db, "bills", "imported")) {
            db.execSQL("ALTER TABLE bills ADD COLUMN imported integer DEFAULT 0 NOT NULL")
        }
    }

    /** 列是否存在。ALTER TABLE ADD COLUMN 重复执行会抛异常，升级路径必须先问一句。 */
    private fun hasColumn(db: SQLiteDatabase, table: String, column: String): Boolean {
        db.rawQuery("PRAGMA table_info($table)", null).use { c ->
            while (c.moveToNext()) {
                if (c.getString(c.getColumnIndexOrThrow("name")) == column) return true
            }
        }
        return false
    }

    /**
     * v3：分类表加 is_income 列，并补种收入分类。
     *
     * SQLite 的 ALTER TABLE ADD COLUMN 不能带非空约束的默认值写法差异，
     * 这里用 `DEFAULT 0 NOT NULL` —— 与建表语句保持一致，存量行自动拿到 0（支出）。
     */
    private fun addIncomeCategories(db: SQLiteDatabase) {
        if (!hasColumn(db, "categories", "is_income")) {
            db.execSQL("ALTER TABLE categories ADD COLUMN is_income integer DEFAULT 0 NOT NULL")
        }
        seedCategories(db)
    }

    private fun seedCategories(db: SQLiteDatabase) {
        val stmt = db.compileStatement(
            "INSERT OR IGNORE INTO categories(id, name, default_need, sort_order, is_income) VALUES (?,?,?,?,?)"
        )
        for (c in DefaultCategories.ALL) {
            stmt.clearBindings()
            stmt.bindString(1, c.id)
            stmt.bindString(2, c.name)
            stmt.bindString(3, c.defaultNeed.name)
            stmt.bindLong(4, c.sortOrder.toLong())
            stmt.bindLong(5, if (c.isIncome) 1L else 0L)
            stmt.executeInsert()
        }
    }
}
