package com.xm.expense

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.xm.expense.data.DbHelper
import com.xm.expense.data.Prefs
import com.xm.expense.data.Repo
import com.xm.expense.domain.Dates
import com.xm.expense.ui.AppState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * 启动路径本地验证（不需要真机 / 模拟器）。
 *
 * 用 Robolectric 在 JVM 上拉起真实的 Android 运行时：
 * 真的 Application.onCreate、真的 SQLite、真的 SQLiteOpenHelper.onUpgrade。
 *
 * 这一组的存在理由：v0.3 的事故是「创建完账期就闪退，之后永远打不开」。
 * 光靠纯函数单测证明不了「装上能不能启动」，必须在真 Android 框架里走一遍。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StartupTest {

    private lateinit var ctx: Context

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        resetRepo()
        ctx.deleteDatabase(DbHelper.DB_NAME)
    }

    @After
    fun tearDown() {
        resetRepo()
        ctx.deleteDatabase(DbHelper.DB_NAME)
    }

    /** Repo 是进程级单例，测试之间必须重置，否则会拿到上一个测试的 context。 */
    private fun resetRepo() {
        val f = Repo::class.java.getDeclaredField("instance")
        f.isAccessible = true
        f.set(null, null)
    }

    // ---------------- 1. Application 本身 ----------------

    @Test
    fun `Application 启动完成，崩溃日志已挂载`() {
        assertTrue(ctx is XMExpenseApp)
        val dir = File(ctx.filesDir, "crashes")
        // 目录可能为空，但 CrashLogger.install 必须已经跑过且没抛异常
        assertTrue("崩溃日志目录应可创建", dir.exists() || dir.mkdirs())
    }

    // ---------------- 2. 全新安装首次打开 ----------------

    @Test
    fun `全新安装首次启动：建库成功且 AppState 能构造`() {
        val state = AppState(ctx)
        assertEquals(0, state.periods.size)
        assertNull(state.period)
        assertNull(state.snapshot)
        assertTrue("分类必须已种入", state.categories.isNotEmpty())
        // 数据库文件真的落地了
        assertTrue(ctx.getDatabasePath(DbHelper.DB_NAME).exists())
    }

    // ---------------- 3. 事故复现：坏日期账期不许再崩 ----------------

    @Test
    fun `库里遗留坏日期账期时，启动不崩且账期被隔离`() {
        // 先正常建一次库
        DbHelper(ctx).writableDatabase

        // 模拟 v0.3 里被写进去的坏数据：日期格式不是 yyyy-MM-dd
        DbHelper(ctx).writableDatabase.execSQL(
            """INSERT INTO periods
               (id, name, start_date, end_date, income_cents, fixed_cents, base_cents,
                flex_cents, floor_daily_cents, created_at, updated_at)
               VALUES ('p_bad','坏账期','2026-1-5','2026-2-4',500000,0,300000,200000,2500,1,1)"""
        )
        // 另一条看似正常、但结束早于开始的
        DbHelper(ctx).writableDatabase.execSQL(
            """INSERT INTO periods
               (id, name, start_date, end_date, income_cents, fixed_cents, base_cents,
                flex_cents, floor_daily_cents, created_at, updated_at)
               VALUES ('p_rev','倒序','2026-12-30','2026-12-01',500000,0,300000,200000,2500,1,1)"""
        )

        // 关键断言：这一步在 v0.3 会抛 DateTimeParseException，也就是「打不开」
        val state = AppState(ctx)

        assertEquals("两个坏账期都应被隔离", 2, state.brokenPeriods.size)
        assertEquals(0, state.periods.size)
        assertNull(state.period)
        assertNull("没有可用账期时不生成快照", state.snapshot)
    }

    @Test
    fun `正常账期与坏账期混在一起时，App 只展示正常那个`() {
        val good = Repo.get(ctx).insertPeriod(
            name = "正常", startDate = "2026-12-01", endDate = "2026-12-30",
            incomeCents = 500000, fixedCents = 100000, baseCents = 300000,
            dailyCents = 100000, floorDailyCents = 2500
        )
        DbHelper(ctx).writableDatabase.execSQL(
            """INSERT INTO periods
               (id, name, start_date, end_date, income_cents, fixed_cents, base_cents,
                flex_cents, floor_daily_cents, created_at, updated_at)
               VALUES ('p_bad','坏账期','2026/12/05','2026-12-30',500000,0,300000,200000,2500,1,1)"""
        )

        val state = AppState(ctx)
        assertEquals(1, state.periods.size)
        assertEquals(good.id, state.period?.id)
        assertEquals(1, state.brokenPeriods.size)
        assertNotNull("正常账期要能算出快照", state.snapshot)
    }

    // ---------------- 4. 数据库升级 ----------------

    @Test
    fun `v3 旧库升到 v4：账单一条不少，imported 列到位`() {
        // 手搓一个 v3 结构的库（bills 没有 imported 列，没有 fixed_items 表）
        val file = ctx.getDatabasePath(DbHelper.DB_NAME)
        file.parentFile?.mkdirs()
        val old = SQLiteDatabase.openOrCreateDatabase(file, null)
        old.execSQL(
            """CREATE TABLE periods (id text PRIMARY KEY NOT NULL, name text NOT NULL,
               start_date text NOT NULL, end_date text NOT NULL, income_cents integer NOT NULL,
               fixed_cents integer NOT NULL, base_cents integer NOT NULL, flex_cents integer NOT NULL,
               floor_daily_cents integer DEFAULT 2500 NOT NULL,
               created_at integer NOT NULL, updated_at integer NOT NULL)"""
        )
        old.execSQL(
            """CREATE TABLE bills (id text PRIMARY KEY NOT NULL, period_id text NOT NULL,
               date text NOT NULL, amount_cents integer NOT NULL, category_id text NOT NULL,
               type text DEFAULT 'EXPENSE' NOT NULL, need_type text NOT NULL, pool text NOT NULL,
               note text DEFAULT '' NOT NULL, is_breach integer DEFAULT 0 NOT NULL,
               breach_reason text DEFAULT '' NOT NULL,
               created_at integer NOT NULL, updated_at integer NOT NULL)"""
        )
        old.execSQL(
            """CREATE TABLE categories (id text PRIMARY KEY NOT NULL, name text NOT NULL,
               default_need text NOT NULL, sort_order integer DEFAULT 0 NOT NULL,
               is_income integer DEFAULT 0 NOT NULL)"""
        )
        old.execSQL(
            """CREATE TABLE intents (id text PRIMARY KEY NOT NULL, title text NOT NULL,
               amount_cents integer NOT NULL, category_id text DEFAULT '' NOT NULL,
               created_period_id text NOT NULL, target_period_id text DEFAULT '' NOT NULL,
               status text DEFAULT 'PENDING' NOT NULL,
               created_at integer NOT NULL, updated_at integer NOT NULL)"""
        )
        old.execSQL(
            """CREATE TABLE captures (id text PRIMARY KEY NOT NULL, fingerprint text NOT NULL,
               source text NOT NULL, package_name text NOT NULL, amount_cents integer NOT NULL,
               merchant text DEFAULT '' NOT NULL, date text NOT NULL, captured_at integer NOT NULL,
               kind text NOT NULL, title text DEFAULT '' NOT NULL,
               status text DEFAULT 'PENDING' NOT NULL)"""
        )
        old.execSQL(
            """INSERT INTO periods VALUES ('p3','老账期','2026-11-30','2026-12-29',
               500000,100000,300000,100000,2500,1,1)"""
        )
        old.execSQL(
            """INSERT INTO bills VALUES ('b1','p3','2026-12-01',1550,'c_meal','EXPENSE',
               'NEED','BASE','午餐',0,'',1,1)"""
        )
        old.execSQL(
            """INSERT INTO bills VALUES ('b2','p3','2026-12-02',2000,'c_meal','EXPENSE',
               'NEED','BASE','晚饭',0,'',1,1)"""
        )
        old.version = 3
        old.close()

        // 以当前版本打开 → 触发 onUpgrade(3 -> 4)
        val db = DbHelper(ctx).writableDatabase
        assertEquals(DbHelper.DB_VERSION, db.version)
        assertEquals("升级不许丢账单", 2, count(db, "bills"))
        assertEquals("老账期要保留", 1, count(db, "periods"))

        // imported 列存在且默认 0
        db.rawQuery("SELECT imported FROM bills WHERE id='b1'", null).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(0, c.getInt(0))
        }
        // fixed_items 表建好了
        assertEquals(0, count(db, "fixed_items"))

        // 升级后照样能正常启动
        val state = AppState(ctx)
        assertEquals(1, state.periods.size)
        assertEquals(0, state.brokenPeriods.size)
        assertEquals(3550L, state.snapshot!!.base.spent)
    }

    @Test
    fun `升级脚本重复执行不报错`() {
        val helper = DbHelper(ctx)
        val db = helper.writableDatabase
        // 模拟极端情况：同一次升级路径被走两遍（ALTER 重复执行会抛 duplicate column）
        helper.onUpgrade(db, 3, 4)
        helper.onUpgrade(db, 3, 4)
        // 老版本的升级链也重走一遍，同样不许炸
        helper.onUpgrade(db, 1, 4)
        assertEquals(DbHelper.DB_VERSION, db.version)
    }

    // ---------------- 5. 创建账期后立刻可用 ----------------

    @Test
    fun `通过 AppState 建账期后能立刻出快照，不需要重启`() {
        val state = AppState(ctx)
        val err = state.createPeriod(
            name = "12月", startDate = "2026-12-01", endDate = "2026-12-30",
            incomeCents = 200000, fixedCents = 45400, baseCents = 90000, dailyCents = 64600
        )
        assertNull("合法输入必须成功", err)
        assertNotNull("账期要立刻出现在列表", state.period)
        assertNotNull("快照要立刻算出来", state.snapshot)
        assertEquals(30, state.snapshot!!.totalDays)
        assertEquals(3000L, state.snapshot!!.baseDaily)
        // 再 refresh 一次模拟切回前台，不许崩
        state.refresh()
        assertNotNull(state.snapshot)
    }

    @Test
    fun `非法日期建账期被拒绝，且不会写进库`() {
        val state = AppState(ctx)
        for (bad in listOf("2026-1-5", "2026/12/01", "2026-02-30", "", "abc")) {
            val err = state.createPeriod(
                name = "x", startDate = bad, endDate = "2026-12-30",
                incomeCents = 200000, fixedCents = 0, baseCents = 100000, dailyCents = 100000
            )
            assertNotNull("$bad 应被拒绝", err)
        }
        assertEquals("拒绝的输入一律不许落库", 0, Repo.get(ctx).periods().size)
    }

    @Test
    fun `结束早于开始时被拒绝`() {
        val state = AppState(ctx)
        val err = state.createPeriod(
            name = "x", startDate = "2026-12-30", endDate = "2026-12-01",
            incomeCents = 200000, fixedCents = 0, baseCents = 100000, dailyCents = 100000
        )
        assertNotNull(err)
        assertEquals(0, Repo.get(ctx).periods().size)
    }

    // ---------------- 5.1 账期命名与配置继承 ----------------

    @Test
    fun `名字留空时按天数最多的月份自动命名`() {
        val state = AppState(ctx)
        // 11-30 到 12-31：11 月 1 天、12 月 31 天 → 12月账期
        val err = state.createPeriod(
            name = "", startDate = "2026-11-30", endDate = "2026-12-31",
            incomeCents = 200000, fixedCents = 0, baseCents = 100000, dailyCents = 100000
        )
        assertNull(err)
        assertEquals("12月账期", state.period?.name)
    }

    @Test
    fun `用户自己写的名字不被自动命名覆盖`() {
        val state = AppState(ctx)
        state.createPeriod(
            name = "十二月吃饭", startDate = "2026-11-30", endDate = "2026-12-31",
            incomeCents = 200000, fixedCents = 0, baseCents = 100000, dailyCents = 100000
        )
        assertEquals("十二月吃饭", state.period?.name)
    }

    @Test
    fun `新建账期记录继承来源，但不复制上期流水`() {
        val state = AppState(ctx)
        state.createPeriod(
            name = "", startDate = "2026-11-30", endDate = "2026-12-29",
            incomeCents = 200000, fixedCents = 45400, baseCents = 90000, dailyCents = 64600,
            warnFlexRatio = 60, orangeStreakDays = 3, noteTemplate = "食堂"
        )
        val first = state.period!!
        state.addBill(
            amountCents = 1550, categoryId = "c_meal", needType = com.xm.expense.domain.NeedType.NEED,
            date = "2026-12-01", note = "午餐", forceFromBase = false
        )
        assertEquals(1, state.bills.size)

        // 建第二个账期，挂上继承来源
        state.createPeriod(
            name = "", startDate = "2026-12-30", endDate = "2027-01-28",
            incomeCents = 200000, fixedCents = 45400, baseCents = 90000, dailyCents = 64600,
            warnFlexRatio = first.warnFlexRatio, orangeStreakDays = first.orangeStreakDays,
            noteTemplate = first.noteTemplate, inheritFromId = first.id
        )
        val second = state.period!!

        assertEquals("继承来源要落库", first.id, second.configFromPeriodId)
        assertEquals(60, second.warnFlexRatio)
        assertEquals(3, second.orangeStreakDays)
        assertEquals("食堂", second.noteTemplate)
        assertEquals("新账期不许带上期流水", 0, state.bills.size)
        assertEquals("上期账单还在库里", 1, Repo.get(ctx).bills(first.id).size)
        assertEquals("latestPeriod 应返回最新那个", second.id, state.latestPeriod()?.id)
    }

    @Test
    fun `必扣池条目随账期各自独立`() {
        val state = AppState(ctx)
        state.createPeriod(
            name = "", startDate = "2026-11-30", endDate = "2026-12-29",
            incomeCents = 200000, fixedCents = 25500, baseCents = 90000, dailyCents = 84500,
            fixedItems = listOf("话费" to 5500L, "电费" to 20000L)
        )
        val first = state.period!!
        assertEquals(listOf("话费", "电费"), state.fixedItemsOf(first.id).map { it.name })

        // 新账期用不同的必扣项，上期明细不许被覆盖
        state.createPeriod(
            name = "", startDate = "2026-12-30", endDate = "2027-01-28",
            incomeCents = 200000, fixedCents = 19900, baseCents = 90000, dailyCents = 90100,
            fixedItems = listOf("开卡费" to 19900L)
        )
        assertEquals(listOf("开卡费"), state.fixedItems.map { it.name })
        assertEquals("上期明细不能被改写", listOf("话费", "电费"), state.fixedItemsOf(first.id).map { it.name })
    }

    // ---------------- 6. 反复启动 ----------------

    @Test
    fun `连续多次构造 AppState 模拟反复打开，不会累积异常`() {
        val first = AppState(ctx)
        first.createPeriod(
            name = "12月", startDate = "2026-12-01", endDate = "2026-12-30",
            incomeCents = 200000, fixedCents = 0, baseCents = 100000, dailyCents = 100000
        )
        repeat(5) {
            val s = AppState(ctx)
            assertEquals(1, s.periods.size)
            assertEquals(0, s.brokenPeriods.size)
            assertNotNull(s.snapshot)
        }
    }

    @Test
    fun `坏账期被用户删掉之后恢复正常`() {
        DbHelper(ctx).writableDatabase.execSQL(
            """INSERT INTO periods
               (id, name, start_date, end_date, income_cents, fixed_cents, base_cents,
                flex_cents, floor_daily_cents, created_at, updated_at)
               VALUES ('p_bad','坏','2026-1-5','2026-2-4',500000,0,300000,200000,2500,1,1)"""
        )
        val state = AppState(ctx)
        assertEquals(1, state.brokenPeriods.size)

        state.deletePeriod("p_bad")
        assertEquals(0, state.brokenPeriods.size)
        assertEquals(0, state.periods.size)
    }

    private fun count(db: SQLiteDatabase, table: String): Int =
        db.rawQuery("SELECT COUNT(*) FROM $table", null).use { c ->
            c.moveToFirst(); c.getInt(0)
        }
}
