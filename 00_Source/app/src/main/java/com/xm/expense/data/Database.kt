package com.xm.expense.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.xm.expense.domain.Dates
import com.xm.expense.domain.DefaultCategories
import com.xm.expense.domain.PageMark

/** 内置帮助《怎么用：吃饭安全底线》的当前正文（v0.32 起；老用户升级由 addV34 覆盖）。 */
private val HELP_DOC_BODY: String = """
# 怎么用：吃饭安全底线

新版预算只有两个数：**余额** 和 **吃饭安全底线**。

## 余额
生活费到账建一个账期，填入到账总额。**余额 = 到账总额 + 到账外收入 − 支出**：
- 到账总额：账期里填的生活费；所有支出（吃饭与不吃饭）都从余额扣
- 到账外收入：兼职、奖学金、礼金、其他收入会直接加到余额；
  「生活费」分类与到账是同一笔钱，记了不会重复加
- 退款会冲减支出，余额跟着回升

## 吃饭安全底线
- 安全底线 = 剩余天数（含今天）× 每日吃饭保底
- 每日保底在账期里设置（默认 25 元/天），保底金额就是
  「每天至少要留出多少吃饭钱」
- 每过完一天，底线自动降一档；当天吃多吃少不影响底线，
  省下的钱留在余额里作缓冲

## 保护开关
- **开启**：非吃饭消费会把余额压到底线以下时，先弹风险提示、
  由你确认后才记；吃饭支出不受限制，可以消耗底线内的资金
- **关闭**：不校验底线、无提醒，底线数字仅作展示参考

## 预算提醒
- 开启后每笔收支入账时推一条普通通知，展示金额、余额与
  可自由支配额度；点开通知直接回到账本
- 没有常驻提醒，也不为任何机型做特殊适配

## 导入账单
导入的账单不参与余额与底线，只进流水与统计。

## 数据在哪
没有云端，账本只在这台手机上。
换手机、做备份，用设置里的「导出 JSON」。
""".trimIndent()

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

        /**
         * 版本历史：
         *  2  captures（通知待确认）
         *  3  categories.is_income（收入分类）
         *  4  fixed_items + bills.imported
         *  5  periods 阈值/模板、bills 记账口径 10 列、accounts / repayments /
         *     category_rules / import_batches / documents 五张新表
         *  6  bills.tags（自定义标签，逗号分隔）
         *  7  periods.meal_target_daily_cents（吃饭双档位的「吃好档」）
         *  8  弹性快乐池拆成 日常弹性 + 弹性享乐（periods.daily_cents / pleasure_cents），
         *     bills.refund_of_bill_id（退款指向原消费）
         *  9  饮品四分类（咖啡/奶茶/饮料/水）+ category_rules 关键词表重排 +
         *     period_config_log（账期配置修改留痕）
         *  10 无结构变更，只为给老用户补发 v0.9 / v0.9.1 更新公告
         *     （v0.9 发版时漏了公告，这次一起补上）
         *  11 无结构变更。多池预算废弃，改为「单一余额 + 吃饭安全底线」：
         *     重写内置帮助文档（老文档教的拆池用法已不存在）
         *  26 captures 补单号/支付时刻/商户全称/占位四列（v0.29.0 识别链路重做）
         *  27 captures.page_mark（v0.29.1 页面指纹闸）
         *  28~31 纯公告（v0.29.2 读屏链路、v0.29.3 退款口径、v0.29.4 吃饭天数、
         *     v0.29.5 手填保底生效），无结构变更
         *  32 去重收紧（v0.30）：单号唯一索引从「包名 + 单号」改成「单号」全局唯一，
         *     并把历史遗留的同页/同价重复待核对合并成一条
         *  33 吃饭天数改倒数（v0.31）：periods 加 `floor_days_set_on`（手动天数的设定日）；
         *     顺手把「同一页隔天再读又冒出来」的存量重复待核对按内容键并掉
         *  34 纯公告与帮助文案更新（v0.32 余额口径）
         *  35 纯公告（v0.33.0-beta1 通知链路调整），无结构变更
         */
        const val DB_VERSION = 35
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
                daily_cents integer DEFAULT 0 NOT NULL,
                pleasure_cents integer DEFAULT 0 NOT NULL,
                floor_daily_cents integer DEFAULT 2500 NOT NULL,
                floor_days_override integer DEFAULT 0 NOT NULL,
                floor_days_set_on text DEFAULT '' NOT NULL,
                meal_target_daily_cents integer DEFAULT 0 NOT NULL,
                warn_flex_ratio integer DEFAULT 70 NOT NULL,
                orange_streak_days integer DEFAULT 2 NOT NULL,
                note_template text DEFAULT '' NOT NULL,
                config_from_period_id text DEFAULT '' NOT NULL,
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
                tags text DEFAULT '' NOT NULL,
                is_breach integer DEFAULT 0 NOT NULL,
                breach_reason text DEFAULT '' NOT NULL,
                imported integer DEFAULT 0 NOT NULL,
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
                refund_of_bill_id text DEFAULT '' NOT NULL,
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
        createV5Tables(db)
        createPeriodConfigLog(db)
        seedV5(db)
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
                status text DEFAULT 'PENDING' NOT NULL,
                order_no text DEFAULT '' NOT NULL,
                paid_at integer DEFAULT 0 NOT NULL,
                paid_at_source text DEFAULT '' NOT NULL,
                merchant_full text DEFAULT '' NOT NULL,
                placeholder integer DEFAULT 0 NOT NULL,
                page_mark text DEFAULT '' NOT NULL
            )"""
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS captures_status_idx ON captures(status)")
        db.execSQL("CREATE INDEX IF NOT EXISTS captures_fp_idx ON captures(fingerprint, captured_at)")
        // v0.29.1：页面指纹闸的索引。全新安装与升级路径各建一次（守卫会数次数）。
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS captures_mark_idx ON captures(page_mark, captured_at)"
        )
        // v0.29.0：全新安装也要有这道硬闸，不能只在升级路径里建。
        // v0.30：唯一键从「包名 + 单号」收紧成「单号」——同一笔从两个来源进来时
        // 包名可能不同（通知来自微信、详情页来自银行 App），按包名分组会各放一条。
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS captures_order_uidx " +
                "ON captures(order_no) WHERE order_no <> ''"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS captures_order_idx ON captures(order_no)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // 逐级 ALTER，绝不删表重建——那会清空用户的账本。
        if (oldVersion < 2) createCaptures(db)
        if (oldVersion < 3) addIncomeCategories(db)
        if (oldVersion < 4) addV4Columns(db)
        if (oldVersion < 5) addV5(db)
        if (oldVersion < 6) addV6(db)
        if (oldVersion < 7) addV7(db)
        if (oldVersion < 8) addV8(db)
        if (oldVersion < 9) addV9(db)
        if (oldVersion < 10) addV10(db)
        if (oldVersion < 11) addV11(db)
        if (oldVersion < 12) addV12(db)
        if (oldVersion < 13) addV13(db)
        if (oldVersion < 14) addV14(db)
        if (oldVersion < 15) addV15(db)
        if (oldVersion < 16) addV16(db)
        if (oldVersion < 17) addV17(db)
        if (oldVersion < 18) addV18(db)
        if (oldVersion < 19) addV19(db)
        if (oldVersion < 20) addV20(db)
        if (oldVersion < 21) addV21(db)
        if (oldVersion < 22) addV22(db)
        if (oldVersion < 23) addV23(db)
        if (oldVersion < 24) addV24(db)
        if (oldVersion < 25) addV25(db)
        if (oldVersion < 26) addV26(db)
        if (oldVersion < 27) addV27(db)
        if (oldVersion < 28) addV28(db)
        if (oldVersion < 29) addV29(db)
        if (oldVersion < 30) addV30(db)
        if (oldVersion < 31) addV31(db)
        if (oldVersion < 32) addV32(db)
        if (oldVersion < 33) addV33(db)
        if (oldVersion < 34) addV34(db)
        if (oldVersion < 35) addV35(db)
    }

    /**
     * v12：纯公告版本，**没有任何结构变更**。
     *
     * 用户在关于页发现「公告停在 v0.9.1」——因为 v0.10 之后每一版都只发了 GitHub Release，
     * 库里再没种过新公告。这里把 v0.14 → v0.17 的公告补齐（v0.10~v0.13 是私有协议试验期，
     * 相关代码已在 v0.14 清理，不单独立条目）。
     *
     * 和 v10 一样：seedDocuments 只在升级路径里跑，DB_VERSION 不动老用户就永远看不到。
     */
    private fun addV12(db: SQLiteDatabase) {
        seedDocuments(db)
    }

    /** v13：纯公告版本（v0.18 的岛排版与模板对照），无结构变更。 */
    private fun addV13(db: SQLiteDatabase) {
        seedDocuments(db)
    }

    /** v14：纯公告版本（v0.19 的左区图标换成位图），无结构变更。 */
    private fun addV14(db: SQLiteDatabase) {
        seedDocuments(db)
    }

    /** v15：纯公告版本（v0.20 的岛参数结构改正），无结构变更。 */
    private fun addV15(db: SQLiteDatabase) {
        seedDocuments(db)
    }

    /** v16：纯公告版本（v0.21 去掉右侧大图 + 点击跳转），无结构变更。 */
    private fun addV16(db: SQLiteDatabase) {
        seedDocuments(db)
    }

    /** v17：纯公告版本（v0.22 小图标换成 app 图标本身），无结构变更。 */
    private fun addV17(db: SQLiteDatabase) {
        seedDocuments(db)
    }

    /** v18：纯公告版本（v0.23 接回掐网闸门），无结构变更。 */
    private fun addV18(db: SQLiteDatabase) {
        seedDocuments(db)
    }

    /** v19：纯公告版本（v0.24 提升通知真的申请），无结构变更。 */
    private fun addV19(db: SQLiteDatabase) {
        seedDocuments(db)
    }

    /** v20：纯公告版本（v0.25 换成 recoverBuilder 真打提升申请），无结构变更。 */
    private fun addV20(db: SQLiteDatabase) {
        seedDocuments(db)
    }

    /** v21：纯公告版本（v0.26 前台服务代发岛卡），无结构变更。 */
    private fun addV21(db: SQLiteDatabase) {
        seedDocuments(db)
    }

    /** v22：纯公告版本（v0.27 主题），无结构变更。 */
    private fun addV22(db: SQLiteDatabase) {
        seedDocuments(db)
    }

    /** v23：纯公告版本（v0.28 小组件改版 + 账单详情页直读），无结构变更。 */
    private fun addV23(db: SQLiteDatabase) {
        seedDocuments(db)
    }

    /** v24：纯公告版本（v0.28.1 通知让位、只读账单详情页），无结构变更。 */
    private fun addV24(db: SQLiteDatabase) {
        seedDocuments(db)
    }

    /** v25：纯公告版本（v0.28.2 无障碍事件类型修正 + 连发三枪），无结构变更。 */
    private fun addV25(db: SQLiteDatabase) {
        seedDocuments(db)
    }

    /**
     * v26：让「一笔」在库里真的只有一行（v0.29.0）。
     *
     * 三件事：
     *  1. captures 补五列：`order_no` / `paid_at` / `paid_at_source` / `merchant_full` / `placeholder`。
     *     以前单号只被拼进 `fingerprint` 字符串、日期只到天，所以「准时间、准单号」
     *     就算解析出来了也存不住。
     *  2. 把老记录里 `pkg|order|单号` 的单号搬到 `order_no`，不然新唯一索引等于没数据。
     *  3. 建 **(package_name, order_no) 局部唯一索引**——去重从「应用层 if 查一下」
     *     变成数据库层拒绝。通知线程和无障碍线程同时写同一笔时，`if` 是会双写的，
     *     唯一索引不会。
     *
     * 建索引前先清掉可能存在的重复：保 rowid 最小的那条（最早的记录）。
     */
    private fun addV26(db: SQLiteDatabase) {
        val cols = listOf(
            Triple("order_no", "text", "''"),
            Triple("paid_at", "integer", "0"),
            Triple("paid_at_source", "text", "''"),
            Triple("merchant_full", "text", "''"),
            Triple("placeholder", "integer", "0")
        )
        for ((name, type, def) in cols) {
            if (!hasColumn(db, "captures", name)) {
                db.execSQL("ALTER TABLE captures ADD COLUMN $name $type DEFAULT $def NOT NULL")
            }
        }
        // 老单号从指纹里搬出来：fingerprint = "pkg|order|4500…"
        db.execSQL(
            "UPDATE captures SET order_no = substr(fingerprint, instr(fingerprint, '|order|') + 7) " +
                "WHERE order_no = '' AND instr(fingerprint, '|order|') > 0"
        )
        val uniqueSql =
            "CREATE UNIQUE INDEX IF NOT EXISTS captures_order_uidx " +
                "ON captures(package_name, order_no) WHERE order_no <> ''"
        runCatching { db.execSQL(uniqueSql) }.onFailure {
            db.execSQL(
                "DELETE FROM captures WHERE order_no <> '' AND rowid NOT IN " +
                    "(SELECT MIN(rowid) FROM captures WHERE order_no <> '' GROUP BY package_name, order_no)"
            )
            db.execSQL(uniqueSql)
        }
        db.execSQL("CREATE INDEX IF NOT EXISTS captures_order_idx ON captures(order_no)")
        seedDocuments(db)
    }

    /**
     * v27：加「页面指纹」列（v0.29.1，借自钱迹的 billMark 闸）。
     *
     * 只加列 + 索引，不动历史行：老记录的 page_mark 是空串，
     * 于是它们**不参与**这道闸——历史数据本来就没有「当初是从哪一页读的」这个信息，
     * 硬编一个出来只会误判。新读到的每一笔都带指纹，从这一版起生效。
     */
    private fun addV27(db: SQLiteDatabase) {
        if (!hasColumn(db, "captures", "page_mark")) {
            db.execSQL("ALTER TABLE captures ADD COLUMN page_mark text DEFAULT '' NOT NULL")
        }
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS captures_mark_idx ON captures(page_mark, captured_at)"
        )
        seedDocuments(db)
    }

    /** v28：纯公告版本（v0.29.2 的岛停留设置 + 读屏响应链路），无结构变更。 */
    private fun addV28(db: SQLiteDatabase) {
        seedDocuments(db)
    }

    /** v29：纯公告版本（v0.29.3 的退款口径修复），无结构变更。 */
    private fun addV29(db: SQLiteDatabase) {
        seedDocuments(db)
    }

    /**
     * v30：账期加「本期还要吃几天」。
     *
     * 老账期一律 0 = 自动（等于日历剩余天数），行为与升级前完全一致，
     * 不会因为升个版本把别人已经调好的预算改了。
     */
    private fun addV30(db: SQLiteDatabase) {
        if (!hasColumn(db, "periods", "floor_days_override")) {
            db.execSQL("ALTER TABLE periods ADD COLUMN floor_days_override integer DEFAULT 0 NOT NULL")
        }
        seedDocuments(db)
    }

    /** v31：纯公告版本，无结构变更（只修「手填单价不生效」与两处排版）。 */
    private fun addV31(db: SQLiteDatabase) {
        seedDocuments(db)
    }

    /**
     * v32：把「同一订单反复识别」的存量重复清掉（v0.30）。
     *
     * 先收紧唯一索引，再合并历史行。**不删表、不动账单**，只处理 captures 里
     * 明显是同一单的重复条目——这些行本来是待用户核对的，重复只会让他核对两遍。
     *
     * 合并规则见 [mergeDuplicateCaptures]：时间链式（相邻间隔 ≤ 30 分钟）成簇，
     * 两方都带**不同**单号的断开（那是两笔真消费）。
     */
    private fun addV32(db: SQLiteDatabase) {
        // 唯一键从 (package_name, order_no) 收紧到 order_no：同一笔可能从不同包名进来。
        runCatching { db.execSQL("DROP INDEX IF EXISTS captures_order_uidx") }
        db.execSQL(
            "DELETE FROM captures WHERE order_no <> '' AND rowid NOT IN " +
                "(SELECT MIN(rowid) FROM captures WHERE order_no <> '' GROUP BY order_no)"
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS captures_order_uidx " +
                "ON captures(order_no) WHERE order_no <> ''"
        )
        mergeDuplicateCaptures(db)
        seedDocuments(db)
    }

    /**
     * v33（v0.31）：
     *
     *  ① 账期加 `floor_days_set_on`：手动「还要吃几天」的设定日，
     *     天数从那天起每天减 1（`FloorBudget.snapshot` 读它）。
     *     老账期手填过天数的（override > 0）要按**当时设定那天**回填，
     *     不然升级当天会看见天数又满血了。
     *  ② 「同一页隔天再读一次又冒出来」的存量重复待核对按内容键并回一条。
     */
    private fun addV33(db: SQLiteDatabase) {
        if (!hasColumn(db, "periods", "floor_days_set_on")) {
            db.execSQL("ALTER TABLE periods ADD COLUMN floor_days_set_on text DEFAULT '' NOT NULL")
        }
        backfillFloorDaysSetOn(db)
        mergeSameReadingCaptures(db)
        seedDocuments(db)
    }

    /**
     * v34（v0.32）：纯口径修正 + 公告，**无表结构变更**。
     *
     * ① 首页余额改为「到账 + 到账外收入 − 支出」：其他收入会加到余额里，
     *    不再出现上方结余为正、下方余额为负的打架；
     * ② 内置帮助里「余额」一段同步改写，旧文案只说到账 − 支出。
     */
    private fun addV34(db: SQLiteDatabase) {
        db.execSQL(
            """UPDATE documents
               SET body_md = ?, updated_at = ?
               WHERE id = 'doc-v0.5-help'""".trimIndent(),
            arrayOf(HELP_DOC_BODY, System.currentTimeMillis())
        )
        seedDocuments(db)
    }

    /** v35：纯公告版本（v0.33.0-beta1 通知链路调整），无结构变更。 */
    private fun addV35(db: SQLiteDatabase) {
        seedDocuments(db)
    }

    /**
     * 给老账期回填「手填天数」的设定日（v0.31，一次性）。
     *
     * 来源按可靠度排：账期配置留痕里最近一次「本期吃饭天数」改成非 0 的时间 →
     * 账期自己的 updated_at → 今天。一个都读不到就写今天，至少别让列空着。
     */
    private fun backfillFloorDaysSetOn(db: SQLiteDatabase) {
        val pending = mutableListOf<Pair<String, String>>()

        db.rawQuery(
            "SELECT id, updated_at FROM periods " +
                "WHERE floor_days_override > 0 AND IFNULL(floor_days_set_on, '') = ''",
            null
        ).use { cur ->
            while (cur.moveToNext()) {
                val id = cur.getString(0) ?: continue
                val updatedAt = cur.getLong(1)
                val fromLog = runCatching {
                    db.rawQuery(
                        "SELECT changed_at FROM period_config_log " +
                            "WHERE period_id = ? AND field = '本期吃饭天数' " +
                            "AND new_value NOT LIKE '0%' ORDER BY changed_at DESC LIMIT 1",
                        arrayOf(id)
                    ).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
                }.getOrDefault(0L)
                val at = when {
                    fromLog > 0L -> fromLog
                    updatedAt > 0L -> updatedAt
                    else -> System.currentTimeMillis()
                }
                pending += id to Dates.fromEpochMillis(at)
            }
        }
        for ((id, date) in pending) {
            runCatching {
                db.execSQL("UPDATE periods SET floor_days_set_on = ? WHERE id = ?", arrayOf(date, id))
            }
        }
    }

    /**
     * 把「同一页隔天再读一次」堆出来的重复待核对并回一条（v0.31，一次性）。
     *
     * 分组键是 [PageMark.contentKey]（去掉日期段）：同一条读屏读数隔天再看，只有日期段不同。
     * 组里再按单号拆：**不同单号是两笔真消费，不并**；没单号的才归成一堆。
     * 保留谁：已核对 > 已忽略 > 待核对，同级取最早。**不删账单、不动余额。**
     */
    private fun mergeSameReadingCaptures(db: SQLiteDatabase) {
        data class Row(val id: String, val order: String, val status: String, val mark: String, val at: Long)

        val rows = mutableListOf<Row>()
        db.rawQuery(
            "SELECT id, order_no, status, page_mark, captured_at FROM captures " +
                "WHERE page_mark <> '' ORDER BY captured_at ASC",
            null
        ).use { cur ->
            while (cur.moveToNext()) {
                rows += Row(
                    id = cur.getString(0) ?: "",
                    order = cur.getString(1) ?: "",
                    status = cur.getString(2) ?: "PENDING",
                    mark = cur.getString(3) ?: "",
                    at = cur.getLong(4)
                )
            }
        }
        if (rows.size < 2) return

        fun rank(status: String): Int = when (status) {
            "ACCEPTED" -> 0
            "IGNORED" -> 1
            else -> 2
        }

        rows.groupBy { PageMark.contentKey(it.mark) }.forEach { (_, group) ->
            group.groupBy { it.order }.forEach { (_, same) ->
                if (same.size < 2) return@forEach
                val keep = same.sortedWith(compareBy({ rank(it.status) }, { it.at })).first()
                same.filter { it.id != keep.id }.forEach {
                    runCatching { db.execSQL("DELETE FROM captures WHERE id = ?", arrayOf(it.id)) }
                }
            }
        }
    }

    /**
     * 合并 captures 里的历史重复行（v0.30，一次性）。
     *
     * 为什么按「时间链」而不是按「一根 SQL 分组」：同一笔支付会在 20 分钟内被读好几次
     * （通知占位 → 结果页 → 详情页），每次 captured_at 不同；按整段分组会把
     * 同一天上午与下午各一笔同价消费也并进来。相邻间隔 30 分钟的链式分组正好卡住
     * 「同一次支付行为」的范围。
     *
     * 保留谁：已核对 > 已忽略 > 待核对，同级取最早；保留行缺单号时从簇内补上。
     */
    private fun mergeDuplicateCaptures(db: SQLiteDatabase) {
        data class Row(
            val id: String,
            val pkg: String,
            val amount: Long,
            val kind: String,
            val date: String,
            val order: String,
            val status: String,
            val at: Long
        )

        val rows = mutableListOf<Row>()
        db.rawQuery(
            "SELECT id, package_name, amount_cents, kind, date, order_no, status, captured_at " +
                "FROM captures ORDER BY package_name, amount_cents, kind, date, captured_at ASC",
            null
        ).use { cur ->
            while (cur.moveToNext()) {
                rows += Row(
                    id = cur.getString(0),
                    pkg = cur.getString(1) ?: "",
                    amount = cur.getLong(2),
                    kind = cur.getString(3) ?: "",
                    date = cur.getString(4) ?: "",
                    order = cur.getString(5) ?: "",
                    status = cur.getString(6) ?: "PENDING",
                    at = cur.getLong(7)
                )
            }
        }

        fun rank(status: String): Int = when (status) {
            "ACCEPTED" -> 0
            "IGNORED" -> 1
            else -> 2
        }

        rows.groupBy { "${it.pkg}|${it.amount}|${it.kind}|${it.date}" }.forEach { (_, group) ->
            var cluster = mutableListOf<Row>()

            fun flush() {
                if (cluster.isEmpty()) return
                if (cluster.size > 1) {
                    val keep = cluster.sortedWith(compareBy({ rank(it.status) }, { it.at })).first()
                    val order = cluster.firstOrNull { it.order.isNotBlank() }?.order.orEmpty()
                    // 先删多余行、再补单号：顺序反了的话 UPDATE 会撞上「还挂着同一个单号」
                    // 的那一行（唯一索引），补全被 runCatching 静默吞掉，单号就丢了。
                    cluster.filter { it.id != keep.id }.forEach {
                        runCatching { db.execSQL("DELETE FROM captures WHERE id = ?", arrayOf(it.id)) }
                    }
                    if (order.isNotEmpty() && keep.order.isBlank()) {
                        runCatching {
                            db.execSQL(
                                "UPDATE captures SET order_no = ? WHERE id = ?",
                                arrayOf(order, keep.id)
                            )
                        }
                    }
                }
                cluster = mutableListOf()
            }

            for (row in group) {
                if (cluster.isEmpty()) {
                    cluster += row
                    continue
                }
                val prev = cluster.last()
                val within30Min = row.at - prev.at <= 30 * 60 * 1000L
                // 两个不同单号 = 两笔真消费，断开成新簇，谁也不合并谁。
                val bothOrders = prev.order.isNotBlank() && row.order.isNotBlank()
                val conflict = bothOrders && prev.order != row.order
                if (within30Min && !conflict) cluster += row else { flush(); cluster += row }
            }
            flush()
        }
    }

    /**
     * v10：纯公告版本，**没有任何结构变更**。
     *
     * 存在的唯一理由：seedDocuments 只在升级路径里跑，DB_VERSION 不动的话
     * 老用户永远看不到新公告。INSERT OR IGNORE + 固定 id，重复升级不会插两条。
     */
    private fun addV10(db: SQLiteDatabase) {
        seedDocuments(db)
    }

    /**
     * v11：多池预算废弃，改为「单一余额 + 吃饭安全底线」。
     *
     * 无结构变更；唯一的动作是把内置帮助文档从「三池预算」重写为
     * 「吃饭安全底线」——旧文档教的拆池用法在新版里已经不存在，
     * 留着就是教用户用错误的方法。直接 UPDATE 原行：帮助文档不是公告，
     * 保留旧版意义不大，且不覆盖 is_read 无所谓（内容变了重读一遍是应该的）。
     */
    private fun addV11(db: SQLiteDatabase) {
        db.execSQL(
            """UPDATE documents
               SET body_md = ?, updated_at = ?
               WHERE id = 'doc-v0.5-help'""".trimIndent(),
            arrayOf(
                """
                # 怎么用：吃饭安全底线

                新版预算只有两个数：**余额** 和 **吃饭安全底线**。

                ## 余额
                生活费到账建一个账期，填入到账总额。所有支出（吃饭与不吃饭）
                都从同一个余额扣；退款会冲减支出。

                ## 吃饭安全底线
                - 安全底线 = 剩余天数（含今天）× 每日吃饭保底
                - 每日保底在账期里设置（默认 25 元/天），保底金额就是
                  「每天至少要留出多少吃饭钱」
                - 每过完一天，底线自动降一档；当天吃多吃少不影响底线，
                  省下的钱留在余额里作缓冲

                ## 保护开关
                - **开启**：非吃饭消费会把余额压到底线以下时，先弹风险提示、
                  由你确认后才记；吃饭支出不受限制，可以消耗底线内的资金
                - **关闭**：不校验底线、无提醒，底线数字仅作展示参考

                ## 预算提醒
                - 开启后每笔收支入账时推一条普通通知，展示金额、余额与
                  可自由支配额度；点开通知直接回到账本
                - 没有常驻提醒，也不为任何机型做特殊适配

                ## 导入账单
                导入的账单不参与余额与底线，只进流水与统计。

                ## 数据在哪
                没有云端，账本只在这台手机上。
                换手机、做备份，用设置里的「导出 JSON」。
                """.trimIndent(),
                System.currentTimeMillis()
            )
        )
    }

    /**
     * v8：弹性快乐池拆成「日常弹性 + 弹性享乐」，账单加退款指回原单的字段。
     *
     * 三条纪律：
     *  1. **不 DROP 老列**。`periods.flex_cents` 留着，值抄进 `daily_cents`。
     *     老列删了就没法回滚，而这是用户唯一的账本。
     *  2. **抄值只抄一次**。用「列是不是刚加上」作为判据，而不是无条件 UPDATE——
     *     否则升级逻辑被重复触发时，会把用户后来调过的日常额度覆盖回上期值。
     *  3. **历史 FLEX 账单落到 DAILY**。它们本来就是「弹性」，拆成两档时
     *     分不出当时买的是奶茶还是鞋，落日常档是偏保守的选择：
     *     日常池更大，不会让老账在升级瞬间变成「弹性超支」。
     */
    private fun addV8(db: SQLiteDatabase) {
        val dailyIsNew = !hasColumn(db, "periods", "daily_cents")
        if (dailyIsNew) {
            db.execSQL("ALTER TABLE periods ADD COLUMN daily_cents integer DEFAULT 0 NOT NULL")
        }
        if (!hasColumn(db, "periods", "pleasure_cents")) {
            db.execSQL("ALTER TABLE periods ADD COLUMN pleasure_cents integer DEFAULT 0 NOT NULL")
        }
        if (dailyIsNew) {
            db.execSQL("UPDATE periods SET daily_cents = flex_cents")
        }
        if (!hasColumn(db, "bills", "refund_of_bill_id")) {
            db.execSQL("ALTER TABLE bills ADD COLUMN refund_of_bill_id text DEFAULT '' NOT NULL")
        }
        // 旧的「弹性快乐池」→ 日常弹性池。幂等：第二次执行时已经没有 FLEX 行了。
        db.execSQL("UPDATE bills SET pool = 'DAILY' WHERE pool = 'FLEX'")
        db.execSQL("UPDATE category_rules SET pool = 'DAILY' WHERE pool = 'FLEX'")
        seedDocuments(db)
    }

    /**
     * 账期配置修改留痕表（v0.9）。
     *
     * 「预算为什么变了」必须能回答：每次改账期配置，写一条改前值 → 改后值。
     * 不用 documents 表凑——留痕是高频结构化数据，且要按账期+时间查。
     */
    private fun createPeriodConfigLog(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS period_config_log (
                id text PRIMARY KEY NOT NULL,
                period_id text NOT NULL,
                field text NOT NULL,
                old_value text NOT NULL,
                new_value text NOT NULL,
                changed_at integer NOT NULL,
                FOREIGN KEY (period_id) REFERENCES periods(id) ON DELETE cascade)"""
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS period_config_log_period_idx ON period_config_log(period_id, changed_at)"
        )
    }

    /**
     * v9：饮品四分类 + 规则关键词重排 + 配置留痕表。
     *
     * 三件事各自幂等：
     *  1. 新分类走 `INSERT OR IGNORE`——老库补上 4 行，重复执行不再插；
     *  2. 规则手术只动 `builtin=1` 的种子行：把「美式/拿铁/咖啡/luckin」从三餐挪走、
     *     「直饮水」从日用挪走、「奶茶/蛋糕/糖水」从加餐挪走，再补上饮品四分类的词。
     *     用户自己加的规则一行不碰；
     *  3. 留痕表 `CREATE TABLE IF NOT EXISTS`。
     *
     * 历史账单**不在迁移里重映射**（用户拍板：手动分）。新规则只影响
     * 之后的导入预选与手动记账，旧账保持原样——自动改历史等于改账。
     */
    private fun addV9(db: SQLiteDatabase) {
        seedCategories(db)
        createPeriodConfigLog(db)

        // 只删种子行：keyword + category + builtin 三个条件都命中才删，
        // 用户后来自己建的同关键词规则不受影响。
        val moved = listOf(
            "美式" to "c_meal", "拿铁" to "c_meal", "咖啡" to "c_meal", "luckin" to "c_meal",
            "直饮水" to "c_daily",
            "库迪咖啡" to "c_snack", "爆款金奖" to "c_snack",
            "奶茶" to "c_snack", "蛋糕" to "c_snack", "糖水" to "c_snack"
        )
        val del = db.compileStatement(
            "DELETE FROM category_rules WHERE keyword = ? AND category_id = ? AND builtin = 1"
        )
        for ((kw, cat) in moved) {
            del.bindString(1, kw)
            del.bindString(2, cat)
            del.executeUpdateDelete()
        }
        del.close()

        // v9 规则集：只在「还没有饮品分类的规则」时补种——这样删掉后的重复执行
        // 不会复活用户特意删掉的行。
        val hasCoffee = db.rawQuery(
            "SELECT 1 FROM category_rules WHERE category_id = 'c_coffee' LIMIT 1", null
        ).use { it.moveToFirst() }
        if (!hasCoffee) seedCategoryRules(db)
    }

    /**
     * v7：账期加「吃饭吃好档」。
     *
     * 默认 0 = 未设置，等于这个功能在老账期上不存在——不猜一个目标价塞给用户，
     * 因为「吃得好的目标价」因人因城市差异太大，猜错就是给错参照系。
     */
    private fun addV7(db: SQLiteDatabase) {
        if (!hasColumn(db, "periods", "meal_target_daily_cents")) {
            db.execSQL("ALTER TABLE periods ADD COLUMN meal_target_daily_cents integer DEFAULT 0 NOT NULL")
        }
        seedDocuments(db)
    }

    /**
     * v6：给账单加自定义标签列。
     *
     * 只加列、不改历史值：`DEFAULT ''` 意味着老账单就是「没有标签」，
     * 这是它们的真实状态，不需要也不该在迁移时猜一个标签塞进去。
     */
    private fun addV6(db: SQLiteDatabase) {
        if (!hasColumn(db, "bills", "tags")) {
            // 与建表语句保持同一形态（type 全小写），SchemaParity 比的是 PRAGMA 的 type 字符串
            db.execSQL("ALTER TABLE bills ADD COLUMN tags text DEFAULT '' NOT NULL")
        }
        // 老用户也要看到本版公告；INSERT OR IGNORE + 固定 id，重复升级不会插两条
        seedDocuments(db)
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

    /**
     * v5：账期阈值/模板 + 账单记账口径 + 五张新表。
     *
     * 一律「先问再加」：ALTER TABLE 重复执行会抛 duplicate column，
     * 而升级被触发两次在真机上并非不可能（清数据失败、进程被杀）。
     */
    private fun addV5(db: SQLiteDatabase) {
        addV5PeriodColumns(db)
        addV5BillColumns(db)
        createV5Tables(db)
        seedV5(db)
    }

    private fun addV5PeriodColumns(db: SQLiteDatabase) {
        val cols = listOf(
            Triple("warn_flex_ratio", "integer", "70"),
            Triple("orange_streak_days", "integer", "2"),
            Triple("note_template", "text", "''"),
            Triple("config_from_period_id", "text", "''")
        )
        for ((name, type, def) in cols) {
            if (!hasColumn(db, "periods", name)) {
                db.execSQL("ALTER TABLE periods ADD COLUMN $name $type DEFAULT $def NOT NULL")
            }
        }
    }

    private fun addV5BillColumns(db: SQLiteDatabase) {
        val cols = listOf(
            Triple("excluded_from_period", "integer", "0"),
            Triple("exclude_reason", "text", "''"),
            Triple("account_id", "text", "''"),
            Triple("settle_status", "text", "'SETTLED'"),
            Triple("repayment_id", "text", "''"),
            Triple("reimburse_ref_id", "text", "''"),
            Triple("source_order_no", "text", "''"),
            Triple("import_batch_id", "text", "''"),
            Triple("date_time", "text", "''"),
            Triple("period_mismatch", "integer", "0")
        )
        for ((name, type, def) in cols) {
            if (!hasColumn(db, "bills", name)) {
                db.execSQL("ALTER TABLE bills ADD COLUMN $name $type DEFAULT $def NOT NULL")
            }
        }
    }

    private fun createV5Tables(db: SQLiteDatabase) {
        createAccounts(db)
        createRepayments(db)
        createCategoryRules(db)
        createImportBatches(db)
        createDocuments(db)
        db.execSQL("CREATE INDEX IF NOT EXISTS bills_batch_idx ON bills(import_batch_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS bills_order_idx ON bills(source_order_no)")
        db.execSQL("CREATE INDEX IF NOT EXISTS bills_settle_idx ON bills(account_id, settle_status)")
        db.execSQL("CREATE INDEX IF NOT EXISTS repayments_period_idx ON repayments(period_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS category_rules_priority_idx ON category_rules(priority)")
        db.execSQL("CREATE INDEX IF NOT EXISTS documents_kind_idx ON documents(kind, sort_order)")
    }

    private fun createAccounts(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS accounts (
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
    }

    private fun createRepayments(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS repayments (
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
    }

    private fun createCategoryRules(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS category_rules (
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
    }

    private fun createImportBatches(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS import_batches (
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
    }

    private fun createDocuments(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS documents (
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

    // ---------------- v5 种子数据 ----------------

    /**
     * 种子只在**空表**时写入。
     *
     * 不能一路 INSERT OR IGNORE：用户删掉「现金」这个账户、或删掉一条误判的规则后，
     * 下次升级又被塞回来，等于 App 跟用户对着干。只在空表播种，才叫「默认值」。
     */
    private fun seedV5(db: SQLiteDatabase) {
        seedAccounts(db)
        seedCategoryRules(db)
        seedDocuments(db)
    }

    private fun seedAccounts(db: SQLiteDatabase) {
        if (countOf(db, "accounts") > 0) return
        val now = System.currentTimeMillis()
        val seeds = listOf(
            Triple("a_cash", "现金", "ASSET") to 0,
            Triple("a_bank", "银行卡", "ASSET") to 1,
            Triple("a_huabei", "花呗", "LIABILITY") to 2
        )
        val stmt = db.compileStatement(
            "INSERT OR IGNORE INTO accounts(id, name, kind, initial_cents, sort_order, archived, created_at, updated_at) " +
                "VALUES (?,?,?,?,?,0,?,?)"
        )
        for ((meta, order) in seeds) {
            val (id, name, kind) = meta
            stmt.clearBindings()
            stmt.bindString(1, id)
            stmt.bindString(2, name)
            stmt.bindString(3, kind)
            stmt.bindLong(4, 0L)
            stmt.bindLong(5, order.toLong())
            stmt.bindLong(6, now)
            stmt.bindLong(7, now)
            stmt.executeInsert()
        }
    }

    /**
     * 默认分类规则。
     *
     * 用 `priority` 消解「具体词 vs 泛词」的冲突——这是 v0.4 最实的一个 bug：
     * 当时按表头顺序匹配，「库迪咖啡」被「咖啡」抢先判成刚需三餐，
     * 结果加餐金额全跑进三餐池，基础池虚高、弹性池虚低。
     *
     * v0.9 关键词表整体重排（需求文档第十节）：
     *  - 饮品四分：咖啡/奶茶/饮料走日常弹性，水是刚需进基础生存池。
     *    「拿铁」不再混进三餐、「直饮水」不再混进日用——这两类混着，
     *    是样本里「三餐虚高 66 元、吃饭红线失真」的直接原因。
     *  - 娱乐走享乐池（v0.8 的决定保留）。
     *  - 兜底永远落「其他」，不落「网购」。
     */
    private fun seedCategoryRules(db: SQLiteDatabase) {
        if (countOf(db, "category_rules") > 0) return
        insertCategoryRules(db)
    }

    /**
     * v9 关键词表的实际写入。空库播种（onCreate）与 v9 迁移手术共用同一份，
     * 保证「全新安装」和「老库升级」拿到的默认规则完全一致。
     */
    private fun insertCategoryRules(db: SQLiteDatabase) {
        val now = System.currentTimeMillis()

        val expense = listOf(
            Triple(10, "c_meal", listOf(
                "食堂", "饭堂", "餐饮", "麦当劳", "金拱门", "盒马", "水果", "货柜",
                "超市", "小面", "排骨", "广府菜"
            )),
            Triple(15, "c_snack", listOf("零食", "糕点", "零食有鸣")),
            Triple(20, "c_coffee", listOf(
                "库迪", "luckin", "瑞幸", "美式", "拿铁", "铂金", "金杯", "金奖", "咖啡", "espresso"
            )),
            Triple(25, "c_milktea", listOf(
                "奶茶", "果茶", "糖水", "蛋糕", "奶冻", "芝士蛋糕", "甜品"
            )),
            Triple(30, "c_drink", listOf("汽水", "可乐", "雪碧", "果汁", "瓶装饮料")),
            Triple(35, "c_water", listOf("直饮水", "饮用水", "桶装水", "饮水充值")),
            Triple(40, "c_daily", listOf("电费", "水费", "燃气", "话费", "电信", "充值缴费")),
            Triple(50, "c_fun", listOf("会员", "游戏", "电影", "演出", "星光")),
            Triple(60, "c_shop", listOf("抖音", "淘宝", "拼多多", "京东", "商城", "同程", "蓝桥"))
        )
        val income = listOf(
            Triple(10, "i_refund", listOf("退款")),
            Triple(20, "i_scholarship", listOf("奖学金", "助学金", "补助", "国奖")),
            Triple(30, "i_parttime", listOf("兼职", "工资", "日结", "劳务", "实习")),
            Triple(40, "i_allowance", listOf("生活费", "家用", "生活补贴")),
            Triple(50, "i_gift", listOf("红包", "礼金", "人情", "随礼"))
        )

        val stmt = db.compileStatement(
            "INSERT OR IGNORE INTO category_rules" +
                "(id, keyword, category_id, need_type, pool, direction, priority, enabled, builtin, hit_count, created_at, updated_at) " +
                "VALUES (?,?,?,?,?,?,?,1,1,0,?,?)"
        )
        var seq = 0
        fun insert(dir: String, pri: Int, cat: String, kw: String) {
            // 刚需/池跟着分类走。v0.9 起「分类 → 池」的默认映射集中在这一个 when：
            // 吃饭/通勤类刚需进基础生存池；加餐/咖啡/奶茶/饮料/网购是日常弹性；
            // 娱乐是享乐档，不许提前吃。
            // v0.9.1：种子里 c_daily 只装电费/水费/燃气/话费/电信充值——
            // 每月固定要扣的钱直接种进固定必扣池（喝的水走 c_water，仍在基础池）。
            val (need, pool) = when (cat) {
                "c_fun" -> "FLEX" to "PLEASURE"
                "c_snack", "c_coffee", "c_milktea", "c_drink", "c_dine", "c_shop", "c_cloth" -> "FLEX" to "DAILY"
                "c_daily" -> "NEED" to "FIXED"
                else -> "NEED" to "BASE"
            }
            seq++
            stmt.clearBindings()
            stmt.bindString(1, "r-" + dir.lowercase() + "-" + seq)
            stmt.bindString(2, kw)
            stmt.bindString(3, cat)
            stmt.bindString(4, need)
            stmt.bindString(5, pool)
            stmt.bindString(6, dir)
            stmt.bindLong(7, pri.toLong())
            stmt.bindLong(8, now)
            stmt.bindLong(9, now)
            stmt.executeInsert()
        }
        expense.forEach { (pri, cat, kws) -> kws.forEach { insert("EXPENSE", pri, cat, it) } }
        income.forEach { (pri, cat, kws) -> kws.forEach { insert("INCOME", pri, cat, it) } }
    }

    /**
     * 内置公告：每版一条 + 一篇长期帮助。
     *
     * 幂等键是 `(kind, version_tag)`，不是 id——这样同一版公告重复升级也不会插两条，
     * 而且不会覆盖用户已经点过的「已读」。
     */
    private fun seedDocuments(db: SQLiteDatabase) {
        val now = System.currentTimeMillis()

        // 新版本公告排在旧的前面：用户点开公告区，先看到「这次改了什么」
        //
        // 关于页只显示最近 5 条（SettingsPage.RECENT_ANNOUNCEMENT_COUNT），
        // 所以这里每条都要能独立站住：标题说版本、正文说这一版真改了什么。

        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.33', -34, 0, ?, ?)""",
            arrayOf(
                "doc-v0.33.0-beta1-announce",
                "v0.33.0-beta1 更新公告",
                """
                # v0.33.0-beta1 更新公告
                > 更新日期：2026-12-28

                这是一个通知链路测试版，主要把不稳定的“强行上岛”方案换回更可靠的系统通知。

                ## 本次调整
                - 自动识别到支付后，会明确提示有一笔账单待确认。
                - 待确认通知支持直接“忽略本笔”，点击通知主体进入待核对页。
                - 多笔待核对会合并成一条通知；全部处理完后通知自动消失。
                - 手动记账、确认入账和保存修改后，改为在应用内显示轻提示。
                - 每日核对只在仍有待处理记录时提醒。
                - 不再通过中断小米服务框架网络或专用前台服务尝试触发超级岛。

                小米焦点通知/超级岛需要正式开发者能力与审核；未开通时会使用普通高优先级通知，优先保证提醒可达。
                """.trimIndent(),
                now,
                now
            )
        )

        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.32', -33, 0, ?, ?)""",
            arrayOf(
                "doc-v0.32.0-announce",
                "v0.32.0 更新公告",
                """
                # v0.32.0 更新公告
                > 更新日期：2026-12-26

                这一版修一个看着像「算错了」的问题：**首页上面结余还是正的，下面余额却成了负数**。

                ## 为什么会变负
                账期里的「到账」只算填进去的生活费。但同一账期里还记了其他收入
                （兼职、奖学金、礼金、红包……），这些钱是真进账的，以前却一分都没加进余额。
                于是同屏出现两个数：上面「收入 − 支出」结余 ¥168，下面「到账 − 支出」余额 −¥279。

                ## 现在怎么算
                **余额 = 到账 + 到账外收入 − 支出**：
                - 兼职、奖学金、礼金、其他收入 → 直接加到余额
                - 「生活费」分类与账期到账是同一笔钱 → 不重复加
                - 余额卡底下把算式摊开：到账 + 到账外收入 − 已计入支出

                这样余额和上方结余对得上，「吃饭底线风险」也不会再误报。
                **不用改任何账单，升级后余额自动按新口径重算。**

                ## 顺带
                余额卡与桌面小组件的「已计入支出」改成直接取支出合计，不再由余额反推。
                """.trimIndent(),
                now,
                now
            )
        )

        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.31', -32, 0, ?, ?)""",
            arrayOf(
                "doc-v0.31.0-announce",
                "v0.31.0 更新公告",
                """
                # v0.31.0 更新公告
                > 更新日期：2026-12-16

                这一版修两件事：**每次打开微信，最近那一笔又被重新记一次**；
                还有**手填的「还要吃几天」不会自己减，看着像天天负债**。

                ## 打开微信不再重复记一笔
                支付结果页、「微信支付」会话列表里「已支付 ¥12.00」那一行，都读不到日期和单号。
                以前日期拿「今天」兜底，判重又只看两分钟（或半小时）的窗口：
                隔一天日期段就变了，隔半小时窗口也过了——所以每次打开微信它又冒出来一条。

                现在 **同一页读到的内容一样（同 App、同方向、同金额、同一分钟），
                不管隔多久、隔几天，都只算一笔**。
                交易单号仍是硬凭据：单号不同就是两笔真消费；
                详情页的 `12:17:03` 和会话列表的 `12:17` 算同一分钟。

                ## 手填的吃饭天数每天自动减 1
                「本期还要吃几天」以前填 14 就永远是 14 天：安全底线不降，
                余额天天被吃饭扣，可自由支配越扣越负，看着像「天天负债」。

                现在它是个倒数：今天填 14，明天 13，后天 12……减到 0 就按 0 天算
                （不再预留饭钱）。**安全底线 = 当天还剩的天数 × 每日保底。**
                窗口里回显的是「今天还剩几天」；重新填一次就从今天重新数。
                老数据按你当初设置的那天回填，不会一夜回到满血。

                ## 升级时会顺手清理
                「待核对」里同一页隔天重复冒出来的行会并成一条
                （保留顺序：已核对 > 已忽略 > 待核对）。流水与余额不动。

                ## 一个取舍
                同价的两笔，如果读到的时刻落在同一分钟（或者都没读到时刻），会被并成一笔。
                重复要你手动删、漏记只要补一笔，这一版仍然选后者；
                两笔都打开过账单详情（单号不同）就一定各留一条。
                """.trimIndent(),
                now,
                now
            )
        )

        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.30', -31, 0, ?, ?)""",
            arrayOf(
                "doc-v0.30.0-announce",
                "v0.30.0 更新公告",
                """
                # v0.30.0 更新公告
                > 更新日期：2026-12-14

                这一版只做一件事：**同一笔消费不再反复出现在「待核对」**，已经核对过的也不会再冒出来。

                ## 以前为什么会重复
                一笔支付会被读到好几次：通知、结果页、账单详情各一次；同一页停留、切回来还会再读。
                旧版只用「90 秒内同金额」猜它们是不是同一笔，所以付完过几分钟再看账单、
                或者核对入账之后再点开详情页，就会多出第二条。

                ## 现在的判据
                1. 交易单号相同 → 一笔（单号全局唯一，微信通知与银行页面两条路也认）；
                2. 同一天、同金额、同方向，半小时内 → 同一笔的重复读数；
                3. 已经核对 / 已经忽略的那一笔，**不再看时间**，过多久再读都不会重新进待办；
                4. 两张详情页的支付时刻不同、或单号不同 → 是两笔真消费，都留下。

                ## 升级时会顺手清理
                第一次打开新版本，会把「待核对」里已有的重复并成一条；
                已核对的那条保留，后来才读到的单号也会补进去。流水与余额不动。

                ## 一个取舍
                同一天、同价、半小时内、并且都没读到单号的两次支付，会被并成一笔。
                重复要你手动删、漏记只要补一笔，这一版选后者；第二笔只要打开过账单详情，就会单独留下。
                """.trimIndent(),
                now,
                now
            )
        )

        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.29.5', -30, 0, ?, ?)""",
            arrayOf(
                "doc-v0.29.5-announce",
                "v0.29.5 更新公告",
                """
                # v0.29.5 更新公告
                > 更新日期：2026-12-13

                这一版修的是「**我填了 26，它却按 57.57 算**」，以及两处把内容挤出格子的排版。

                ## 手填的保底现在真的生效
                上一版「吃饭保底」窗口里只有一个单价框，但它背后有两种口径：
                手填，和「按账期自动算」（到账 ÷ 账期天数）。
                如果你在设置里开着自动，窗口里填 26 也照样按 57.57 算——显示的数与生效的数不是同一个。

                现在窗口开头就要你选：
                - **按账期自动**：只显示一行算式（到账 ÷ 账期天数 = 每天多少），单价不让改；
                - **手填单价**：出现输入框，保存时自动关掉「按账期自动算」，26 × 14 天 = 364 才是你看到的数。

                首页底线提示也会写「（自动）」，一眼能看出 57.57 是系统摊出来的，还是你自己填的。

                ## 两处排版
                1. 吃饭保底窗口的天数档位改成每行 3 个（以前一行塞 5 个，最后一个被压成一条竖线）；
                   窗口不再固定高度滚动，开头那段说明不会再被顶出可视区。
                2. 首页「安全底线 / 可自由支配 / 已过」三格改成平分宽度，
                   天数写成 `14/33`，不再折成 `14/3` + `3 天` 两行。

                ## 数据
                只多一条公告，没有结构变更，覆盖安装即可。
                """.trimIndent(),
                now,
                now
            )
        )

        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.29.4', -29, 0, ?, ?)""",
            arrayOf(
                "doc-v0.29.4-announce",
                "v0.29.4 更新公告",
                """
                # v0.29.4 更新公告
                > 更新日期：2026-12-13

                吃饭底线以前只认日历：还剩 20 天就按 20 天留饭钱。可放假回家、在学校只吃 10 天的时候，
                这样会把饭钱留多一倍，可自由支配被压成负数——你只能反过来把每日保底调低，
                连「每顿该留多少」这个基准也一起改坏了。

                ## 现在怎么算
                **安全底线 = 还要吃几天 × 每日保底。**

                「还要吃几天」默认 = 剩余天数（含今天），也就是老行为，什么都不用动。
                想按实际在校天数算，就把它改小：
                - 首页余额卡上的「剩 20 天」标签，**点一下**就能改（改成手动后显示「吃 10/20 天」）；
                - 「改保底」弹窗里同一个字段，和每日保底一起保存。

                改完立刻重算：底线降下来，可自由支配和每日可花同步变大。
                点「自动」两个字就回到剩余天数，不留痕的临时调整可以随便试。

                ## 它不动什么
                余额、到账、已计入支出、已经记过的账单，**一个都不动**。
                它只是「这期有几天要在学校吃饭」，不是改预算总额。

                ## 数据
                DB_VERSION 30：`periods` 加 `floor_days_override`（0 = 自动）。老账期一律 0，
                升级不改任何人的预算。
                """.trimIndent(),
                now,
                now
            )
        )
        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.29.3', -28, 0, ?, ?)""",
            arrayOf(
                "doc-v0.29.3-announce",
                "v0.29.3 更新公告",
                """
                # v0.29.3 更新公告
                > 更新日期：2026-12-13

                修一个会**算错钱**的老 bug：退款以前按支出加，不是冲减。

                ## 病根
                首页大字、报表、日历的「支出」全部走 `Reports.totals`，那里写的是
                「不是收入就加进支出」。于是 `REFUND` 也进了支出那一侧——
                花 100 又退 100，账上显示**支出 200**；退款越多，支出越虚高、结余越虚低。
                更糟的是「待核对」确认退款时，退款被落成了**支出**类型，等于同一笔钱记两次。

                预算模块 `FloorBudget` 和桌面小组件早就是 `-amount` 的正确口径，
                所以以前会出现「首页支出」和「余额卡已计入支出」两个数打架。

                ## 改了什么
                - `Reports.totals`：支出/收入/退款三分支，退款**冲减**支出；
                  只退款没消费时净支出可以是负数（代表这一期净退回，不夹成 0）。
                - 待核对确认：`REFUND → BillType.REFUND`（以前只有「收入 / 支出」二选一）。
                - 首页「本账期收入」在**收入 ≠ 到账**时补一行「其中到账 ¥X」。
                  结余 = 收入 − 支出，余额 = 到账 − 支出，这两个数本来就会差一笔
                  退款或到账外进账；差额写出来，才不会被当成算错。

                ## 你这边要动一下
                以前手工把退款记成「收入」的那几笔，需要改成**退款**：
                流水 → 找到那笔 → 改 → 类型选「退款」。改完首页支出会减回去、
                结余和余额会对上。（新记的退款不用管，类型已经是退款了。）

                ## 数据
                DB_VERSION 29：**无结构变更**，只补这一版公告。覆盖安装即可。
                """.trimIndent(),
                now,
                now
            )
        )
        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.29.2', -27, 0, ?, ?)""",
            arrayOf(
                "doc-v0.29.2-announce",
                "v0.29.2 更新公告",
                """
                # v0.29.2 更新公告
                > 更新日期：2026-12-13

                两件事：岛停留时长交给你自己调；读屏那一路按钱迹的口径重写了事件处理。

                ## 一、超级岛停留做成设置项
                以前写死 20 秒，想换 15 或 30 只能改代码出包。现在「设置 → 通知提醒」里多了
                一行 **超级岛停留**：10 / 15 / 20 / 30 秒四档，默认 20。

                这个数同时喂三处，必须同一个值：系统侧 `setTimeoutAfter`（进程被杀也照样到期）、
                本机 `postDelayed` 兜底收卡、前台服务的摘除延时（早了会从岛掉回普通通知）。
                改完只影响**下一张**卡；已经在岛上的那张按它投递时的时长走。

                ## 二、读屏为什么慢——读完钱迹才看清是我方两个坑
                钱迹的事件处理（`SelectToSpeakService#onAccessibilityEvent`）有两条硬规矩：

                **1. 不按事件类型挑。** 只要包名在白名单里，任何事件都当成「页面可能变了」，
                立刻排一次读：微信 150ms 一枪，其它 300ms，支付宝更是 **160ms 快通道 + 450ms 兜底**
                两路并行。而我们只认 `WINDOW_STATE_CHANGED` 和 `WINDOW_CONTENT_CHANGED`，
                页面用别的方式更新就等不到。

                **2. 没有「读几次就放弃」。** 它的待处理槽按 `窗口 + 通道` 存，新事件到就替换节点、
                处理完若期间又来事件就**立刻再跑一遍**。而我们在 v0.28.2 埋了个计数器：
                三枪（150/500/1200，共 1.85 秒）打空之后，`attempt` 不再清零，
                页面后来才渲染出金额也**永远不会再读**——这就是「付完十几秒才冒出来」，
                支付宝更常见（它的页面本来就更慢）。

                现在照它改：任何事件（跳过滚动与输入这两类高频无效动作）都重新给一次机会，
                一轮几枪收到 120 / 400 / 900ms；读屏改用**事件源节点往上爬到的窗口根**，
                不再只信 `rootInActiveWindow`（结果页挂 WebView 或弹层时那个值可能是聊天窗口甚至 null）。

                ## 三、最要命的一半：读屏落库后以前一声不响
                `PaymentAccessibilityService` 以前只写库、只记 `captureLastAt`，**从不推卡**。
                推卡只有通知那条路（`PaymentNotificationListener`）有。
                偏偏支付宝经常不推支付通知，于是：读屏识别成功了，但用户屏幕上什么都不弹，
                只能下次打开 App 才看到待核对——体感就是「不识别 / 极慢」。

                现在读屏落库成功后，走与通知完全同一条 `CaptureNotify.notifyCaptured`：
                金额、商户、「待确认」岛卡，当场弹。

                ## 四、要你验的
                1. 微信付完，结果页出现后**一秒内**该弹岛卡（以前要等十几秒甚至不弹）；
                2. 支付宝付完（哪怕它没推通知），同样一秒内弹卡；
                3. 设置里把停留改成 10 秒，下一张卡 10 秒就退；改 30 秒就停 30 秒。

                ## 数据
                DB_VERSION 28：**无结构变更**，只补这一版公告。
                """.trimIndent(),
                now,
                now
            )
        )
        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.29.1', -26, 0, ?, ?)""",
            arrayOf(
                "doc-v0.29.1-announce",
                "v0.29.1 更新公告",
                """
                # v0.29.1 更新公告
                > 更新日期：2026-12-13

                这一版的去重思路是从**钱迹 4.5.6** 的自动记账代码里借的，
                但只借它的骨架，不吃它的短板——它没有交易单号，我们有。

                ## 一、新加一道「页面指纹」闸，比所有内容比对都早
                以前判重都在**入库时比内容**：比单号、比金额、比时间。
                可「同一页被读了三枪」「退出去又切回来」这两种重复，
                在内容上看着完全合理，只能靠 90 秒同金额硬吞。

                钱迹的做法（`SelectToSpeakService#p` / `#r`）是给**页面本身**算一个指纹：
                `来源包 + 收支方向 + 页面上的时间（没有就退回金额）`。
                同一指纹在窗口期内再出现，就是同一页重读，连解析结果都不入库。

                我们照抄骨架，窗口期也照抄它的两档：
                · 页面读到了秒级时刻 → **120 秒**；
                · 只读到金额（结果页常见） → **10 秒**。

                ## 二、跟钱迹不一样的一处：单号永远赢
                钱迹没有单号，撞了只能弹「发现重复账单」让你选继续 / 编辑 / 跳过。
                我们有 `(package_name, order_no)` 唯一索引，所以规则改成：
                **两个不同单号落在同一个指纹上，判定为两笔真消费**，指纹让位，照常入库。

                反过来，同指纹、老行没单号、新行有单号时**就地补全**那一行
                （详情页的单号常常比时刻晚一两枪才渲染出来）。

                ## 三、多了一道进程内 2 秒闸
                钱迹 `AutoBillFloatingService#q()` 在出卡时如果已有卡在走，就直接
                `FLOAT_SERVICE busy, ignore`。我们对应的是：同一指纹 2 秒内再来一次，
                连库都不查，直接丢。三枪的间隔是 150 / 500 / 1200ms，正好落在里面。

                ## 四、要你验的
                1. 付完停在结果页，**待核对里只该有一笔**（以前可能两三笔同样金额）；
                2. 点开账单详情再退回，还是那一笔，单号与秒级时间补齐；
                3. 同一家店 2 分钟内真的买两次同价 → 单号不同的话必须是两笔。

                ## 数据
                DB_VERSION 27：captures 加 `page_mark` 列 + `(page_mark, captured_at)` 索引。
                历史记录的 `page_mark` 是空串，**不参与**这道新闸——老数据没有「当初读的哪一页」
                这个信息，硬编一个只会误判。覆盖安装即可。
                """.trimIndent(),
                now,
                now
            )
        )
        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.29', -25, 0, ?, ?)""",
            arrayOf(
                "doc-v0.29.0-announce",
                "v0.29.0 更新公告",
                """
                # v0.29.0 更新公告
                > 更新日期：2026-12-13

                这一版动的是「一笔到底算几笔」这件事本身，不是再调两个阈值。

                ## 一、以前存不下你要的那三样东西
                captures 表只有 `date`（到天）和 `captured_at`（**读到的那一刻**，不是付钱那一刻）。
                单号被拼在 `fingerprint` 字符串里，没有独立列。所以就算详情页把
                「2026-12-09 19:25:44」和「4500000424…」都读对了，入库后也只剩一个日期。

                现在补了五列：`order_no`、`paid_at`、`paid_at_source`、
                `merchant_full`、`placeholder`。时间到秒，单号独立成列。

                ## 二、去重从「代码 if」变成「数据库拒绝」
                以前是「查一下，没有就插」——通知线程和无障碍线程同时进来，两个都能通过检查，
                于是就双写。现在建了 **`(package_name, order_no)` 局部唯一索引**：
                同一笔在数据库层只可能有一行。这是硬闸，不是约定。

                跨表也查：入库前同时看 captures 和 bills。用户确认入账后再打开账单详情，
                不会又冒出一条待核对。

                ## 三、通知不再「让位」，改成占位
                v0.28.1 让通知直接 return，代价是无障碍没读到时这一笔彻底没了。
                现在通知先落一条**占位**（金额 / 来源 / 到达时间），用户点开账单详情后，
                无障碍读到单号与真实支付时间，**就地升级这一行**：
                补单号、补到秒的时间、补商户全称、清掉占位标记。全程只有一行。

                占位 10 分钟内有效。一直没补上就还是待核对，只是它不会被当成第二条。

                ## 四、顺手修掉一个误合并
                跨来源近重复窗口从 2 分钟收到 90 秒，并且**两方都有单号时这条规则不生效**。
                以前两杯同价奶茶前后两分钟买，会被合成一笔；现在单号不同就是两笔。

                ## 五、超级岛 20 秒后自己退
                岛卡是 ongoing + promoted，`cancel` 在部分 HyperOS 版本上会被 SystemUI 拒掉，
                于是卡片一直占着岛位。现在给通知打了系统侧的 `setTimeoutAfter(20s)`——
                进程被杀也照样到期消失；我们自己的 cancel 保留，双保险。

                ## 六、还要你验的
                1. 付完停在结果页 → 待核对里应出现一笔，几秒内；
                2. 再点开账单详情 → **仍然是那一笔**，但商户变成全称、时间变成到秒；
                3. 支付宝碰一碰那页如果有「交易单号」，现在会被认成详情页；没有就还是读不到。

                ## 数据
                DB_VERSION 26：captures 补五列 + 唯一索引 + 老单号从指纹搬迁。
                覆盖安装即可，已有记录会就地升级。
                """.trimIndent(),
                now,
                now
            )
        )
        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.28.2', -24, 0, ?, ?)""",
            arrayOf(
                "doc-v0.28.2-announce",
                "v0.28.2 更新公告",
                """
                # v0.28.2 更新公告
                > 更新日期：2026-12-11

                这一版只修「慢」和「支付宝不识别」，两件事其实是同一个原因。

                ## 一、十多秒延时的真正原因：配置里根本没要这类事件
                v0.28 让服务去听「页面内容变化」，但无障碍服务的配置文件里
                `accessibilityEventTypes` 只写了 `typeWindowStateChanged`（换页）。
                **系统层没订的事件，代码里监听再多也收不到**——微信/支付宝的支付结果页
                和账单详情都是同一个 Activity 里换内容，几乎没有「换页」事件。
                所以只能等你手动返回、页面真正切换时才被扫到，那就是你感觉到的十多秒。

                现在配置里把 `typeWindowContentChanged` 也订上了，并把系统侧的事件节流
                从 300ms 降到 100ms，另外加了 `flagIncludeNotImportantViews`
                （支付宝不少节点被标成「无障碍不重要」，不加上这一位读不到）。

                ## 二、不再「等页面安静」，改成连发三枪
                v0.28 的写法是「每来一个内容变化就把 650ms 计时器重置」。结果页有金额滚动、
                倒计时、banner，事件一路续命，计时器永远等不到静默。
                现在改成：事件到了就排**一枪**，150ms 读第一次，读不到再 500ms、1200ms 补两枪，
                **最多 1.85 秒**结束。不重置、不叠加，页面再动也不会把读取无限推后。

                ## 三、支付宝不识别：三个具体原因都补了
                1. **只读 text**：支付宝大量自定义 View 把文字挂在 `contentDescription` 上，
                   `text` 是空的；微信恰好是标准文本控件，所以「微信能认、支付宝不能」。
                   现在 text 为空时读 contentDescription。
                2. **金额上限 3 太紧**：支付宝结果页常同时有实付、优惠、余额、积分抵扣四个数字，
                   超过 3 个就被判成列表页整页丢掉。上限抬到 5，并且跳过
                   「优惠/立减/红包/余额/积分」旁边的数字，列表页改由「一屏三条完成文案」判定。
                3. **金额没货币符号**：有些页面写成「付款金额 12.00」，既没 ¥ 也没「元」。
                   现在带金额标签（实付/付款金额/支付金额/交易金额/合计…）的裸数字也认，
                   没有标签的裸小数仍然不认（版本号、时间会混进来）。

                ## 四、你说的「支付宝偶尔不弹通知」
                这正是 v0.28.1 把通知让位的原因：通知不是每条都有，靠它必然漏。
                现在这条链路完全不依赖通知——只要付完停在结果页或账单详情页，
                无障碍就会读。**前提是无障碍服务是开着的**（设置 → 无障碍 → XM记账）。

                ## 五、还是读不到怎么办
                把那一页截图发我，并说明是「付完停在的那一页」还是「账单详情」。
                我按实际页面结构改，不再靠猜。

                ## 数据
                无结构变更（DB_VERSION 25 只多一条公告种子），覆盖安装即可。
                """.trimIndent(),
                now,
                now
            )
        )
        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.28.1', -23, 0, ?, ?)""",
            arrayOf(
                "doc-v0.28.1-announce",
                "v0.28.1 更新公告",
                """
                # v0.28.1 更新公告
                > 更新日期：2026-12-10

                ## 一、只读账单详情页，不再读通知
                你截图里那七条「微信支付 ¥10.00」是通知留下的：通知最多只能给出一句
                「微信支付 ¥10.00」加一个弹窗时间，商户名有时候干脆是「晚上 6:52」。
                真正准的东西在详情页：**商户全称、交易单号、真实到秒的支付时间**。

                所以改成：**无障碍已授权时，微信/支付宝/云闪付的通知直接不再入库**，
                只等详情页/结果页那一条。没有授权才退回通知——否则一笔都收不到，那更糟。

                ## 二、详情页那条会「升级」通知那条
                以前通知先到、占了场，详情页那条被当成重复丢掉（这就是你一直只看到
                「微信支付」的原因）。现在反过来：
                - 同一笔（同天 + 同金额 + 同方向 + 2 分钟内）如果已有通知记录，
                  详情页到达时**就地改写成真商户、真单号、真日期**，不会多出一条；
                - 详情页先到，通知那条直接认输，也不会把商户名覆盖回去。

                待核对里从此写的是「古茗科技集团」，不是「微信支付」。

                ## 三、小部件字号再调一档
                「今日支出」标签 9.5 → **8.5sp**，主数字 23 → **26sp**（autoSize 上限同步抬到 26）。
                其余小标签跟着一起收到 8.5sp，保证同一行里的字一样大。

                ## 四、真机上要确认的两件事
                1. 微信/支付宝付完，**点开那笔的账单详情**（微信：我 → 服务 → 钱包 → 账单；
                   支付宝：首页 → 账单），确认「待核对」里出现的是商户全称，不是「微信支付」。
                2. 支付宝「碰一碰」那页如果没有「交易单号」这一行，还是读不到。
                   真读不到就把那页截图发我。

                ## 数据
                无结构变更（DB_VERSION 24 只多一条公告种子），覆盖安装即可。
                """.trimIndent(),
                now,
                now
            )
        )
        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.28', -22, 0, ?, ?)""",
            arrayOf(
                "doc-v0.28-announce",
                "v0.28 更新公告",
                """
                # v0.28 更新公告
                > 更新日期：2026-12-10

                ## 一、小部件：字改了，多两个数，颜色会变
                - 「今日支出」**标签小一号**（10.5 → 9.5sp），**数字大一号**（22 → 23sp）。
                  以前是标签压着数字，看着像标题；现在是数字压着标签。
                - 右侧格子从「日均」换成 **自由支配**：余额扣掉饭钱底线之后，
                  这个账期真正能随便花的钱。日均已经不用数字说了，改用颜色说。
                - 加了 **已过 N/N 天**（比如 已过 10/30 天），账期走到哪儿一眼能看。
                - 矮版（1×1、2×1）以前是把说明行收掉，现在改成把「本期 / 结余」那一行收掉——
                  「已过多少天」必须一直在，那是判断账期进度的唯一线索。

                ## 二、主数字的三种颜色
                按**日均日常支出**（本期支出 ÷ 已过天数）分档：

                | 日均 | 颜色 | 意思 |
                |---|---|---|
                | 低于吃饭保底 | 红 | 这个账期连饭钱都快压不住了 |
                | 保底 ~ 40 元 | 橙 | 正常吃饭节奏，没余量 |
                | 40 元以上 | 绿 | 手上有余量 |

                **这三个颜色不受主题影响**。主题管「平时长什么样」，
                颜色说的是「钱紧不紧」，让皮肤把它改掉就等于把这个信号关掉了。

                ## 三、每日吃饭保底：可以按账期自动算
                设置 → 预算底线 → 打开「按账期自动算」。

                这里有个数学问题必须说清楚：你说的是「按本账期剩余天数算」，
                但如果 **保底 = 余额 ÷ 剩余天数**，那 **底线 = 剩余天数 × 保底 = 余额**，
                自由支配永远等于 0，整个功能会自己把自己算没。所以拆成两个数：

                - **自动保底 = 本账期到账 ÷ 账期总天数**。这是「每天该留多少饭钱」，
                  到账那天就定死了，不会因为今天多花 20 块就明天吃不起饭。
                - **每日可花 = 自由支配 ÷ 剩余天数**。这才是「剩下的日子每天能花多少」，
                  也是你原本想要的那个数，它跟着余额一起掉。

                两个数在设置页都写着（自动时显示算式「到账 ÷ N 天 = ¥X/天」），
                想手填就关掉开关，原来的输入框和快捷档位都还在。
                **升级不会改动你手填的值**：开关默认关着。

                ## 四、自动记账：不再重复，也不再慢半拍
                **重复**：以前只靠「同金额 + 同方向 + 3 分钟内」去重，通知给的商户名是
                「微信支付」、无障碍给的是「古茗」，指纹不一样，于是就记两条。
                现在改成两道闸：
                1. **交易单号**（微信/支付宝详情页都有，一单一号）——同一单号全局只入一次，
                   不受时间窗限制。这是硬幂等。
                2. **跨来源近重复**：同一天 + 同金额 + 同方向 + 2 分钟内 → 判重。
                   兜住那些页面上真没读到单号的情况。

                **慢**：以前只听「窗口切换」事件，而且全局节流 2.5 秒。账单详情页是
                同一个页面里换内容，压根没有窗口切换，事件永远等不到。
                现在同时听「页面内容变化」，650 毫秒去抖（只跑最后一次），
                页面稳定下来就判定，不再靠猜时间。

                ## 五、支付宝「碰一碰」读不到
                以前只认结果页上的「支付成功」那几个字。碰一碰的页面不一定有这行字，
                所以整页被丢掉。现在改成两段式准入：
                - **结果页**：有强特征（支付成功 / 付款成功 / 交易成功 / **碰一下成功**）就直接解析；
                - **详情页**：没有强特征也行，只要 **读到交易单号** 且状态是
                  「支付成功 / 交易成功 / 当前状态」这类，就按账单详情页解析。

                详情页还多读两样：**交易单号**（做幂等键）和**支付时间**
                （`2026年12月10日` / `2026-12-09` 都认）。所以补记历史账单时，
                会落在它真正的日期上，不再一律记成今天。

                ## 六、还得你在真机上验一下
                碰一碰那个页面我没有真机，是按「有单号 + 有状态」兜的。
                如果碰一碰还是读不到，把那一页截图发我——只看有没有「交易单号」这一行，
                有就是标签位置不认识，没有就得换一条路。

                ## 数据
                无结构变更（DB_VERSION 23 只多一条公告种子），覆盖安装即可。
                """.trimIndent(),
                now,
                now
            )
        )
        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.27', -21, 0, ?, ?)""",
            arrayOf(
                "doc-v0.27-announce",
                "v0.27 更新公告",
                """
                # v0.27 更新公告
                > 更新日期：2026-12-09

                ## 岛先放着，这版做主题
                你说不改了，那就照现状收工。这一版只做一件新事：**设置里的「主题」**。

                ## 两个选择器，不是一个开关
                - **APP 主题**：纸墨（原来的样子）、澎湃蓝、小米橙、青竹、夜航（深色）
                - **小部件主题**：纸白、墨黑、雾蓝、暮橙

                为什么拆成两个：桌面要配壁纸、App 要配眼睛，是两件不相关的事。
                绑成一个开关就变成「要么都亮要么都暗」，怎么选都别扭。
                所以深色 App + 浅色桌面，是允许的。

                ## 预览画的是真东西
                每个小方片上用的就是那套主题自己的底色、卡片面、强调色，
                不是随手画的色块——选之前看到什么，选之后就是什么。

                ## 几个必须说清楚的取舍
                1. **主题只换颜色，不换字号和间距**。排版骨架跟着主题抖，每套都会难看。
                2. **「纸墨」保持原样**。升级上来什么都不点，看上去跟 v0.26 一模一样。
                3. **小部件的警示行和「+」按钮不跟主题变**。橙＝欠钱、蓝＝记一笔，
                这两个颜色是约定，跟着主题漂移就失效了。
                4. 小部件进度条从系统控件改成**按主题现画**：系统那个进度条在桌面
                换不了填充色（RemoteViews 传不进 ColorStateList），只能自己画。

                ## 怎么用
                设置 → 主题。点一下立刻生效，不用重启。
                换小部件主题会**立刻推一次桌面**，不用等下一次记账或零点刷新。

                ## 数据
                无结构变更（DB_VERSION 22 只多一条公告种子），覆盖安装即可。
                """.trimIndent(),
                now,
                now
            )
        )

        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.26', -20, 0, ?, ?)""",
            arrayOf(
                "doc-v0.26-announce",
                "v0.26 更新公告",
                """
                # v0.26 更新公告
                > 更新日期：2026-12-09

                ## 权限都开了还不行，那就不是权限问题
                你把通知权限全打开了还是紫底黑块，说明「提升通知」这条路要么没走通、要么不是它。

                回头看参考 App 的清单，有个结构上的差别我一直没学：
                它的岛卡是从 `ResidentIslandNotificationService` 这个
                **specialUse 前台服务**里 `startForeground` 发出去的，
                还专门声明了 `android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE =
                user_started_resident_island_notification`。

                我们是普通 `notify`，只挂了个 `FLAG_ONGOING_EVENT`。对系统来说，
                那是「一条常驻通知」，不是「正在进行的一件事」。

                ## 这一版补上这一层
                - 新增 `IslandPostService`（`foregroundServiceType="specialUse"`）
                - 投递顺序：提升申请 → 断网（若已授权 Shizuku）→ **前台服务 startForeground** →
                  1.2 秒后 `stopForeground(DETACH)` 摘服务、留通知 → 20 秒后统一收卡
                - 服务起不来就退回普通 `notify`，提醒绝不丢
                - 「岛自检」的回话里现在会带**提升申请结果**和设备 SDK / targetSdk

                ## 你想要的信息
                点一次「岛自检」，把弹出的那句话发我。里面会写：
                - `提升申请——已申请提升（SDK xx，目标 xx）` 还是 `没申请上：xxx`
                - 掐网闸门状态

                这两句能直接告诉我下一步该修哪儿，不用再猜。

                ## 数据
                无结构变更（DB_VERSION 21 只多一条公告种子），覆盖安装即可。
                """.trimIndent(),
                now,
                now
            )
        )

        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.25', -19, 0, ?, ?)""",
            arrayOf(
                "doc-v0.25-announce",
                "v0.25 更新公告",
                """
                # v0.25 更新公告
                > 更新日期：2026-12-09

                ## 上一版的提升申请根本没打上
                我核了 androidx.core 1.13.1 里 `NotificationCompat` 的 Builder 内部类：它**没有** `mBuilder` 这个字段
                （javap 列出来的只有 `mNotification`、`mSmallIcon`、`mChannelId` 这些）。
                上一版摸 `mBuilder` 反射必抛 `NoSuchFieldException`，又被 try/catch 静默吞掉——
                所以那一版等于什么都没做，你看到的紫底黑块是必然的。

                ## 这一版真的走官方后门
                `Notification.Builder.recoverBuilder(context, notification)` 从已有通知拿回**平台 Builder**，
                反射调 `setRequestPromotedOngoing(true)`，再 `build()` 出一条新的、带提升申请的通知。
                这条新对象必须真的拿去 `notify`——旧的那条提升申请不在身上。

                顺手修了两个连带问题：
                - 参数（六个图片槽、焦点参数 JSON 等）改成贴在**重建后的对象**上，否则又贴回旧对象；
                - 重建出的是另一个对象时，参数同步回贴一份给调用方，「岛自检」数岛键才不会数错。

                ## 验收
                左边彩色应用图标 + 中间「XM记账 / 支出 ¥25.00：微信 · 待确认」 + 右边空着 = 真岛。

                如果还是紫底黑块，把自检回话发我。下一个要查的是**提升通知权限**到底授没授予——
                Android 16 上 `POST_PROMOTED_NOTIFICATIONS` 是运行时权限，没授予时我们打的申请会被系统直接丢掉。

                ## 数据
                无结构变更（DB_VERSION 20 只多一条公告种子），覆盖安装即可。
                """.trimIndent(),
                now,
                now
            )
        )

        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.24', -18, 0, ?, ?)""",
            arrayOf(
                "doc-v0.24-announce",
                "v0.24 更新公告",
                """
                # v0.24 更新公告
                > 更新日期：2026-12-09

                ## 先纠正上一版的判断
                v0.23 那套「断小米服务框架的网」按你的实测是多余的：灵动蓝盒没给它 Shizuku 也能展开出
                自己的彩色应用图标。所以「鉴权靠断网绕过」这条不成立，那一层现在留着但不影响任何流程
                （没授权就什么都不做）。

                ## 真正缺的是「提升通知」的申请动作
                Android 16 起，超级岛落到了系统那套提升通知（promoted ongoing）上。要真的成为提升通知，
                必须调 `Notification.Builder.setRequestPromotedOngoing(true)`——
                我们之前只往 extras 里塞了一个 `android.requestPromotedOngoing` 布尔值，
                那只是「声明意图」，系统不会因此把它当提升通知。
                参考 App 的 dex 里是直接反射调这个方法的（`const-string "setRequestPromotedOngoing"`）。

                这一版把三类通知和自检卡统一走新入口 `PromotedIsland.newBuilder()`，
                里面摸到 `NotificationCompat.Builder` 内部的平台 Builder，反射把提升申请打上。

                ## 你还需要确认一件事
                `设置 → 应用管理 → XM记账 → 通知`（或「通知与状态栏」里）要有**提升通知 / 实况通知**的开关，
                没开的话点一下「岛自检」旁边的「授权提升通知」按钮。

                ## 验收
                左边彩色应用图标 + 中间「XM记账 / 支出 ¥25.00：微信 · 待确认」 + 右边空着 = 真岛。
                仍是紫底黑块就把自检回话发我，下一步查提升通知权限是否真的授予了。

                ## 数据
                无结构变更（DB_VERSION 19 只多一条公告种子），覆盖安装即可。
                """.trimIndent(),
                now,
                now
            )
        )

        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.23', -17, 0, ?, ?)""",
            arrayOf(
                "doc-v0.23-announce",
                "v0.23 更新公告",
                """
                # v0.23 更新公告
                > 更新日期：2026-12-09

                ## 岛为什么一直上不去：系统先鉴权，后渲染
                把参考 App（灵动蓝盒 1.7.1）的 dex 又拆了一遍，答案在它 `LC2/h` 那个方法里——
                它发卡前用 Shizuku 跑了两条 shell：

                ```
                cmd connectivity set-chain3-enabled true
                cmd connectivity set-package-networking-enabled false com.xiaomi.xmsf
                ```

                也就是**先把小米服务框架的网断掉，再发通知**。鉴权请求发不出去，SystemUI 只能
                退回信任本地参数，岛才排得出来；发完再把它打开。

                它自己也是个人签名包，没有开放平台的 APP_ID——走的是同一条路，不是什么特权。

                ## 这一版接回了什么
                - 新增一层「掐网闸门」：用 Shizuku 执行上面两条命令，投递窗口内断网 0.7 秒后恢复
                - 投递顺序：断网 → 发卡 → 700ms 后恢复 → 20 秒后收卡
                - 掐网失败（没装/没授权 Shizuku）照常发普通通知，不影响记账提醒
                - 「岛自检」的回话里会带上闸门状态

                ## 你需要做的
                1. 装/开 Shizuku，在 Shizuku 里给 XM记账 授权（设置 → 通知提醒 → 岛自检 那一片）
                2. 点「岛自检」
                3. 第一次会闪一下小米服务框架的断网，属正常

                ## 验收
                卡片应该是：左边彩色应用图标 + 中间「XM记账 / 支出 ¥25.00：微信 · 待确认」，
                右边空着，点一下回 App。如果是这样，就是真岛；仍是紫底黑块，说明断网没生效
                （自检回话里会写明原因）。

                ## 数据
                无结构变更（DB_VERSION 18 只多一条公告种子），覆盖安装即可。
                """.trimIndent(),
                now,
                now
            )
        )

        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.22', -16, 0, ?, ?)""",
            arrayOf(
                "doc-v0.22-announce",
                "v0.22 更新公告",
                """
                # v0.22 更新公告
                > 更新日期：2026-12-09

                ## 你要的是 app 的图标，这一版给的就是它
                以前卡片左边那个「淡紫圆 + 三条白杠」，不是系统没认出应用图标，是**我们自己给错了图**：
                通知小图标一直用的是单色剪影（那三条白杠），系统按剪影处理，就永远画不出彩色图标。

                现在三类通知和岛自检卡的小图标都换成**应用图标本身的位图**
                （`Icon.createWithBitmap`，96px，与岛里六个槽位同一张）。参考 App 就是这么干的。

                ## 已知代价
                - 状态栏那颗小图也会变成应用图标本身。系统给通知小图标套的是「单色遮罩」规则，
                  所以状态栏上可能显示成一块实心方块，不如原来那三条杠清爽。
                  这是「要彩色 app 图标」的必然代价——两者共用同一份小图标。
                - 岛卡片右侧仍然空着（v0.21 起就不挂大图了）。

                ## 验收
                设置 → 通知提醒 → 点「岛自检」：卡片左边应该是**深底 + 三条彩条**那块桌面图标，不是白杠。

                ## 数据
                无结构变更（DB_VERSION 17 只多一条公告种子），覆盖安装即可。
                """.trimIndent(),
                now,
                now
            )
        )

        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.21', -15, 0, ?, ?)""",
            arrayOf(
                "doc-v0.21-announce",
                "v0.21 更新公告",
                """
                # v0.21 更新公告
                > 更新日期：2026-12-09

                ## 按你说的两条改
                - **右边不要东西**：卡片右侧那块大图来自 `setLargeIcon`，三类通知和岛自检都不再挂。
                  现在岛上只有「左边一个应用图标 + 中间两行字」
                - **点一下回应用**：自检卡以前没挂点击意图，所以点了没反应；现在补上了，
                  三类通知本来就有（点开回到对应的页面）

                ## 说明
                - 无数据结构变更（DB_VERSION 16 只多一条公告种子）
                """.trimIndent(),
                now,
                now
            )
        )

        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.20', -14, 0, ?, ?)""",
            arrayOf(
                "doc-v0.20-announce",
                "v0.20 更新公告",
                """
                # v0.20 更新公告
                > 更新日期：2026-12-09

                ## 那个卡一直不是超级岛
                - v0.19 换成位图图标后，真机上一格没变；而且卡上是「支出 ¥25.00 / 微信 · 待确认」——
                  这是通知自己的标题正文，不是我们塞进岛参数的「XM记账 / …：…」
                - 这说明整包岛参数**根本没被采纳**，系统走的是**焦点通知**形态：
                  左边一个染色圆（拿小图标当剪影）、中间通知原文、右边一张大图
                - 从 v0.16 到现在反复看到的那个卡，一直是这个回退形态，不是岛

                ## 真因：参数结构写错了
                - 对照参考 App 的反汇编（`D2.n.a`）：`param_island.islandProperty` 是 **2**（图文岛），
                  我们写的是 1（纯图标岛）
                - 文字该放 `imageTextInfoRight.textInfo`，我们塞进了 `imageTextInfoLeft.textInfo`；
                  左边只该有 `picInfo`
                - 根上还缺 `iconTextInfo`（图 + 字的排版块）、缺 `picInfo{pic, picDark}`、
                  缺 `showSmallIcon: false`、缺 `islandFirstFloat`
                - 而我们多带了三个自造字段：`protocol`、`business`、`bgInfo`
                - 这一版把焦点参数 JSON 按参考 App 逐个字段重写，其余（模板 7、左区模板 1、
                  六个位图槽位、superx 那组开关）保持不变

                ## 说明
                - 无数据结构变更（DB_VERSION 15 只多一条公告种子）
                """.trimIndent(),
                now,
                now
            )
        )

        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.19', -13, 0, ?, ?)""",
            arrayOf(
                "doc-v0.19-announce",
                "v0.19 更新公告",
                """
                # v0.19 更新公告
                > 更新日期：2026-12-09

                ## 岛卡片左区：找到了「为什么是个圆」
                - 把灵动蓝盒 1.7.1 的 dex 反汇编逐条读完，它的左区模板值本来就是 **1**，
                  跟我们的值一模一样——v0.18 那三个模板按钮在真机上没变化是必然的，旋钮根本不在那儿
                - 真因是**图标类型**：它给系统的六个图片槽位、左区图标、基准图标
                  **全是位图**（`Icon.createWithBitmap`，应用图标光栅化后长边压到 96px），
                  一个资源图标都没有；我们给的是资源图标，被系统当剪影处理，
                  于是退成「小图标染色 + 圆底」
                - 它还**从不**设置通知颜色。那个圆底的底色是系统画的，我们之前跟着设 color
                  等于对着错误现象调参
                - 这一版把六个槽位、左区图标、基准图标全部换成同一张应用图标位图，
                  并删掉通知颜色；大图也改成位图（参考 App 那块右侧图就是它）

                ## 界面
                - 撤掉设置页的「模板对照」三个按钮：模板值已确认为 1，不是可调项
                - 「岛自检」保留，一次装包就能验一张

                ## 说明
                - 无数据结构变更（DB_VERSION 14 只多一条公告种子）
                """.trimIndent(),
                now,
                now
            )
        )

        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.18', -12, 0, ?, ?)""",
            arrayOf(
                "doc-v0.18-announce",
                "v0.18 更新公告",
                """
                # v0.18 更新公告
                > 更新日期：2026-12-09

                ## 岛卡片换成参考 App 的两行排版
                - 第一行改成**应用名**（XM记账），第二行是「支出 ¥25.00：微信 · 待确认」
                - 依据是灵动蓝盒弹出来的那张卡：它把「谁在说话」放第一行，消息退到第二行；
                  通知栏里仍是原样（金额打头），两处读者不同，排版也不同
                - 收起态胶囊仍是金额

                ## 新增「模板对照」（v0.19 已撤）
                - 设置 → 通知提醒 → 三个按钮「模板 1 / 2 / 3」，各发一张样本卡
                - 当时以为左区不显示图标是模板值不对；v0.19 反汇编参考 App 后确认
                  `leftTemplate` 本来就是 1，真因是图标类型（资源 Icon 换成位图 Icon），
                  三个按钮与「下一版定死编号」这件事一起作废

                ## 说明
                - 无数据结构变更（DB_VERSION 13 只多一条公告种子）
                """.trimIndent(),
                now,
                now
            )
        )

        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.17', -11, 0, ?, ?)""",
            arrayOf(
                "doc-v0.17-announce",
                "v0.17 更新公告",
                """
                # v0.17 更新公告
                > 更新日期：2026-12-09

                ## 整体观感：把「线」全部收掉
                - 以前每张卡片 2dp 纯黑框、每个按钮再描一圈黑框，设置页一屏十几条同样粗的线，
                  眼睛找不到主次——这一版把边框降到 1dp 极淡线，层级改由**字号和字重**承担
                - 卡片圆角统一 16dp，控件 12dp，芯片 8dp：只有三档，不再出现 2/3/4/13dp 混用
                - 次按钮从「白底 + 黑框」改成「浅灰底、无边框」，主按钮仍是唯一实心墨块
                - 进度条改 8dp 圆头、浅色槽，不再用黑线画槽

                ## 设置页
                - 分组标题升为 13sp 加粗墨色（原来是灰色小字），分组靠标题和 20dp 留白分开
                - 危险操作不再整卡描红：红只留在标题与按钮上，卡面仍是普通白卡
                - 说明文字统一 13sp / 19sp 行高，长句不再挤成一坨

                ## 关于页
                - 「历史更新公告」改名 **近期更新公告**，只列最近 5 条
                - 补上 v0.14 之后断更的公告——之前只种到 v0.9.1，之后每版都只发了 GitHub Release

                ## 更新弹窗
                - 发布说明改为 Markdown 排版（和公告页同一套渲染器），
                  不再把 `##`、`**` 这些源码符号直接显示出来

                ## 说明
                - 这版没有数据结构变更，升级无感；调色板与圆角变化不影响任何账目计算
                """.trimIndent(),
                now,
                now
            )
        )

        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.16.6', -10, 0, ?, ?)""",
            arrayOf(
                "doc-v0.16.6-announce",
                "v0.16.6 更新公告",
                """
                # v0.16.6 更新公告
                > 更新日期：2026-12-09

                ## 岛卡片左侧那个圆
                - 那个圆底是**系统画的**：它拿通知小图标当剪影、自己垫一层圆底染色，
                  彩色原图不参与——这就是「怎么给图都只出来三条杠」的原因
                - 小图标改成与桌面图标同形（两条等长 + 一条 62% 短条），不再是三条递减
                - 圆底色改成墨色 `#1C1B19`，配白色横条，最接近桌面那张「深底 + 三条」的图标
                - 代价说清楚：缩小态只有「一个剪影 + 一种底色」的自由度，做不到彩色方图

                ## 说明
                - 彩色原图标仍然出现在：下拉通知栏大图、通知栏本体
                - 无数据结构变更
                """.trimIndent(),
                now,
                now
            )
        )

        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.16', -9, 0, ?, ?)""",
            arrayOf(
                "doc-v0.16-announce",
                "v0.16 更新公告",
                """
                # v0.16 更新公告
                > 更新日期：2026-12-08

                ## 桌面小组件重做（仍是 2×2）
                - 视角改成「今天」：主数字是可自由支配，下面一条进度、底部吃饭底线
                - 真机上按 156×180dp 收过一遍高度：主数字 22sp、其余 8.5~11sp，
                  一张卡只许有一档大字，剩下的都退到说明位
                - 桌面格子比这更矮时（`OPTION_APPWIDGET_MIN_HEIGHT ≤ 172dp`）自动进「矮版」，
                  收起底部一行，**降级而不是截断**
                - 箱子声明抬到 150dp、可缩到 110dp，但格子数仍是 2×2

                ## 通知
                - 三类卡片各管各的，总开关是总闸；关掉即全静默，连闹钟一起取消

                ## 说明
                - 无数据结构变更
                """.trimIndent(),
                now,
                now
            )
        )

        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.15.1', -8, 0, ?, ?)""",
            arrayOf(
                "doc-v0.15.1-announce",
                "v0.15.1 更新公告",
                """
                # v0.15.1 更新公告
                > 更新日期：2026-12-08

                ## 岛通知接回来了
                - v0.14 清私有协议链路时把岛参数一起删掉了，三类通知只剩普通通知形态
                - 这版按真机验证过的四层挂法接回（澎湃新协议的开关组、岛数据包、
                  旧焦点参数与图片槽位、Android 16 的收起态短文案）
                - 三类通知统一走同一个投递入口，投递口径只有一份
                - 设置页恢复「岛自检」：和正式通知同一条路径发一张样本卡，
                  返回挂上的岛键数（正常 8，-1 = 没通知权限）

                ## 说明
                - Android 16 需要「提升通知」权限，没给时岛不出现
                - 无数据结构变更
                """.trimIndent(),
                now,
                now
            )
        )

        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.15', -7, 0, ?, ?)""",
            arrayOf(
                "doc-v0.15-announce",
                "v0.15 更新公告",
                """
                # v0.15 更新公告
                > 更新日期：2026-12-08

                ## 一个开关管三类通知
                - 收支回执、待确认、每日核对全部读同一个总开关，关掉即全静默
                - 设置页新增「通知提醒」分组：总开关 + 三类说明 + 改时间 + 现在试一次
                - 旧的两个分散开关的值会迁移过来，之前关掉的不会突然开始响

                ## 说明
                - 通知渠道改中性名 `xm_transaction`，旧渠道自动清掉，
                  系统设置里不留空条目
                - 无数据结构变更
                """.trimIndent(),
                now,
                now
            )
        )

        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.14', -6, 0, ?, ?)""",
            arrayOf(
                "doc-v0.14-announce",
                "v0.14 更新公告",
                """
                # v0.14 更新公告
                > 更新日期：2026-12-08

                ## 设置页整体重写
                - 按打开设置的真实频率重排：预算底线 → 通知提醒 → 自动记账 → 小组件 →
                  数据管理 → 版本更新 → 危险区
                - 开关和数值**改完立刻落库**，没有「保存」按钮
                - 吃饭保底可以手输（停手 350ms 提交），也保留 15/20/25/30/40 快捷档

                ## 私有协议链路整体删除
                - v0.10~v0.13 试过厂商私有通知协议，依赖私有字段与设备白名单，
                  个人分发包走不通，整段代码、探针服务、偏好键一并清掉
                - 通知回归标准 `NotificationCompat`，统一 24dp 单色小图标

                ## 说明
                - 无数据结构变更
                """.trimIndent(),
                now,
                now
            )
        )

        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.9.1', -5, 0, ?, ?)""",
            arrayOf(
                "doc-v0.9.1-announce",
                "v0.9.1 更新公告",
                """
                # v0.9.1 更新公告
                > 更新日期：2026-12-07

                ## 导入口径修正
                - **电费、水费、燃气、话费、电信充值**导入后直接落**固定必扣池**，
                  不再挤进基础生存池的日均——这些是每月固定要扣的钱
                - 分类仍是「日用·刚需」；喝的水（直饮水/桶装水）照旧归基础池
                - 上一版导入的账单可以在流水里批量改池，或撤销导入批次重新导

                ## 报表/日历可以切口径了
                - 报表新增 **账期 / 月 / 年** 三档：账期口径按账期首尾日画折线，
                  回答「这期生活费花了多少」；月/年照旧看事实
                - 日历新增 **账期 / 自然月** 切换：账期口径下界外日期灰显、
                  顶上先给账期收支合计

                ## 说明
                - 这版没有数据结构变更，升级无感
                """.trimIndent(),
                now,
                now
            )
        )

        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.9', -4, 0, ?, ?)""",
            arrayOf(
                "doc-v0.9-announce",
                "v0.9 更新公告",
                """
                # v0.9 更新公告
                > 更新日期：2026-12-07

                ## 饮品四分类
                - 咖啡、奶茶、饮料（汽水果汁）、水（直饮水/桶装水）分开统计，
                  咖啡奶茶是弹性，喝的水是刚需进基础池

                ## 导入更聪明
                - 你改过一次分类的商户，下次导入**自动分对**
                - 认不出的账单挂「待核对」标记，集中在一页逐笔定案，不假装猜对了

                ## 账期可以改了
                - 账期里的额度、日期都能编辑，**每个字段留痕**，改过什么一目了然

                ## 口径说明
                - 剩余日均天数 = 总天数 − 已过天数（**不含今天**）
                - 旧版本导入、被分错类的账单不会自动搬家：
                  推荐「撤销导入批次 → 重新导入」让新规则分对

                """.trimIndent(),
                now,
                now
            )
        )

        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.8', -3, 0, ?, ?)""",
            arrayOf(
                "doc-v0.8-announce",
                "v0.8 更新公告",
                """
                # v0.8 更新公告
                > 更新日期：2026-12-07

                ## 弹性池拆成两档
                - 原来的「弹性快乐池」拆成 **日常弹性** 和 **弹性享乐**：
                  奶茶零食走日常，大额娱乐走享乐
                - 日常额度还没花完时选享乐池，会提示一句，**但不拦你记账**
                - 老账单里的「弹性」全部落到日常档，不会因为升级突然变成超支
                - 账期里可以分别填两个池子的额度

                ## 退款不再是收入
                - 记退款时能挂到原来那笔消费上，额度**原路退回原池**
                - 挂不上原单（订单找不到了、原账单删了）就退回享乐池
                - 之前记成收入的退款，可以在账期里重新分池

                ## 花呗挂账有了入口
                - 记账时可以选付款账户；选花呗就是挂账：**占预算额度，但现金没出去**
                - 首页新增「花呗待还」卡，能看欠多少、什么时候该还
                - 还款单独记，**不会再重复算一次支出**，也不会二次扣预算

                ## 不计入本账期终于能勾了
                - 数据层早在 v0.5 就有了，界面一直没给开关，等于用不了
                - 现在记账时能勾选并填原因（报销 / 垫付 / 他人代付）
                - 勾了的流水在列表里灰显，仍留在账本里，只是不进统计、不占池子

                ## 说明
                - 退款金额大于原消费时，多出来的部分照样退回原池（会显示「退回超过支出」）
                - 花呗还款是「还欠款」，不是新消费，报表里单列，不混进支出
                - A钱/AA 垫付回款留到下一版，这版先把池子和退款做稳
                """.trimIndent(),
                now,
                now
            )
        )

        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.7', -2, 0, ?, ?)""",
            arrayOf(
                "doc-v0.7-announce",
                "v0.7 更新公告",
                """
                # v0.7 更新公告
                > 更新日期：2026-12-07

                ## 修了一个真 bug
                - 记账时终于能选「必扣池」了。之前池是从刚需/弹性推出来的，必扣池在界面上根本不存在，
                  房租话费只能记成弹性，把快乐预算吃掉一半

                ## 新增
                - **吃饭双档位**：在账期里定「最低档」和「吃好档」，首页一眼看出这期吃得省还是超
                - **批量修改**：流水页点「选择」，多选后能批量改分类/池/标签/备注。
                  执行前要手抄一串随机数字，防手滑
                - **桌面小组件**：今日可用 + 刚需余额 + 弹性余额，账本一变组件就跟着变
                - **0 元流水开关**：导入时可以选是否保留 0 元记录，默认跳过

                ## 说明
                - 吃饭两档只做统计对照，**不参与日均、不触发任何拦截**
                - 批量修改不提供改金额和日期：一次改几十笔的金额，出事时没法逐笔核对
                - 本周 / 本账期的小组件视图只占了位置，统计口径还没定，不做假数据
                """.trimIndent(),
                now,
                now
            )
        )

        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.6', -1, 0, ?, ?)""",
            arrayOf(
                "doc-v0.6-announce",
                "v0.6 更新公告",
                """
                # v0.6 更新公告
                > 更新日期：2026-12-07

                ## 界面
                - 底部导航收成三格：首页 / 流水 / 待核对
                - 报表和日历从首页右上角进，不再占常驻位置
                - 捕获到的支付集中到「待核对」页，首页只留一个入口卡片

                ## 新增
                - 每天定时提醒核对：只在**真的有待核对记录**时才提醒
                - 账单可以改：金额、分类、刚需/弹性、日期、备注都能改，改完预算立刻重算
                - 账单标签：`#请客` `#可报销` 这类，最多 6 个，支持常用标签一键选

                ## 说明
                - 提醒用普通闹钟，可能晚几分钟，不需要额外的精确闹钟权限
                - 改日期只能在本账期内移动；跨账期等于换一笔预算，请删掉重记
                - 标签跟着 JSON / CSV 一起导出
                """.trimIndent(),
                now,
                now
            )
        )

        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'ANNOUNCEMENT', ?, ?, 'v0.5', 0, 0, ?, ?)""",
            arrayOf(
                "doc-v0.5-announce",
                "v0.5 更新公告",
                """
                # v0.5 更新公告
                > 更新日期：2026-12-07

                ## 新增
                - 首页口径改为「本账期」，不再按自然月
                - 账期自动命名（如「12月账期」）与上期配置继承
                - 菜单按「账本与数据 / 规划 / 其他」重新分组
                - 公告与帮助支持 Markdown 排版

                ## 修复
                - 支付宝 / 微信账单导入：GBK 编码、表头不在首行、日期单元格
                - 分类映射改为可编辑的关键词表，兜底不再一律进「网购」
                - 支持「不计入本账期」（报销、垫付）

                ## 说明
                - 本应用纯离线，账本只存在这台手机上
                - 导入的账单不参与预算池，只进流水与统计
                """.trimIndent(),
                now,
                now
            )
        )

        db.execSQL(
            """INSERT OR IGNORE INTO documents
               (id, kind, title, body_md, version_tag, sort_order, is_read, published_at, updated_at)
               VALUES (?, 'HELP', ?, ?, 'v0.5', 10, 0, ?, ?)""",
            arrayOf(
                "doc-v0.5-help",
                "怎么用：吃饭安全底线",
                HELP_DOC_BODY,
                now,
                now
            )
        )
    }

    private fun countOf(db: SQLiteDatabase, table: String): Int =
        db.rawQuery("SELECT COUNT(*) FROM $table", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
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
