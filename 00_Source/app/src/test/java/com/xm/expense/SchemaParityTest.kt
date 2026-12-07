package com.xm.expense

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.xm.expense.data.DbHelper
import com.xm.expense.data.Repo
import com.xm.expense.data.Repository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * 数据库结构平等性守卫 —— 本项目最值钱的一类测试。
 *
 * 要挡住的事故：给表加了一列、只改了 `onCreate`、忘了写 `onUpgrade` 分支。
 * 这种错**在老用户机器上才会炸**：新装的人一切正常，升级上来的人查那一列直接抛
 * `no such column`，而查询发生在启动路径上 —— 结果就是「一升级就打不开」。
 * 只在真机上才会复现，JVM 纯函数测不出来，所以必须在这里静态地钉死。
 *
 * 做法：不读源码猜，而是真的建两个库 ——
 *   ① 全新安装，让 `onCreate` 建出来；
 *   ② 手搓一个历史版本的库，让 `onUpgrade` 一路升上来；
 * 然后逐表逐列比对。两者必须**完全一致**。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SchemaParityTest {

    private lateinit var ctx: Context

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        resetDb()
    }

    @After
    fun tearDown() {
        resetDb()
    }

    /**
     * 关掉共享连接再重置单例。
     *
     * 少了 close 这一步，`deleteDatabase` 会因为连接还开着而删不掉，
     * 下一个用例就会撞上 `table periods already exists` —— 这是踩过的坑。
     */
    private fun resetDb() {
        val f = Repo::class.java.getDeclaredField("instance")
        f.isAccessible = true
        (f.get(null) as? Repository)?.let { repo ->
            val h = Repository::class.java.getDeclaredField("helper")
            h.isAccessible = true
            (h.get(repo) as? DbHelper)?.close()
        }
        f.set(null, null)
        ctx.deleteDatabase(DbHelper.DB_NAME)
    }

    // ---------------- 核心断言 ----------------

    @Test
    fun `全新安装的表结构与逐级升级得到的结构完全一致`() {
        val fresh = freshSchema()
        for (legacy in 1 until DbHelper.DB_VERSION) {
            resetDb()
            createLegacyDb(legacy)
            val upgraded = currentSchema()
            assertEquals(
                "从 v$legacy 升级上来的结构必须与全新安装一致，否则老用户会缺列",
                fresh, upgraded
            )
        }
    }

    @Test
    fun `升级后版本号等于常量声明的版本`() {
        for (legacy in 1 until DbHelper.DB_VERSION) {
            resetDb()
            createLegacyDb(legacy)
            val db = helperDb()
            assertEquals(DbHelper.DB_VERSION, db.version)
            resetDb()
        }
    }

    /**
     * 带数据升级：v4 的账本升到 v5 后必须一条不丢，且新列默认值不能改写历史语义。
     *
     * 结构一致只保证「列都在」，不保证「值还对」。这里专盯两个会静默出错的默认值：
     *  - `settle_status` 若默认成 PENDING，所有历史账单都会变成「待还」，
     *    `Ledger` 会算出巨额欠款 —— 用户打开就是「你欠了三千」。
     *  - `excluded_from_period` 若默认成 1，历史账单会被统计口径整片排除，
     *    收支合计直接归零。
     */
    @Test
    fun `从 v4 带数据升级后账本一条不丢且负债不凭空出现`() {
        resetDb()
        createLegacyDb(4)

        val file = ctx.getDatabasePath(DbHelper.DB_NAME)
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL(
                "INSERT INTO periods (id,name,start_date,end_date,income_cents,fixed_cents," +
                    "base_cents,flex_cents,floor_daily_cents,created_at,updated_at) " +
                    "VALUES ('p1','11月账期','2026-11-06','2026-12-05',200000,45400,90000,64600,2500,1,1)"
            )
            // 一笔正常消费 + 一笔导入的历史账单（imported=1，升级后仍要保住这个标记）
            db.execSQL(
                "INSERT INTO bills (id,period_id,date,amount_cents,category_id,type,need_type," +
                    "pool,note,is_breach,breach_reason,imported,created_at,updated_at) " +
                    "VALUES ('b1','p1','2026-11-10',1250,'c1','EXPENSE','NEED','BASE','午饭',0,'',0,1,1)"
            )
            db.execSQL(
                "INSERT INTO bills (id,period_id,date,amount_cents,category_id,type,need_type," +
                    "pool,note,is_breach,breach_reason,imported,created_at,updated_at) " +
                    "VALUES ('b2','p1','2026-11-11',16583,'c2','EXPENSE','FLEX','FLEX','花呗',0,'',1,1,1)"
            )
            db.execSQL(
                "INSERT INTO fixed_items (id,period_id,name,amount_cents,sort_order,created_at) " +
                    "VALUES ('f1','p1','话费',5500,0,1)"
            )
        }

        // 触发 onUpgrade（DbHelper 的版本是 5，库里是 4）
        val db = helperDb()
        assertEquals("升级后版本号应为 5", 5, db.version)

        fun count(sql: String): Int =
            db.rawQuery(sql, null).use { if (it.moveToFirst()) it.getInt(0) else -1 }

        // 1. 账期与账单一条不丢
        assertEquals("账期不能丢", 1, count("SELECT COUNT(*) FROM periods"))
        assertEquals("账单不能丢", 2, count("SELECT COUNT(*) FROM bills"))
        assertEquals("必扣项不能丢", 1, count("SELECT COUNT(*) FROM fixed_items"))

        // 2. 原始金额与名称原样保留
        db.rawQuery("SELECT name, income_cents FROM periods WHERE id='p1'", null).use {
            assertTrue(it.moveToFirst())
            assertEquals("11月账期", it.getString(0))
            assertEquals(200000L, it.getLong(1))
        }
        db.rawQuery("SELECT SUM(amount_cents) FROM bills WHERE period_id='p1'", null).use {
            assertTrue(it.moveToFirst())
            assertEquals("两笔合计 1250+16583", 17833L, it.getLong(0))
        }

        // 3. imported 标记不能被迁移抹掉
        db.rawQuery("SELECT imported FROM bills WHERE id='b2'", null).use {
            assertTrue(it.moveToFirst())
            assertEquals("导入标记丢失会让历史账单开始吃预算", 1, it.getInt(0))
        }

        // 4. 新列默认值必须「不改变历史语义」
        db.rawQuery("SELECT DISTINCT settle_status FROM bills", null).use {
            assertTrue(it.moveToFirst())
            assertEquals("历史账单一律视为已结算，否则会凭空变成待还负债", "SETTLED", it.getString(0))
            assertTrue("不该出现第二种结算状态", !it.moveToNext())
        }
        db.rawQuery("SELECT SUM(excluded_from_period) FROM bills", null).use {
            assertTrue(it.moveToFirst())
            assertEquals("历史账单默认要计入统计，不被排除", 0L, it.getLong(0))
        }

        // 5. 新表建好并写入种子
        assertEquals("账户种子应为 现金/银行卡/花呗", 3, count("SELECT COUNT(*) FROM accounts"))
        assertTrue("未发生导入却有导入批次，说明种子逻辑跑偏", count("SELECT COUNT(*) FROM import_batches") == 0)

        resetDb()
    }

    // ---------------- 结构快照 ----------------

    /** 全新安装（v = DB_VERSION）的结构。 */
    private fun freshSchema(): Map<String, Set<String>> {
        resetDb()
        return currentSchema()
    }

    /** 统一经 Repo 取连接，才能在 resetDb 里关掉。 */
    private fun helperDb(): SQLiteDatabase {
        val repo = Repo.get(ctx)
        val h = Repository::class.java.getDeclaredField("helper")
        h.isAccessible = true
        return (h.get(repo) as DbHelper).writableDatabase
    }

    /** 以当前 DbHelper 打开库（必要时触发 onUpgrade）后读结构。 */
    private fun currentSchema(): Map<String, Set<String>> {
        val db = helperDb()
        val tables = mutableListOf<String>()
        db.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='table' " +
                "AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'android_%'",
            null
        ).use { c ->
            while (c.moveToNext()) tables += c.getString(0)
        }
        assertTrue("至少要有一张业务表", tables.isNotEmpty())

        val out = mutableMapOf<String, Set<String>>()
        for (t in tables) {
            val cols = mutableSetOf<String>()
            db.rawQuery("PRAGMA table_info($t)", null).use { c ->
                val nameIdx = c.getColumnIndexOrThrow("name")
                val typeIdx = c.getColumnIndexOrThrow("type")
                val nnIdx = c.getColumnIndexOrThrow("notnull")
                val dfIdx = c.getColumnIndexOrThrow("dflt_value")
                while (c.moveToNext()) {
                    cols += "${c.getString(nameIdx)}|${c.getString(typeIdx)}" +
                        "|nn=${c.getInt(nnIdx)}|def=${c.getString(dfIdx)}"
                }
            }
            out[t] = cols
        }
        resetDb()
        return out
    }

    // ---------------- 历史版本结构（每加一级就补一份） ----------------

    /**
     * 手搓一个 v[version] 的库。
     *
     * 这里刻意把历史结构写死而不是复用 `onCreate` —— 复用了就变成自己跟自己对答案，
     * 守卫会永远通过，等于没有。文档 `测试流程说明.md` 里写了维护规则：
     * 每次 DB_VERSION +1，就在这里多一个分叉。
     */
    private fun createLegacyDb(version: Int) {
        val file = ctx.getDatabasePath(DbHelper.DB_NAME)
        file.parentFile?.mkdirs()
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)

        db.execSQL(
            """CREATE TABLE periods (
                id text PRIMARY KEY NOT NULL, name text NOT NULL,
                start_date text NOT NULL, end_date text NOT NULL,
                income_cents integer NOT NULL, fixed_cents integer NOT NULL,
                base_cents integer NOT NULL, flex_cents integer NOT NULL,
                floor_daily_cents integer DEFAULT 2500 NOT NULL,
                created_at integer NOT NULL, updated_at integer NOT NULL)"""
        )
        db.execSQL(
            """CREATE TABLE bills (
                id text PRIMARY KEY NOT NULL, period_id text NOT NULL, date text NOT NULL,
                amount_cents integer NOT NULL, category_id text NOT NULL,
                type text DEFAULT 'EXPENSE' NOT NULL, need_type text NOT NULL,
                pool text NOT NULL, note text DEFAULT '' NOT NULL,
                is_breach integer DEFAULT 0 NOT NULL,
                breach_reason text DEFAULT '' NOT NULL,
                ${if (version >= 4) "imported integer DEFAULT 0 NOT NULL," else ""}
                created_at integer NOT NULL, updated_at integer NOT NULL,
                FOREIGN KEY (period_id) REFERENCES periods(id) ON DELETE cascade)"""
        )
        db.execSQL("CREATE INDEX bills_period_idx ON bills(period_id)")
        db.execSQL("CREATE INDEX bills_date_idx ON bills(date)")
        db.execSQL(
            """CREATE TABLE categories (
                id text PRIMARY KEY NOT NULL, name text NOT NULL,
                default_need text NOT NULL,
                sort_order integer DEFAULT 0 NOT NULL
                ${if (version >= 3) ", is_income integer DEFAULT 0 NOT NULL" else ""})"""
        )
        db.execSQL(
            """CREATE TABLE intents (
                id text PRIMARY KEY NOT NULL, title text NOT NULL,
                amount_cents integer NOT NULL, category_id text DEFAULT '' NOT NULL,
                created_period_id text NOT NULL, target_period_id text DEFAULT '' NOT NULL,
                status text DEFAULT 'PENDING' NOT NULL,
                created_at integer NOT NULL, updated_at integer NOT NULL)"""
        )
        if (version >= 2) {
            db.execSQL(
                """CREATE TABLE captures (
                    id text PRIMARY KEY NOT NULL, fingerprint text NOT NULL,
                    source text NOT NULL, package_name text NOT NULL,
                    amount_cents integer NOT NULL, merchant text DEFAULT '' NOT NULL,
                    date text NOT NULL, captured_at integer NOT NULL,
                    kind text NOT NULL, title text DEFAULT '' NOT NULL,
                    status text DEFAULT 'PENDING' NOT NULL)"""
            )
            db.execSQL("CREATE INDEX captures_status_idx ON captures(status)")
            db.execSQL("CREATE INDEX captures_fp_idx ON captures(fingerprint, captured_at)")
        }
        if (version >= 4) {
            db.execSQL(
                """CREATE TABLE fixed_items (
                    id text PRIMARY KEY NOT NULL, period_id text NOT NULL,
                    name text NOT NULL, amount_cents integer NOT NULL,
                    sort_order integer DEFAULT 0 NOT NULL,
                    created_at integer NOT NULL,
                    FOREIGN KEY (period_id) REFERENCES periods(id) ON DELETE cascade)"""
            )
            db.execSQL("CREATE INDEX fixed_items_period_idx ON fixed_items(period_id)")
        }
        db.version = version
        db.close()
    }
}
