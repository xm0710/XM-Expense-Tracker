package com.xm.expense

import com.xm.expense.domain.NotificationParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 静态结构与约定守卫。
 *
 * 这一类测试不打桩、不跑业务，只读源码/清单/配置，守住「用类型系统管不住」的约定。
 * 参考 XM-Habit 的经验：有些错误 App 进程里完全无感，只在特定设备或特定升级路径上炸，
 * 纯逻辑测试测不出来，只能靠静态断言兜住。
 *
 * 判断标准始终是：**断言约定，不断言当前写法**。
 * 改实现方式但语义不变，这些断言不应该误报。
 */
class GuardTest {

    private val moduleRoot: File
        get() {
            var dir: File = File(System.getProperty("user.dir") ?: ".")
            for (i in 0 until 4) {
                if (File(dir, "build.gradle.kts").exists() && File(dir, "src/main").exists()) return dir
                dir = dir.parentFile ?: break
            }
            return File(".")
        }

    /** 仓库根；moduleRoot 是 00_Source/app，上溯两级。 */
    private val repoRoot: File get() = moduleRoot.parentFile.parentFile

    private fun src(path: String) = File(moduleRoot, "src/main/java/com/xm/expense/$path").readText()

    private fun manifest() = File(moduleRoot, "src/main/AndroidManifest.xml").readText()

    private fun domainFiles(): List<File> =
        File(moduleRoot, "src/main/java/com/xm/expense/domain")
            .listFiles { f -> f.extension == "kt" }?.toList().orEmpty()

    private fun buildGradle() = File(moduleRoot, "build.gradle.kts").readText()

    // ---------------- 权限边界 ----------------

    @Test
    fun `无障碍只在三个支付应用上工作，且只读不点、默认关闭`() {
        // 约定变更记录：
        //   v0.4 起本应用只走「通知使用权」，明确不申请无障碍。
        //   v0.5.3 用户要求补上「支付通知被关掉」的场景，改为**可选**支持无障碍。
        // 既然放开了，就必须用几条硬约束把它钉住，否则下一次改动很容易越界——
        // 无障碍的默认能力是「能看到整个屏幕」，不设边界就是在裸奔。
        val m = manifest()
        assertTrue("必须声明无障碍服务", m.contains("PaymentAccessibilityService"))
        assertTrue("必须绑定系统权限", m.contains("BIND_ACCESSIBILITY_SERVICE"))

        // ① 包名由系统过滤，而不是靠代码自觉
        val cfg = File(moduleRoot, "src/main/res/xml/payment_accessibility.xml").readText()
        val listed = Regex("""android:packageNames="([^"]*)"""")
            .find(cfg)?.groupValues?.get(1)
            ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
            ?: emptySet()
        assertEquals(
            "系统层面必须把可投递的包锁死在这三个支付应用上",
            setOf("com.tencent.mm", "com.eg.android.AlipayGphone", "com.eg.android.Alipay", "com.unionpay"),
            listed
        )
        assertTrue("必须能读窗口内容（不然这个服务没有意义）", cfg.contains("canRetrieveWindowContent=\"true\""))

        // ② 只读：不许点击、不许输入、不许手势
        //    按「调用形态」查而不是按关键字查——注释里正好写了「从不 performAction」，
        //    只查关键字会把这句说明本身当成违规（这条守卫第一版就误伤了自己）。
        val svc = src("service/PaymentAccessibilityService.kt")
        assertFalse("服务里不许调用 performAction（会把只读变成可操控）", svc.contains("performAction("))
        assertFalse("不许调用 performGlobalAction", svc.contains("performGlobalAction("))
        assertFalse("不许在配置里声明手势能力", cfg.contains("canPerformGestures"))

        // ③ 默认关闭：装上就等于开始读屏幕是不可接受的
        val prefs = src("data/Prefs.kt")
        assertTrue(
            "无障碍开关必须默认 false",
            prefs.contains("getBoolean(\"a11y_enabled\", false)")
        )

        // ④ 解析层同样要先查白名单，不能只依赖 service 配置
        val parser = src("domain/ScreenCaptureParser.kt")
        assertTrue("解析层必须自己再查一次白名单", parser.contains("WHITELIST"))
    }

    @Test
    fun `不许申请外部存储权限`() {
        // 定位是纯离线轻量：导出走 SAF，导入走文件选择器，都不需要存储权限。
        val m = manifest()
        for (p in listOf(
            "WRITE_EXTERNAL_STORAGE", "READ_EXTERNAL_STORAGE",
            "MANAGE_EXTERNAL_STORAGE", "READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO"
        )) {
            assertFalse("不该申请 $p", m.contains(p))
        }
    }

    @Test
    fun `通知监听服务声明必须正确`() {
        val m = manifest()
        val serviceStart = m.indexOf("PaymentNotificationListener")
        assertTrue("服务必须注册在清单里", serviceStart > 0)
        val block = m.substring(maxOf(0, serviceStart - 400), minOf(m.length, serviceStart + 400))
        assertTrue("必须绑定系统的通知监听权限", block.contains("BIND_NOTIFICATION_LISTENER_SERVICE"))
        assertTrue("监听服务不许对外导出", block.contains("""android:exported="false""""))
        assertTrue("必须有 NotificationListenerService 的 intent-filter",
            m.contains("android.service.notification.NotificationListenerService"))
    }

    @Test
    fun `主 Activity 必须可启动且是唯一入口`() {
        val m = manifest()
        assertTrue("必须有 LAUNCHER 入口", m.contains("android.intent.category.LAUNCHER"))
        val mainStart = m.indexOf(".ui.MainActivity")
        assertTrue("MainActivity 必须注册", mainStart > 0)
        val block = m.substring(maxOf(0, mainStart - 200), minOf(m.length, mainStart + 400))
        assertTrue("启动页必须导出", block.contains("""android:exported="true""""))
        assertEquals("只能有一个 LAUNCHER 入口", 1, Regex("android.intent.category.LAUNCHER").findAll(m).count())
    }

    // ---------------- 金额不许浮点 ----------------

    @Test
    fun `金额一律整数分，源码里不许出现浮点金额类型`() {
        // 浮点算钱会在小额累加时漂移，这是账本类应用的常识红线。
        val models = src("domain/Models.kt")
        assertTrue(models.contains("amountCents: Long"))
        assertTrue(models.contains("incomeCents: Long"))
        // v0.10 底线模型：到账/余额/底线/可自由支配全部整数分
        val floor = src("domain/FloorBudget.kt")
        assertTrue(floor.contains("balanceCents: Long"))
        assertTrue(floor.contains("safeFloorCents: Long"))
        assertTrue(floor.contains("freeCents: Long"))
        assertFalse("Models 里不该有 Double 金额", Regex(""":\s*Double\b""").containsMatchIn(models))
        assertFalse("Models 里不该有 Float 金额", Regex(""":\s*Float\b""").containsMatchIn(models))
        assertFalse("FloorBudget 里不该有 Double 金额", Regex(""":\s*Double\b""").containsMatchIn(floor))
        assertFalse("FloorBudget 里不该有 Float 金额", Regex(""":\s*Float\b""").containsMatchIn(floor))
    }

    @Test
    fun `建表语句里金额列必须是 integer`() {
        val db = src("data/Database.kt")
        assertTrue(db.contains("amount_cents integer"))
        assertTrue(db.contains("income_cents integer"))
        assertTrue(db.contains("fixed_cents integer"))
        assertTrue(db.contains("base_cents integer"))
        // 老列 flex_cents 保留（不 DROP），新列 daily/pleasure 也必须是 integer
        assertTrue(db.contains("flex_cents integer"))
        assertTrue(db.contains("daily_cents integer"))
        assertTrue(db.contains("pleasure_cents integer"))
        assertFalse("金额列不许用 real", Regex("""_cents\s+real""").containsMatchIn(db))
    }

    // ---------------- 启动路径不许抛 ----------------

    @Test
    fun `计算层不许直接调会抛异常的 Dates_parse`() {
        // v0.3 事故：坏日期进库后，Budget.snapshot 在启动路径上抛 DateTimeParseException。
        // 计算层一律用 parseOrNull / 降级，不许裸解析。
        for (f in domainFiles()) {
            val text = f.readText()
            assertFalse(
                "${f.name} 不许裸调 Dates.parse()，应当用 parseOrNull 并降级",
                text.contains("Dates.parse(")
            )
        }
    }

    @Test
    fun `升级分支必须覆盖 1 到 DB_VERSION 之间每一个版本`() {
        // 有人升了 DB_VERSION 但忘了加分支，老用户就永远停在旧结构上。
        val text = src("data/Database.kt")
        val version = Regex("""const val DB_VERSION = (\d+)""").find(text)?.groupValues?.get(1)?.toInt()
            ?: error("找不到 DB_VERSION")
        val guarded = Regex("""oldVersion < (\d+)""").findAll(text)
            .map { it.groupValues[1].toInt() }.toSet()
        assertEquals(
            "升级分支必须恰好覆盖 2..$version",
            (2..version).toSet(), guarded
        )
    }

    // ---------------- 隐私承诺 ----------------

    @Test
    fun `故障报告不许带任何账本金额`() {
        // 抽屉里那个「导出故障报告」是给用户发出来的，里面有金额就等于泄露账本。
        val bug = src("util/BugReport.kt")
        assertFalse(bug.contains("amountCents"))
        assertFalse(bug.contains("Money."))
        assertFalse(bug.contains("incomeCents"))
    }

    // ---------------- 通知白名单不许扩大 ----------------

    @Test
    fun `通知捕获只认微信支付支付宝云闪付三家`() {
        // 支付宝历史上注册过两个包名，所以是 4 条记录、3 家品牌。
        // 这里比对精确集合：加一家、删一家都会红，防止白名单被悄悄放宽。
        val pkgs = NotificationParser.WHITELIST.map { it.packageName }.toSet()
        assertEquals(
            "白名单不许悄悄扩大或缩小",
            setOf(
                "com.tencent.mm",            // 微信支付
                "com.eg.android.Alipay",     // 支付宝
                "com.eg.android.AlipayGphone", // 支付宝（另一注册包名）
                "com.unionpay"               // 云闪付
            ),
            pkgs
        )
        val brands = NotificationParser.WHITELIST.map { it.label }.toSet()
        assertEquals("只允许三家品牌", setOf("微信支付", "支付宝", "云闪付"), brands)

        // 随便一个 App 的通知必须被丢弃，且不报错
        assertNull(NotificationParser.parse("com.example.shop", "支付成功", "已支付 30.00 元"))
        assertNull(NotificationParser.parse("com.tencent.mobileqq", "支付成功", "已支付 30.00 元"))
    }

    // ---------------- 版本号 ----------------

    @Test
    fun `版本号格式合规且不倒退`() {
        val g = buildGradle()
        val name = Regex("""versionName\s*=\s*"([^"]+)"""").find(g)?.groupValues?.get(1)
            ?: error("找不到 versionName")
        val code = Regex("""versionCode\s*=\s*(\d+)""").find(g)?.groupValues?.get(1)?.toInt()
            ?: error("找不到 versionCode")

        assertTrue("版本号必须形如 1.23 / 0.4", Regex("""^\d+\.\d+(\.\d+)?$""").matches(name))
        val parts = name.split(".")
        val expectedMin = parts[0].toInt() * 10 + parts[1].toInt()
        assertTrue(
            "versionCode($code) 必须不小于 主*10+次($expectedMin)，否则升级会判成降级",
            code >= expectedMin
        )
    }

    @Test
    fun `包名必须保持官方名称，不许改`() {
        val g = buildGradle()
        assertTrue(g.contains("""applicationId = "com.xm.expense""""))
        assertTrue(g.contains("""namespace = "com.xm.expense""""))
    }

    @Test
    fun `应用显示名必须是 XM记账`() {
        val strings = File(moduleRoot, "src/main/res/values/strings.xml").readText()
        assertTrue("应用名必须是「XM记账」", strings.contains("""<string name="app_name">XM记账</string>"""))
    }

    // ---------------- 口径守卫：首页不许退回「本月」 ----------------

    @Test
    fun `首页口径必须是本账期，不许再出现本月字样`() {
        // 文档 1.1 与阶段 2 拍板：**首页**按账期看（这笔生活费还剩多少），
        // 报表/日历按自然月看事实。首页一旦退回「本月」，两套口径就又混成一锅。
        val screens = src("ui/Screens.kt")
        assertFalse(
            "首页不许再出现「本月」字样，应当写「本账期」",
            screens.contains("本月")
        )
        assertTrue("首页必须明确标注本账期口径", screens.contains("本账期"))
    }

    // ---------------- 菜单骨架：未实现的必须置灰，且范围不许悄悄变 ----------------

    @Test
    fun `五个未实现功能一律置灰不可点`() {
        val drawer = src("ui/Drawer.kt")
        // 按 DrawerItem 切块，逐个看它是不是 enabled = false
        val blocks = drawer.split("DrawerItem(").drop(1)
        fun blockOf(title: String): String? =
            blocks.firstOrNull { it.contains("""title = "$title"""") }

        for (name in listOf("搜索账单", "报销管理", "分期·周期", "存钱计划", "意见反馈")) {
            val b = blockOf(name) ?: error("抽屉里找不到「$name」，菜单骨架被删了？")
            assertTrue(
                "「$name」本轮没有页面，必须 enabled = false 置灰，否则就是个点了没反应的死入口",
                b.contains("enabled = false")
            )
        }
        // 反方向：真做了页面的两项不许被顺手置灰
        for (name in listOf("我的账本", "设置 · 关于")) {
            val b = blockOf(name) ?: error("抽屉里找不到「$name」")
            assertFalse("「$name」已经有页面，不该置灰", b.contains("enabled = false"))
        }
    }

    @Test
    fun `抽屉必须分三组且分组标题齐全`() {
        val drawer = src("ui/Drawer.kt")
        for (group in listOf("账本与数据", "规划", "其他")) {
            assertTrue("缺少分组「$group」", drawer.contains("""DrawerGroup("$group")"""))
        }
    }

    // ---------------- Markdown 渲染器不许上 WebView ----------------

    @Test
    fun `Markdown 渲染不许使用 WebView`() {
        // 纯离线的承诺不是「不联网时也能用」，而是「没有联网的路径」。
        // WebView 即使关了 JS 也仍是个能发请求的运行时，一旦引入就等于自己开了口子。
        // 注意：断言的是 import，不是注释里的字眼——注释解释「为什么不用」是应该保留的。
        for (f in listOf("util/Markdown.kt", "ui/MarkdownPage.kt")) {
            val text = src(f)
            assertFalse("$f 不许引入 WebView", text.contains("android.webkit"))
            assertFalse("$f 不许开 JS", text.contains("setJavaScriptEnabled"))
            assertFalse("$f 不许 loadUrl", text.contains("loadUrl"))
        }
    }

    @Test
    fun `Markdown 链接只放行 https`() {
        val md = src("util/Markdown.kt")
        assertTrue("必须显式校验 https", md.contains("\"https://\""))
        assertFalse("不许放行 javascript 协议", md.contains("\"javascript:\""))
    }

    @Test
    fun `通知监听三处正文都要读`() {
        // 折叠态 EXTRA_TEXT、展开态 EXTRA_BIG_TEXT、状态栏 tickerText。
        // 有些 ROM 锁屏时只填 ticker，只看 EXTRA_TEXT 会整条漏捕 ——
        // 用户看到的现象就是「开了通知记账，可一笔都没捕到」。
        val src = src("service/PaymentNotificationListener.kt")
        assertTrue("必须读 EXTRA_TEXT", src.contains("EXTRA_TEXT"))
        assertTrue("必须读 EXTRA_BIG_TEXT", src.contains("EXTRA_BIG_TEXT"))
        assertTrue("必须读 tickerText", src.contains("tickerText"))
    }

    // ---------------- 导航骨架：报表/日历不许再占底部导航 ----------------

    @Test
    fun `底部导航只留三格，报表日历改成首页入口`() {
        // v0.6 用户拍板：报表和日历首页顶栏已经能进，不该再占一个常驻格子。
        // 断言的是「导航项里没有这两个名字」，而不是图标——首页顶栏仍然用同样的图标。
        val main = src("ui/MainActivity.kt")
        val block = main.substringAfter("val navItems", "").substringBefore(")\n", "")
        assertTrue("导航块没找到，结构变了就同步改这条守卫", block.isNotBlank())
        assertFalse("报表不该再是底部导航项", block.contains("""NavItem("报表""""))
        assertFalse("日历不该再是底部导航项", block.contains("""NavItem("日历""""))
        assertTrue("待核对必须是一等入口（捕获集中展示）", block.contains("""NavItem("待核对""""))
        assertTrue(
            "待核对要带未核对角标",
            block.contains("badge = state.pendingCaptures.size")
        )
    }

    // ---------------- 每日提醒：不许多要权限 ----------------

    @Test
    fun `每日提醒用非精确闹钟，不许申请精确闹钟权限`() {
        // 提醒晚几分钟没有代价；SCHEDULE_EXACT_ALARM 在 Android 12+ 要单独授权，
        // USE_EXACT_ALARM 更要在商店里解释用途。为一个「该核对了」付这个代价不值得。
        //
        // 只查 uses-permission 声明，不查全文：代码注释里正好写着「不申请
        // SCHEDULE_EXACT_ALARM」，按关键字查会把说明本身判成违规
        // （这条守卫第一版就是这么红的，和当初 performAction 那次同一个坑）。
        val declared = Regex("""<uses-permission[^>]*android:name="([^"]+)"""")
            .findAll(manifest())
            .map { it.groupValues[1] }
            .toSet()
        assertFalse(
            "不许申请 SCHEDULE_EXACT_ALARM，实际声明：$declared",
            declared.any { it.endsWith("SCHEDULE_EXACT_ALARM") }
        )
        assertFalse(
            "不许申请 USE_EXACT_ALARM，实际声明：$declared",
            declared.any { it.endsWith("USE_EXACT_ALARM") }
        )
        val reminder = src("util/CheckReminder.kt")
        assertTrue("必须用 setAndAllowWhileIdle，才能在不精确的前提下尽量准点", reminder.contains("setAndAllowWhileIdle"))
        assertFalse("不许用精确闹钟 API", reminder.contains("setExact("))
        assertFalse("不许用精确闹钟 API", reminder.contains("setExactAndAllowWhileIdle("))
    }

    @Test
    fun `每日提醒默认关闭且重启后要能自己恢复`() {
        val prefs = src("data/Prefs.kt")
        assertTrue(
            "提醒开关必须默认 false，装完就开始弹通知不可接受",
            prefs.contains("getBoolean(\"remind_enabled\", false)")
        )
        // 闹钟不跨重启保留：没有这条，用户设的提醒会在下次重启后永久消失
        val m = manifest()
        assertTrue("必须声明开机广播", m.contains("android.intent.action.BOOT_COMPLETED"))
        assertTrue("必须有 BootReceiver", m.contains("BootReceiver"))
    }

    @Test
    fun `提醒接收器不对外导出`() {
        // 提醒广播只能由自己排的闹钟触发；导出等于给别的应用一个「帮我弹通知」的入口。
        val m = manifest()
        val start = m.indexOf("ReminderReceiver")
        assertTrue("提醒接收器必须注册", start > 0)
        val block = m.substring(maxOf(0, start - 160), minOf(m.length, start + 160))
        assertTrue("提醒接收器必须 exported=false", block.contains("""android:exported="false""""))
    }

    // ---------------- 账单标签：必须真的落库 ----------------

    @Test
    fun `账单标签必须落库且有默认值`() {
        // 标签是用户敲进去的内容，只存在内存里等于白记；升级路径上默认 '' 也必须是
        // 空标签而不是某种「猜出来的来源」。
        val db = src("data/Database.kt")
        assertTrue("bills 必须有 tags 列，默认空", db.contains("tags text DEFAULT '' NOT NULL"))
        val repo = src("data/Repository.kt")
        assertTrue("写入必须带上 tags", repo.contains("""put("tags""""))
        assertTrue("读取必须读 tags", repo.contains("""c.str("tags")"""))
        // 归一化只允许有一个入口，散落在 UI 层就会写进三种写法
        assertTrue("标签归一化必须走 Tags", repo.contains("Tags.normalize"))
    }

    // ---------------- v0.7：双档位 / 批量修改 / 小组件 / 超级岛（v0.10 起守卫改为底线模型） ----------------

    @Test
    fun `记账链路必须走底线风险确认，不再有池参数`() {
        // v0.10 拍板：多池废弃。底线校验只看「吃饭 / 非吃饭」分类，
        // 弹窗提交前必须先弹风险确认、由人决定记不记。
        val state = src("ui/AppState.kt")
        assertTrue(
            "previewBill 必须接分类（底线只看吃饭/非吃饭）",
            state.contains("fun previewBill(amountCents: Long, categoryId: String")
        )
        assertTrue(
            "previewBill 必须返回 FloorBudget.Risk",
            state.contains("FloorBudget.Risk?")
        )
        // 旧的多池入口不许回潮
        assertFalse(
            "addBill 不许再接受显式 pool（多池已废弃）",
            state.contains("pool: Pool? = null")
        )
        val dialogs = src("ui/Dialogs.kt")
        assertTrue(
            "记账弹窗必须持有底线风险状态",
            dialogs.contains("mutableStateOf<FloorBudget.Risk?>")
        )
        assertTrue(
            "提交前必须先调用 previewBill",
            dialogs.contains("state.previewBill(cents, categoryId, type)")
        )
    }

    @Test
    fun `DB_VERSION 11 必须有对应的升级分支`() {
        val db = src("data/Database.kt")
        assertTrue("版本号必须是 11", db.contains("const val DB_VERSION = 11"))
        // 逐级升级分支一个都不能丢：老用户要逐级升，跳级会漏列
        assertTrue("缺 oldVersion < 7 分支，v6 老用户升上来会没有吃好档列", db.contains("if (oldVersion < 7) addV7(db)"))
        assertTrue(
            "缺 oldVersion < 8 分支，v7 老用户升上来不会有日常弹性/享乐拆分与花呗字段",
            db.contains("if (oldVersion < 8) addV8(db)")
        )
        assertTrue(
            "缺 oldVersion < 9 分支，v8 老用户升上来不会有饮品四分类与配置留痕表",
            db.contains("if (oldVersion < 9) addV9(db)")
        )
        assertTrue(
            "缺 oldVersion < 10 分支，v9 老用户升上来收不到 v0.9/v0.9.1 公告",
            db.contains("if (oldVersion < 10) addV10(db)")
        )
        assertTrue(
            "缺 oldVersion < 11 分支，老用户升上来帮助文档还是旧的三池用法",
            db.contains("if (oldVersion < 11) addV11(db)")
        )
    }

    @Test
    fun `批量修改必须过手抄随机数`() {
        // 一次动几十条账，靠「再点一次确认」拦不住手滑。校验必须在执行前，
        // 而且必须比对用户输入，不能只是「弹过窗就算确认」。
        val bulk = src("ui/BulkEdit.kt")
        assertTrue("必须调用 ConfirmCode.matches", bulk.contains("ConfirmCode.matches(typed, code)"))
        // 执行发生在「校验通过」的分支里：先比对，再进 if
        assertTrue(
            "必须先校验再执行",
            bulk.indexOf("ConfirmCode.matches") < bulk.indexOf("if (applyNow() ==")
        )
        assertTrue("码必须是本地生成的", bulk.contains("ConfirmCode.generate()"))
    }

    @Test
    fun `零元流水默认不保留`() {
        // 默认保留会让导入结果瞬间变成一堆 0 元噪音；但必须留开关给要对账的人。
        val prefs = src("data/Prefs.kt")
        assertTrue(
            "默认值必须是 false",
            prefs.contains("""sp.getBoolean("keep_zero_imports", false)""")
        )
        val imp = src("data/Import.kt")
        assertTrue("解析必须能被开关影响", imp.contains("keepZeroAmount"))
        assertTrue("0 元行要真的被跳过", imp.contains("cents == 0L && !keepZeroAmount"))
    }

    @Test
    fun `桌面组件不许导出也没法被外部拉起`() {
        val m = manifest()
        val start = m.indexOf("DailyWidgetProvider")
        assertTrue("组件必须注册", start > 0)
        val block = m.substring(maxOf(0, start - 120), minOf(m.length, start + 520))
        assertTrue("组件接收器必须 exported=false", block.contains("""android:exported="false""""))
        assertTrue("必须声明 provider meta-data", block.contains("android.appwidget.provider"))
    }

    @Test
    fun `页面返回走返回栈不允许直接跳主页回桌面`() {
        // v0.12 修 retour bug：之前没有 BackHandler，系统返回键直接 finish Activity，
        // 从报表/日历/公告「返回」变成回桌面。守卫约定：
        //  1. 必须注册 BackHandler；
        //  2. 维护返回栈（mutableStateListOf<AppPage>）；
        //  3. 所有二级页的 onBack 都走 popBack()，不许再写 `page = AppPage.Main`。
        val main = src("ui/MainActivity.kt")
        assertTrue("必须注册系统返回处理器", main.contains("BackHandler"))
        assertTrue("必须维护页面返回栈", main.contains("mutableStateListOf<AppPage>"))
        assertTrue("必须有出栈函数", main.contains("fun popBack()"))
        assertTrue("onBack 必须走出栈", main.contains("onBack = { popBack() }"))
        // 除了 popToMain() 内部那一处，页面主体里不许再有 `page = AppPage.Main`
        // 这种绕过栈的写法（两处分别出现在 navigate/popToMain 中，属于合法实现）。
        val directAssigns = Regex("page = AppPage\\.Main").findAll(main).count()
        assertTrue(
            "绕过返回栈直接 page = Main 的写法最多只能剩 popToMain 内的 1 处，实际 $directAssigns",
            directAssigns <= 1
        )
    }

    @Test
    fun `收支提醒总开关必须默认开`() {
        // budgetIslandEnabled 现在语义是「收支提醒推送总开关」——默认关开箱就没提醒。
        // islandEnabled 是遗留开关（v0.12.1 起不再影响通知），仅保留设置页兼容，不再断言。
        val prefs = src("data/Prefs.kt")
        assertTrue(
            "预算提醒必须默认开",
            prefs.contains("getBoolean(\"budget_island_enabled\", true)")
        )
    }

    @Test
    fun `岛参数只能经 IslandPoster 挂载且必须先掐网`() {
        // v0.13.1：上岛恢复成 App 自己做，但只允许一条路——IslandPoster 内部
        // 「先掐 xmsf 网络，成功了才挂 miui.focus.param」。v0.12 事故正是顺序反过来：
        // 先挂参数再 notify，鉴权失败后通知被吞成轻提示，提醒彻底收不到。
        val poster = src("util/island/IslandPoster.kt")
        val blockAt = poster.indexOf("XmsfGate.block(")
        val putAt = poster.indexOf("putString")
        assertTrue("必须先掐网再挂参数，顺序反了就是 v0.12 复现", blockAt >= 0 && blockAt < putAt)
        assertTrue("被系统吞掉后必须能摘参数重发，否则岛挂了通知也没了", poster.contains("extras.remove"))

        val focus = src("util/FocusNotification.kt")
        val attachBody = focus.substring(focus.indexOf("fun attach("))
        assertTrue("attach 保持 no-op：谁都不许绕开 IslandPoster 直接挂", attachBody.contains("): Boolean = false"))
        assertTrue("attach 不许碰 notification.extras", !attachBody.contains("putString"))

        for (file in listOf("util/BudgetIsland.kt", "util/CheckReminder.kt", "util/CaptureIsland.kt")) {
            val body = src(file)
            // 允许出现「别加回来」的注释，但不允许真实调用
            val codeOnly = body.lines().filter { !it.trim().startsWith("*") && !it.trim().startsWith("//") }.joinToString("\n")
            assertFalse("$file 不许自己塞岛参数", codeOnly.contains("miui.focus.param"))
            assertFalse("$file 不许直接调 FocusNotification.attach", codeOnly.contains("FocusNotification.attach"))
        }
    }

    @Test
    fun `上岛前必须等规则落地并先取消旧通知`() {
        // v0.13.2 修的两处时序 bug：
        // 1) 掐网后立刻 notify，防火墙规则还没生效，鉴权照样通过 → 参数白挂；
        //    HyperBridge 这里固定等 50ms。
        // 2) 同 id 的旧通知不先取消，SystemUI 只静默更新内容、不再展开岛。
        val poster = src("util/island/IslandPoster.kt")
        val blockAt = poster.indexOf("XmsfGate.block(")
        val sleepAt = poster.indexOf("Thread.sleep(SETTLE_DELAY_MS)")
        val cancelAt = poster.indexOf("nm.cancel(id)")
        val notifyAt = poster.indexOf("nm.notify(id, notification)")
        assertTrue("必须定义规则落地等待常量", poster.contains("SETTLE_DELAY_MS"))
        assertTrue("掐网之后、挂参数之前要等规则落地", blockAt in 0..sleepAt)
        assertTrue("notify 之前必须先取消同 id 旧通知", cancelAt in 0..notifyAt)
        assertTrue("取消与重发之间要有间隔常量", poster.contains("CANCEL_GAP_MS"))
    }

    @Test
    fun `上岛必须给用户 Shizuku 授权入口`() {
        // v0.13.1 的事故：只「检查」Shizuku 有没有授权，从不主动申请，
        // 用户开了开关也永远卡在未授权，界面上还看不出来。
        val panel = src("ui/WidgetPanel.kt")
        assertTrue("设置页必须能主动申请 Shizuku 权限", panel.contains("ShizukuGrant.requestPermission()"))
        assertTrue("必须展示链路状态而不是只给一个开关", panel.contains("IslandStatus.read("))
        assertTrue("必须提供自检入口", panel.contains("IslandStatus.selfTest("))
    }

    @Test
    fun `掐网必须有 root 兜底且失败要能说清原因`() {
        // v0.13.2 真机事故：Shizuku 只能拿 shell 身份，setUidFirewallRule 在部分 HyperOS
        // 上要系统级权限，抛 SecurityException → 掐网永远失败，而界面只说「失败」两个字，
        // 用户和我都无从判断卡在哪。现在要求：有 root 兜底 + 失败原因必须留痕。
        val gate = src("util/island/XmsfGate.kt")
        assertTrue("Shizuku 之外必须有 root 兜底", gate.contains("RootShell.run("))
        assertTrue("root 兜底必须用 iptables 按 uid 丢包", gate.contains("--uid-owner"))
        assertTrue("规则必须用 -C 反查确认真落地了", gate.contains("-C OUTPUT"))
        assertTrue("失败原因必须留痕", gate.contains("var lastError"))

        val status = src("util/island/IslandStatus.kt")
        assertTrue("自检必须把失败原因摊给用户", status.contains("XmsfGate.lastError"))
    }

    @Test
    fun `记账卡片必须走 superx 岛且到点腾出岛位`() {
        // v0.13.13：真机已验证 superx 两条实验（4397 灵动复刻 / 4398 灵动·前台服务）都能上岛，
        // 生产改走 SuperxIsland；媒体借道只作回滚保留，不再被任何生产文件调用。
        // 卡片是 ongoing（划不掉），所以「到点自动收」是必须守住的产品行为，不是优化项。
        val sx = src("util/island/SuperxIsland.kt")
        assertTrue("必须有停留上限", sx.contains("HOLD_MS = 20_000L"))
        assertTrue("必须到点自动收", sx.contains("scheduleDismiss(") && sx.contains("postDelayed"))
        assertTrue("收回必须 cancel 通知", sx.contains("nm(app)?.cancel(id)"))
        assertTrue("卡片必须 ongoing（灵动蓝盒同样）", sx.contains(".setOngoing(true)"))

        for (file in listOf("util/BudgetIsland.kt", "util/CaptureIsland.kt")) {
            val body = src(file)
            assertTrue("$file 必须经 SuperxIsland 投递", body.contains("SuperxIsland.post("))
            assertFalse("$file 不许再借媒体岛投递", body.contains("MediaIsland.post("))
            assertFalse("$file 不许再挂旧焦点参数", body.contains("FocusNotification.buildPayload"))
        }

        // 媒体层保留作回滚：真复现问题时还要能一键换回，所以它的不变量不许烂
        val media = src("util/island/MediaIsland.kt")
        assertTrue("回滚层必须仍是完整实现", media.contains("MediaSession(") && media.contains("STATE_NONE"))
    }

    @Test
    fun `待确认卡片必须与收支卡片用不同通知 id`() {
        // 共用一个 id 会被系统当成同一条通知刷新：记账回执和待确认会互相顶掉，
        // 用户永远只能看到后到的那一类。
        val budgetId = Regex("NOTIFY_ID\\s*=\\s*(\\d+)").find(src("util/BudgetIsland.kt"))?.groupValues?.get(1)
        val captureId = Regex("NOTIFY_ID\\s*=\\s*(\\d+)").find(src("util/CaptureIsland.kt"))?.groupValues?.get(1)
        assertTrue("收支卡片的通知 id 必须能读出来", budgetId != null)
        assertTrue("待确认卡片的通知 id 必须能读出来", captureId != null)
        assertFalse("两类卡片必须用不同通知 id，否则互相覆盖", budgetId == captureId)
    }

    @Test
    fun `同一 id 重发岛卡片必须重置停留计时`() {
        // 收支卡与待确认卡都用固定 id：连续记两笔时第二笔会刷新同一条通知。
        // 若重发只 postDelayed 不撤旧任务，第二笔会被「第一笔的 20 秒」提前收走，
        // 用户看到的是「刚记完就闪没了」。手动收 / 回到 App 收也一样要撤任务。
        val code = src("util/island/SuperxIsland.kt")
            .lines()
            .filterNot {
                val t = it.trim()
                t.startsWith("//") || t.startsWith("*") || t.startsWith("/*")
            }
            .joinToString("\n")
        assertTrue("必须按 id 记住定时任务", code.contains("dismissals"))
        assertTrue("重发前必须撤掉上一轮的定时器", code.contains("removeCallbacks(previous)"))
        assertTrue("手动收回必须把任务一并摘掉", code.contains("dismissals.remove(id)"))
        assertTrue("定时任务必须在主线程跑", code.contains("main.postDelayed"))

        for (file in listOf("util/BudgetIsland.kt", "util/CaptureIsland.kt")) {
            assertTrue("$file 必须能主动收卡", src(file).contains("fun dismiss("))
        }
        val activity = src("ui/MainActivity.kt")
        assertTrue(
            "回到 App 必须收掉两类卡片（点开走 onNewIntent，从桌面回来走 onResume）",
            activity.contains("BudgetIsland.dismiss(") && activity.contains("CaptureIsland.dismiss(")
        )
        assertTrue("onNewIntent 也要收", activity.contains("dismissIslandCards()"))
    }

    @Test
    fun `提醒通知必须是干净的标准通知`() {
        // 三类卡片都得真的发得出去，且**能不能弹从不依赖厂商私有 extra**。
        // v0.13.13 起收支/待确认走 SuperxIsland（superx 新协议，真机已验证），核对提醒仍是标准通知。
        for (file in listOf("util/BudgetIsland.kt", "util/CheckReminder.kt", "util/CaptureIsland.kt")) {
            val body = src(file)
            assertTrue(
                "$file 必须真的发出去（notify / IslandPoster / SuperxIsland）",
                body.contains("notify(") || body.contains("IslandPoster.post(") || body.contains("SuperxIsland.post(")
            )
        }
        val poster = src("util/island/IslandPoster.kt")
        assertTrue(
            "兜底路径必须存在：不管挂没挂参数，最终都有一条 nm.notify 发干净通知",
            poster.contains("nm.notify(id, notification)")
        )
    }

    @Test
    fun `小组件规格必须是 2x2`() {
        // v0.13.2 产品定的规格：桌面上默认占一个小方块（2×2），不再默认占满一行。
        // minWidth/minHeight 是「格子 → dp」的下限算法（2 格 ≈ 110dp），写小了桌面会只给 1×1。
        val info = File(moduleRoot, "src/main/res/xml/widget_daily_info.xml").readText()
        assertTrue("必须默认 2 列", info.contains("targetCellWidth=\"2\""))
        assertTrue("必须默认 2 行", info.contains("targetCellHeight=\"2\""))
        assertTrue("minWidth 要按 2 格算（110dp）", info.contains("minWidth=\"110dp\""))
        assertTrue("minHeight 要按 2 格算（110dp）", info.contains("minHeight=\"110dp\""))
        assertTrue("拉大后要能自适应，不能留一块死版", info.contains("resizeMode=\"horizontal|vertical\""))
    }

    // ---------------- v0.13：图表动效与热力图语义色 ----------------

    @Test
    fun `图表重播动效必须先归零且放慢`() {
        // v0.12 事故：LaunchedEffect(replayKey) 重跑时 Animatable 停在 1f，
        // animateTo(1f) 原地不动 → 用户「有时候点进去没有动效」。
        // v0.13 修复：每次重播前 snapTo(0f)，并把 spring 放慢到肉眼可辨。
        // 这条守卫锁住约定（不是写法）：只要重播路径还在，就必须先归零再起动画。
        val charts = src("ui/Charts.kt")
        val effectRaw = charts.substring(
            charts.indexOf("LaunchedEffect(replayKey)")
        ).substringBefore("\n    }")
        // 只认真实代码行：注释掉的 snapTo 不算数（否则「注释掉修复」这种回归抓不到）
        val effect = effectRaw.lines().filter {
            val t = it.trim()
            !t.startsWith("//") && !t.startsWith("*")
        }.joinToString("\n")
        assertTrue("重播必须先 snapTo(0f) 归零，否则停在 1f 时动画不播", effect.contains("snapTo(0f)"))
        assertTrue("重播必须 animateTo(1f) 走到终点", effect.contains("animateTo("))
        val snapAt = effect.indexOf("snapTo(0f)")
        val animateAt = effect.indexOf("animateTo(")
        assertTrue("snapTo(0f) 必须排在 animateTo 之前", snapAt in 0 until animateAt)
        assertTrue("动效必须放慢：StiffnessLow（MediumLow 太快，用户看不清）", charts.contains("Spring.StiffnessLow"))
    }

    @Test
    fun `日历热力图必须是收入绿支出红`() {
        // v0.12 热力图用琥珀单色，且支出金额用 Ink 色，用户反馈「收支颜色反了/太丑」。
        // v0.13 改为收支语义色：收入绿、支出红，金额越大底越深。
        // 守卫锁约定：两条语义色都存在、tone 按收支方向分流、支出文字用 Red 而非 Ink。
        val screens = src("ui/Screens.kt")
        assertTrue("热力方向枚举必须区分收入/支出", screens.contains("enum class HeatTone"))
        assertTrue("HeatTone 必须含 INCOME", screens.contains("HeatTone.INCOME"))
        assertTrue("HeatTone 必须含 EXPENSE", screens.contains("HeatTone.EXPENSE"))
        assertTrue("收入热力必须落到语义绿 Palette.Income", screens.contains("HeatTone.INCOME -> Color"))
        assertTrue("支出热力必须落到语义红 Palette.Red", screens.contains("HeatTone.EXPENSE -> Color"))
        val cell = screens.substring(screens.indexOf("private fun CalendarCellView("))
        assertTrue(
            "支出金额文字必须用 Palette.Red，不许退回 Palette.Ink",
            cell.contains("to Palette.Red") && !cell.contains("t.expense > 0L -> \"-\${Money.format(t.expense)}\" to Palette.Ink")
        )
    }

    @Test
    fun `实验台四条通道必须各自独立且抓 extras 走 root`() {
        // v0.13.1~v0.13.3 三轮都是「改了 → 真机没反应 → 只能猜」：
        // SystemUI 不渲染胶囊时静默降级，不报错、不留日志。
        // v0.13.4 加实验台，用排除法定位卡点。守卫锁三件事：
        // ① 实验通知 id 必须与业务通知（4301/4302/4202）完全不撞，否则会顶掉真卡片；
        // ② 焦点实验必须复用 IslandPoster（即掐网链路），不然测的不是生产路径；
        // ③ 抓 extras 必须通过 RootShell（无 root 要能说清原因），不许静默空返回。
        val lab = src("util/island/IslandLab.kt")
        listOf("4391", "4392", "4393", "4394", "4395", "4396").forEach {
            assertTrue("实验台必须有独立 id $it", lab.contains("= $it") || lab.contains("$it"))
        }
        assertTrue("实验台 id 段不许碰业务 id", !lab.contains("= 4301") && !lab.contains("= 4302") && !lab.contains("= 4202"))
        assertTrue("焦点实验必须走 IslandPoster，测的才是生产链路", lab.contains("IslandPoster.post("))
        assertTrue("抓 extras 必须走 RootShell", lab.contains("RootShell.run("))
        assertTrue("抓取失败必须能说清原因", lab.contains("RootShell.lastError"))
        assertTrue("媒体实验必须有真实 MediaSession 播放态", lab.contains("MediaSession(") && lab.contains("PlaybackState.STATE_PLAYING"))
        assertTrue("官方实况实验必须挡住低版本", lab.contains("Build.VERSION.SDK_INT < 36"))
        // v0.13.5：真机 dumpsys 证明同包多条会被 AUTOGROUP 打成 SILENT|GROUP_SUMMARY，
        // SILENT 通知一律不参与胶囊渲染。所以每条实验都必须先清场，清场必须发生在 notify 之前。
        val clearAt = lab.indexOf("private fun clearLab(")
        assertTrue("必须有清场函数", clearAt > 0)
        listOf(
            "postStandard" to "notify(",
            "postFocus" to "IslandPoster.post(",
            "postMedia" to "notify(",
            "postGrouped" to "notify("
        ).forEach { (fn, send) ->
            val body = lab.substring(lab.indexOf("fun $fn(")).substringBefore("\n    fun ")
            assertTrue("$fn 必须先 clearLab 再发通知", body.contains("clearLab(app)"))
            assertTrue("$fn 清场必须排在投递之前", body.indexOf("clearLab(app)") < body.indexOf(send))
        }
        assertTrue("媒体实验必须给 metadata，缺了会被判「不是播放类」", lab.contains("MediaMetadata.Builder()"))
        assertTrue("媒体实验必须置媒体按键 flag", lab.contains("FLAG_HANDLES_MEDIA_BUTTONS"))

        // v0.13.5 事故：grep -c 数到 0 时退出码是 1，被当成失败，整段取证中断，
        // 于是连着两轮都只拿到「抓取失败：exit=1 0」，A/B/C 一个值都没看到。
        assertTrue("取证必须容忍 grep 的退出码 1（0 条本身就是情报）", lab.contains("allowNonZero = true"))
        // 只断言「文件里出现过 allowNonZero」不够：注入验证发现，删掉 A 段那一处时，
        // 自动取证那行还留着，守卫照样绿。必须把**所有** grep -c 计数命令逐条钉住。
        val countLines = lab.lines().filter { it.contains("grep -c 'miui.focus.param'") }
        assertTrue("必须有 A 段计数命令", countLines.isNotEmpty())
        countLines.forEach { line ->
            assertTrue("每条 grep -c 计数命令都必须带 allowNonZero = true：$line", line.contains("allowNonZero = true"))
        }
        val dump = lab.substring(lab.indexOf("fun dumpExtras("))
        assertTrue("取证不许中途 return 放弃", !dump.substringBefore("\n    }").contains("?: return"))

        // v0.13.6：真机发现媒体通知只在 App 退到后台才上岛（前台被系统刻意压制）。
        assertTrue("必须有「媒体·退后台」实验", lab.contains("fun postMediaRetreat("))
        assertTrue("退后台必须真的 moveTaskToBack", lab.contains("moveTaskToBack(true)"))
        // v0.13.7：dump 证明 focusType=PARAMS（参数被解析）却没渲染，缺的是素材。
        // 必须有一条补全字段 + 图片包的对照实验，且图片值必须是 Icon（Bitmap 塞进 Bundle 系统读不出来）。
        assertTrue("必须有补全版焦点实验", lab.contains("fun postFocusFull("))
        assertTrue("补全版必须塞 miui.focus.pics", lab.contains("miui.focus.pics"))
        assertTrue("图片包值必须是 Icon", lab.contains("Icon.createWithBitmap("))
        // v0.13.8：媒体已证明「本 App 前台时 SystemUI 不给岛」。焦点必须同样能退后台再测，
        // 否则永远在「自己脸上弹自己的岛」这个不可能成立的场景里打转。
        assertTrue("焦点也必须能退后台再测", lab.contains("fun postFocusFullRetreat("))
    }

    @Test
    fun `灵动复刻必须挂齐三层且不许污染生产`() {
        // v0.13.11：逆向灵动蓝盒 1.7.1 的 MiuiGlowTester 后发现，它比我们多挂了三层：
        // ① notification.superx.* 新协议开关；② island_data 包；③ Android 16 官方提升通道。
        // 这三层任缺一层系统就不给岛，所以每层都得有守卫锚点。
        val superx = src("util/island/SuperxIsland.kt")

        // ① 新协议开关：template=7 / islandNotify=1 / showNotify=1 / operation=1 / legacy=true
        assertTrue("必须挂 template", superx.contains("notification.superx.template"))
        assertTrue("template 必须取 7（灵动蓝盒的值）", superx.contains("putInt(KEY_TEMPLATE, 7)"))
        assertTrue("必须挂 islandNotify", superx.contains("notification.superx.islandNotify"))
        assertTrue("必须挂 showNotify", superx.contains("notification.superx.showNotify"))
        assertTrue("必须挂 operation", superx.contains("notification.superx.operation"))
        assertTrue("必须挂 legacy 兼容位", superx.contains("notification.superx.legacy"))

        // ② island_data 包：左图标 + baseInfos（岛上正文从这里读，不是只从 JSON 读）
        assertTrue("必须塞 island_data 包", superx.contains("\"island_data\""))
        assertTrue("必须有左图标槽", superx.contains("island.superx.leftInfo.icon"))
        assertTrue("必须有 baseInfos 正文", superx.contains("notification.superx.baseInfos.content"))
        assertTrue("baseInfos 图标值必须是 Icon", superx.contains("putParcelable(KEY_BASE_ICON, icon)"))

        // ③ Android 16 官方提升：extras 布尔 + 反射两个 Builder 方法 + 权限常量
        assertTrue("必须挂官方向导布尔", superx.contains("android.requestPromotedOngoing"))
        assertTrue("必须反射 setRequestPromotedOngoing", superx.contains("setRequestPromotedOngoing"))
        assertTrue("必须反射 setShortCriticalText", superx.contains("setShortCriticalText"))
        assertTrue("必须有短文案键", superx.contains("android.shortCriticalText"))
        assertTrue(
            "必须有提升通知权限常量",
            superx.contains("android.permission.POST_PROMOTED_NOTIFICATIONS")
        )
        assertTrue("反射只能在 SDK>=36 时做", superx.contains("Build.VERSION.SDK_INT >= 36"))

        // 旧协议仍要保留：三层同时挂才有对照意义
        assertTrue("必须保留 miui.focus.param", superx.contains("miui.focus.param"))
        assertTrue("必须保留 miui.focus.pics", superx.contains("miui.focus.pics"))
        assertTrue("图片槽位名要对齐 ticker/big_icon/...", superx.contains("\"big_icon\""))
        assertTrue("flags 必须带灵动蓝盒那个岛位", superx.contains("FLAG_SUPERX = 0x00040000"))

        // 实验台必须能一键复刻，并报出「到底挂上了几条键」
        val lab = src("util/island/IslandLab.kt")
        assertTrue("实验台必须有灵动复刻", lab.contains("fun postSuperx("))
        assertTrue("灵动复刻必须用独立 id 4397", lab.contains("ID_SUPERX = 4397"))
        assertTrue("实验台必须能申请提升通知", lab.contains("fun requestPromoted("))
        assertTrue("必须自检键数", lab.contains("countSuperxKeys"))

        // v0.13.13：真机确认 superx 能上岛，生产已切过来；媒体通道降级为「回滚保留」
        assertTrue("收支卡片必须走 superx", src("util/BudgetIsland.kt").contains("SuperxIsland.post("))
        assertTrue("待确认卡片必须走 superx", src("util/CaptureIsland.kt").contains("SuperxIsland.post("))
        assertTrue(
            "生产不许再借媒体岛",
            !src("util/BudgetIsland.kt").contains("MediaIsland.post(") &&
                !src("util/CaptureIsland.kt").contains("MediaIsland.post(")
        )
    }

    @Test
    fun `前台服务探针必须真进前台且十二秒自停`() {
        // v0.13.12：用户反馈「通知形状变了但没上岛」。剩下的架构差异只剩一个——
        // 灵动蓝盒那条卡片是**常驻前台服务**的通知，我们的通知一直是进程里 notify 一下。
        // 这条实验必须做成真正的前台服务通知，且不许常驻。
        val svc = src("service/IslandProbeService.kt")
        assertTrue("必须是前台服务", svc.contains(": Service()"))
        assertTrue("必须 startForeground 且带类型", svc.contains("startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)"))
        assertTrue("必须在 5 秒内进前台（onStartCommand 里直接调）", svc.contains("override fun onStartCommand"))
        assertTrue("必须限时自停", svc.contains("stopForeground(STOP_FOREGROUND_REMOVE)") && svc.contains("stopSelf()"))
        assertTrue("12 秒上限", svc.contains("HOLD_MS = 12_000L"))
        assertTrue("必须用 superx 的同一套 extras", svc.contains("SuperxIsland.build("))

        val mf = manifest()
        assertTrue("清单里必须声明前台服务类型", mf.contains("IslandProbeService") && mf.contains("foregroundServiceType=\"dataSync\""))

        // 媒体+superx 叠加：只在实验台，不许动生产投递层
        val lab = src("util/island/IslandLab.kt")
        assertTrue("必须能启动前台服务探针", lab.contains("fun postSuperxService("))
        assertTrue("必须有媒体叠加实验", lab.contains("fun postMediaSuperx("))
        assertTrue("叠加必须走 SuperxIsland.decorate", lab.contains("SuperxIsland.decorate("))
        assertTrue("清场必须把服务也停掉", lab.contains("IslandProbeService.stop("))
        assertTrue(
            "媒体叠加不许进生产",
            !src("util/island/MediaIsland.kt").contains("decorate(")
        )
    }
}
