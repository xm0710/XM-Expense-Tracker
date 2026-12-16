package com.xm.expense

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.xm.expense.data.DbHelper
import com.xm.expense.data.Repo
import com.xm.expense.data.Repository
import com.xm.expense.domain.Dates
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
     * 带数据升级：v4 的账本升到最新版后必须一条不丢，且新列默认值不能改写历史语义。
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

        // 触发 onUpgrade（DbHelper 的版本是 DB_VERSION，库里是 4）
        val db = helperDb()
        assertEquals("升级后版本号应为 $DbHelper.DB_VERSION", DbHelper.DB_VERSION, db.version)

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

        // 6. v6 新增的 tags 列：历史账单必须落成空标签，不能凭空带出个来源标签
        db.rawQuery("SELECT DISTINCT tags FROM bills", null).use {
            assertTrue(it.moveToFirst())
            assertEquals("历史账单不该被迁移塞上标签", "", it.getString(0))
            assertTrue("不该出现第二种标签值", !it.moveToNext())
        }

        resetDb()
    }

    /**
     * v5 → v6 带标签升级：已有标签必须原样保留。
     *
     * 这条盯的是另一类事故：把「加列」写成「删表重建」，或者升级时把 tags 清空。
     * 标签是用户自己敲的，丢了没有任何办法找回。
     */
    @Test
    fun `从 v5 带数据升级后标签原样保留`() {
        resetDb()
        createLegacyDb(5)

        val file = ctx.getDatabasePath(DbHelper.DB_NAME)
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL(
                "INSERT INTO periods (id,name,start_date,end_date,income_cents,fixed_cents," +
                    "base_cents,flex_cents,floor_daily_cents,warn_flex_ratio,orange_streak_days," +
                    "note_template,config_from_period_id,created_at,updated_at) " +
                    "VALUES ('p9','12月账期','2026-12-01','2026-12-31',200000,0,150000,50000," +
                    "2500,70,2,'','',1,1)"
            )
            // v5 的 bills 没有 tags 列
            db.execSQL(
                "INSERT INTO bills (id,period_id,date,amount_cents,category_id,type,need_type," +
                    "pool,note,is_breach,breach_reason,imported,created_at,updated_at) " +
                    "VALUES ('b9','p9','2026-12-02',3300,'c_dine','EXPENSE','FLEX','FLEX','室友聚餐',0,'',0,1,1)"
            )
        }

        val db = helperDb()
        assertEquals(DbHelper.DB_VERSION, db.version)
        db.rawQuery("SELECT amount_cents, note, tags FROM bills WHERE id='b9'", null).use {
            assertTrue(it.moveToFirst())
            assertEquals("金额不能被迁移改写", 3300L, it.getLong(0))
            assertEquals("备注不能被迁移改写", "室友聚餐", it.getString(1))
            assertEquals("新列默认空标签", "", it.getString(2))
        }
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

    /**
     * v32 的存量清理：升级时把「同一笔支付被读了好几遍」的重复待核对合并成一条。
     *
     * 这里刻意混入三种容易搞混的行：
     *  1. 同一笔的三条读数（通知占位两条 + 详情页一条，20 秒内）→ 必须并成一条；
     *  2. 同一天、同金额、但**单号不同且隔了 3 小时**的两笔真消费 → 一条都不许并；
     *  3. 一笔已核对 + 一条后来重复冒出来的待核对 → 保留已核对那条。
     */
    @Test
    fun `从 v31 升级会把同一笔的重复待核对合并成一条`() {
        resetDb()
        createLegacyDb(31)

        val t0 = 1_766_000_000_000L
        val file = ctx.getDatabasePath(DbHelper.DB_NAME)
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            fun cap(
                id: String, amount: Long, at: Long, order: String,
                status: String = "PENDING", placeholder: Int = 0, title: String = "微信支付"
            ) = db.execSQL(
                "INSERT INTO captures (id,fingerprint,source,package_name,amount_cents,merchant," +
                    "date,captured_at,kind,title,status,order_no,paid_at,paid_at_source," +
                    "merchant_full,placeholder,page_mark) " +
                    "VALUES ('$id','fp-$id','微信支付','com.tencent.mm',$amount,'古茗','2026-12-09'," +
                    "$at,'EXPENSE','$title','$status','$order',0,'','', $placeholder,'')"
            )

            // 1) 同一笔读了三遍
            cap("a1", 1_200L, t0, "", placeholder = 1)
            cap("a2", 1_200L, t0 + 20_000L, "", placeholder = 1)
            cap("a3", 1_200L, t0 + 40_000L, "4500000000000000000091", title = "无障碍捕获 · 账单详情")

            // 2) 三小时后真的又花了一笔同价，单号不同
            cap("b1", 1_200L, t0 + 3 * 60 * 60_000L, "4500000000000000000092", title = "无障碍捕获 · 账单详情")

            // 3) 已核对的一笔 + 后来重复冒出来的待核对
            cap("c1", 800L, t0, "", status = "ACCEPTED", placeholder = 1)
            cap("c2", 800L, t0 + 30_000L, "", placeholder = 1)
        }

        val db = helperDb()
        assertEquals("升级后版本号应为 $DbHelper.DB_VERSION", DbHelper.DB_VERSION, db.version)

        fun count(sql: String): Int =
            db.rawQuery(sql, null).use { if (it.moveToFirst()) it.getInt(0) else -1 }

        assertEquals("同一笔的三条读数只能剩一条", 1, count("SELECT COUNT(*) FROM captures WHERE amount_cents = 1200 AND captured_at < ${t0 + 60 * 60_000L}"))
        assertEquals("三小时后那笔真消费必须留着", 1, count("SELECT COUNT(*) FROM captures WHERE order_no = '4500000000000000000092'"))
        assertEquals("已核对的那笔不许被降级成待核对", 1, count("SELECT COUNT(*) FROM captures WHERE amount_cents = 800"))
        assertEquals("保留的必须是已核对那条", 1, count("SELECT COUNT(*) FROM captures WHERE amount_cents = 800 AND status = 'ACCEPTED'"))

        // 合并时能拿到的单号要补进保留行，否则下一次读同一页又认不出来
        db.rawQuery("SELECT order_no FROM captures WHERE amount_cents = 1200 AND captured_at < ${t0 + 60 * 60_000L}", null).use {
            assertTrue(it.moveToFirst())
            assertEquals("4500000000000000000091", it.getString(0))
        }
    }

    /**
     * v33 的两件存量清理（v0.31）：
     *  1. 老账期的「手填吃饭天数」没有设定日 → 从配置留痕 / updated_at 回填一次，
     *     这样升级第一天起就能开始倒数，而不是按升级当天重新算；
     *  2. 读屏结果页 / 微信会话列表隔天重读堆出来的重复 capture（page_mark 只差日期段）
     *     → 并回一条；不同单号的是两笔真消费，不许并。
     */
    @Test
    fun `从 v32 升级会回填手填天数设定日并合并同一页的重复记录`() {
        resetDb()
        createLegacyDb(32)

        val tLog = 1_766_300_000_000L
        val tUpd = 1_766_200_000_000L
        val file = ctx.getDatabasePath(DbHelper.DB_NAME)
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            fun period(id: String, override: Int, updatedAt: Long) = db.execSQL(
                "INSERT INTO periods (id,name,start_date,end_date,income_cents,fixed_cents," +
                    "base_cents,flex_cents,floor_daily_cents,floor_days_override," +
                    "meal_target_daily_cents,daily_cents,pleasure_cents,warn_flex_ratio," +
                    "orange_streak_days,note_template,config_from_period_id,created_at,updated_at) " +
                    "VALUES ('$id','12月账期','2026-12-01','2026-12-31',200000,0,150000,50000," +
                    "2500,$override,0,0,0,70,2,'','',1,$updatedAt)"
            )
            // p1：配置留痕里有「本期吃饭天数 = 3」→ 用留痕时间（比 updated_at 准）
            period("p1", 3, tUpd)
            db.execSQL(
                "INSERT INTO period_config_log (id,period_id,field,old_value,new_value,changed_at) " +
                    "VALUES ('l1','p1','本期吃饭天数','0','3',$tLog)"
            )
            // p2：没手填过 → 设定日留空
            period("p2", 0, tUpd)
            // p3：手填过 5 天，但留痕里只有一条「清空成 0」→ 不能用它，退回 updated_at
            period("p3", 5, tUpd)
            db.execSQL(
                "INSERT INTO period_config_log (id,period_id,field,old_value,new_value,changed_at) " +
                    "VALUES ('l3','p3','本期吃饭天数','5','0',${tLog + 10_000L})"
            )

            fun cap(id: String, amount: Long, at: Long, mark: String, status: String = "PENDING", order: String = "") =
                db.execSQL(
                    "INSERT INTO captures (id,fingerprint,source,package_name,amount_cents,merchant," +
                        "date,captured_at,kind,title,status,order_no,paid_at,paid_at_source," +
                        "merchant_full,placeholder,page_mark) " +
                        "VALUES ('$id','fp-$id','微信支付','com.tencent.mm',$amount,'微信支付','2026-12-15'," +
                        "$at,'EXPENSE','无障碍捕获','$status','$order',0,'','',0,'$mark')"
                )

            val t0 = 1_766_000_000_000L
            // 1) 会话列表里同一行，隔天重读：指纹只差日期段 → 并成一条
            cap("m1", 1_200L, t0, "T|com.tencent.mm|EXPENSE|2026-12-15|12:17:00|1200")
            cap("m2", 1_200L, t0 + 24 * 60 * 60_000L, "T|com.tencent.mm|EXPENSE|2026-12-16|12:17:00|1200")
            // 已核对的那条要留下，且不许被降级
            cap("m3", 1_200L, t0 - 60_000L, "T|com.tencent.mm|EXPENSE|2026-12-14|12:17:00|1200", status = "ACCEPTED")
            // 2) 同一页但单号不同 → 两笔真消费，一条都不许并
            cap("o1", 1_200L, t0, "T|com.tencent.mm|EXPENSE|2026-12-15|12:17:00|1200", order = "4500000000000000000101")
            cap("o2", 1_200L, t0 + 24 * 60 * 60_000L, "T|com.tencent.mm|EXPENSE|2026-12-16|12:17:00|1200", order = "4500000000000000000102")
            // 3) 金额不同 → 不是同一页
            cap("x1", 1_500L, t0, "T|com.tencent.mm|EXPENSE|2026-12-15|12:17:00|1500")
        }

        val db = helperDb()
        assertEquals("升级后版本号应为 $DbHelper.DB_VERSION", DbHelper.DB_VERSION, db.version)

        fun str(sql: String): String =
            db.rawQuery(sql, null).use { if (it.moveToFirst()) it.getString(0) ?: "" else "<none>" }

        fun count(sql: String): Int =
            db.rawQuery(sql, null).use { if (it.moveToFirst()) it.getInt(0) else -1 }

        assertEquals("优先用配置留痕的时间", Dates.fromEpochMillis(tLog), str("SELECT floor_days_set_on FROM periods WHERE id='p1'"))
        assertEquals("没手填过的账期设定日留空", "", str("SELECT floor_days_set_on FROM periods WHERE id='p2'"))
        assertEquals("只有「清空成 0」的留痕不算数，退回 updated_at", Dates.fromEpochMillis(tUpd), str("SELECT floor_days_set_on FROM periods WHERE id='p3'"))

        assertEquals("同一页隔天重读的三条只能剩一条", 1, count("SELECT COUNT(*) FROM captures WHERE amount_cents = 1200 AND order_no = ''"))
        assertEquals("留下的必须是已核对那条", 1, count("SELECT COUNT(*) FROM captures WHERE order_no = '' AND status = 'ACCEPTED'"))
        assertEquals("不同单号的两笔都要留着", 2, count("SELECT COUNT(*) FROM captures WHERE order_no LIKE '450000000000000000010%'"))
        assertEquals("金额不同的不受影响", 1, count("SELECT COUNT(*) FROM captures WHERE amount_cents = 1500"))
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

        // ---- periods：v5 加了阈值/模板 4 列，v7 加了吃饭吃好档，v8 拆池加两列 ----
        db.execSQL(
            """CREATE TABLE periods (
                id text PRIMARY KEY NOT NULL, name text NOT NULL,
                start_date text NOT NULL, end_date text NOT NULL,
                income_cents integer NOT NULL, fixed_cents integer NOT NULL,
                base_cents integer NOT NULL, flex_cents integer NOT NULL,
                floor_daily_cents integer DEFAULT 2500 NOT NULL,
                ${if (version >= 30) "floor_days_override integer DEFAULT 0 NOT NULL," else ""}
                ${if (version >= 33) "floor_days_set_on text DEFAULT '' NOT NULL," else ""}
                ${if (version >= 7) "meal_target_daily_cents integer DEFAULT 0 NOT NULL," else ""}
                ${if (version >= 8) """
                    daily_cents integer DEFAULT 0 NOT NULL,
                    pleasure_cents integer DEFAULT 0 NOT NULL,
                """ else ""}
                ${if (version >= 5) """
                    warn_flex_ratio integer DEFAULT 70 NOT NULL,
                    orange_streak_days integer DEFAULT 2 NOT NULL,
                    note_template text DEFAULT '' NOT NULL,
                    config_from_period_id text DEFAULT '' NOT NULL,
                """ else ""}
                created_at integer NOT NULL, updated_at integer NOT NULL)"""
        )

        // ---- bills：v4 imported / v5 记账口径 10 列 / v6 tags ----
        db.execSQL(
            """CREATE TABLE bills (
                id text PRIMARY KEY NOT NULL, period_id text NOT NULL, date text NOT NULL,
                amount_cents integer NOT NULL, category_id text NOT NULL,
                type text DEFAULT 'EXPENSE' NOT NULL, need_type text NOT NULL,
                pool text NOT NULL, note text DEFAULT '' NOT NULL,
                ${if (version >= 6) "tags text DEFAULT '' NOT NULL," else ""}
                is_breach integer DEFAULT 0 NOT NULL,
                breach_reason text DEFAULT '' NOT NULL,
                ${if (version >= 4) "imported integer DEFAULT 0 NOT NULL," else ""}
                ${if (version >= 5) """
                    excluded_from_period integer DEFAULT 0 NOT NULL,
                    exclude_reason text DEFAULT '' NOT NULL,
                    account_id text DEFAULT '' NOT NULL,
                    settle_status text DEFAULT 'SETTLED' NOT NULL,
                    repayment_id text DEFAULT '' NOT NULL,
                    reimburse_ref_id text DEFAULT '' NOT NULL,
                    source_order_no text DEFAULT '' NOT NULL,
                    import_batch_id text DEFAULT '' NOT NULL,
                    date_time text DEFAULT '' NOT NULL,
                    period_mismatch integer DEFAULT 0 NOT NULL,
                    ${if (version >= 8) "refund_of_bill_id text DEFAULT '' NOT NULL," else ""}
                """ else ""}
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
            // v26 补五列（单号/支付时刻/全称/占位）；v27 再补页面指纹。
            val extra = mutableListOf<String>()
            if (version >= 26) {
                extra += listOf(
                    "order_no text DEFAULT '' NOT NULL",
                    "paid_at integer DEFAULT 0 NOT NULL",
                    "paid_at_source text DEFAULT '' NOT NULL",
                    "merchant_full text DEFAULT '' NOT NULL",
                    "placeholder integer DEFAULT 0 NOT NULL"
                )
            }
            if (version >= 27) extra += "page_mark text DEFAULT '' NOT NULL"
            val extraSql = if (extra.isEmpty()) "" else ",\n" + extra.joinToString(",\n")
            db.execSQL(
                """CREATE TABLE captures (
                    id text PRIMARY KEY NOT NULL, fingerprint text NOT NULL,
                    source text NOT NULL, package_name text NOT NULL,
                    amount_cents integer NOT NULL, merchant text DEFAULT '' NOT NULL,
                    date text NOT NULL, captured_at integer NOT NULL,
                    kind text NOT NULL, title text DEFAULT '' NOT NULL,
                    status text DEFAULT 'PENDING' NOT NULL$extraSql)"""
            )
            db.execSQL("CREATE INDEX captures_status_idx ON captures(status)")
            db.execSQL("CREATE INDEX captures_fp_idx ON captures(fingerprint, captured_at)")
            if (version >= 26) {
                db.execSQL(
                    "CREATE UNIQUE INDEX captures_order_uidx " +
                        "ON captures(package_name, order_no) WHERE order_no <> ''"
                )
                db.execSQL("CREATE INDEX captures_order_idx ON captures(order_no)")
            }
            if (version >= 27) {
                db.execSQL("CREATE INDEX captures_mark_idx ON captures(page_mark, captured_at)")
            }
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
        if (version >= 5) createV5Tables(db)
        // v9：账期配置修改留痕表。与 Database.createPeriodConfigLog 逐字一致——
        // DB_VERSION 升到 10 后，legacy=9 也在循环里，少了这张表 parity 就该红。
        if (version >= 9) {
            db.execSQL(
                """CREATE TABLE period_config_log (
                    id text PRIMARY KEY NOT NULL,
                    period_id text NOT NULL,
                    field text NOT NULL,
                    old_value text NOT NULL,
                    new_value text NOT NULL,
                    changed_at integer NOT NULL,
                    FOREIGN KEY (period_id) REFERENCES periods(id) ON DELETE cascade)"""
            )
            db.execSQL(
                "CREATE INDEX period_config_log_period_idx ON period_config_log(period_id, changed_at)"
            )
        }

        db.version = version
        db.close()
    }

    /**
     * v5 的五张新表。
     *
     * 列定义与 `Database.create*` **逐字一致**：SchemaParity 比的是 PRAGMA
     * 的 type / notnull / dflt_value，差一个引号都会红。这不是复制粘贴偷懒，
     * 而是「历史结构」本来就应该被写死一份——复用 onCreate 等于自己跟自己对答案。
     */
    private fun createV5Tables(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE accounts (
                id text PRIMARY KEY NOT NULL,
                name text NOT NULL,
                kind text DEFAULT 'ASSET' NOT NULL,
                initial_cents integer DEFAULT 0 NOT NULL,
                sort_order integer DEFAULT 0 NOT NULL,
                archived integer DEFAULT 0 NOT NULL,
                created_at integer NOT NULL,
                updated_at integer NOT NULL
            )"""
        )
        db.execSQL(
            """CREATE TABLE repayments (
                id text PRIMARY KEY NOT NULL,
                period_id text NOT NULL,
                account_id text NOT NULL,
                date text NOT NULL,
                amount_cents integer NOT NULL,
                diff_cents integer DEFAULT 0 NOT NULL,
                diff_reason text DEFAULT '' NOT NULL,
                note text DEFAULT '' NOT NULL,
                created_at integer NOT NULL,
                updated_at integer NOT NULL,
                FOREIGN KEY (period_id) REFERENCES periods(id) ON DELETE cascade
            )"""
        )
        db.execSQL(
            """CREATE TABLE category_rules (
                id text PRIMARY KEY NOT NULL,
                keyword text NOT NULL,
                category_id text NOT NULL,
                need_type text DEFAULT 'NEED' NOT NULL,
                pool text DEFAULT 'BASE' NOT NULL,
                direction text DEFAULT 'EXPENSE' NOT NULL,
                priority integer DEFAULT 100 NOT NULL,
                enabled integer DEFAULT 1 NOT NULL,
                builtin integer DEFAULT 1 NOT NULL,
                hit_count integer DEFAULT 0 NOT NULL,
                created_at integer NOT NULL,
                updated_at integer NOT NULL
            )"""
        )
        db.execSQL(
            """CREATE TABLE import_batches (
                id text PRIMARY KEY NOT NULL,
                file_name text NOT NULL,
                source_kind text NOT NULL,
                header_row integer DEFAULT 0 NOT NULL,
                total_rows integer DEFAULT 0 NOT NULL,
                imported_rows integer DEFAULT 0 NOT NULL,
                skip_zero integer DEFAULT 0 NOT NULL,
                skip_dup integer DEFAULT 0 NOT NULL,
                skip_closed integer DEFAULT 0 NOT NULL,
                skip_other integer DEFAULT 0 NOT NULL,
                expense_cents integer DEFAULT 0 NOT NULL,
                income_cents integer DEFAULT 0 NOT NULL,
                period_id text DEFAULT '' NOT NULL,
                undone integer DEFAULT 0 NOT NULL,
                created_at integer NOT NULL
            )"""
        )
        db.execSQL(
            """CREATE TABLE documents (
                id text PRIMARY KEY NOT NULL,
                kind text DEFAULT 'ANNOUNCEMENT' NOT NULL,
                title text NOT NULL,
                body_md text DEFAULT '' NOT NULL,
                version_tag text DEFAULT '' NOT NULL,
                sort_order integer DEFAULT 0 NOT NULL,
                is_read integer DEFAULT 0 NOT NULL,
                published_at integer NOT NULL,
                updated_at integer NOT NULL
            )"""
        )
    }
}
