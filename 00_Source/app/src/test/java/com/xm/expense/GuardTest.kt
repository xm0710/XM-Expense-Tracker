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

    // ---------------- 通知上岛 ----------------

    @Test
    fun `待核对通知必须统一聚合，收支回执只发普通通知`() {
        val pending = src("util/PendingCaptureNotifier.kt")
        assertTrue("待确认即时提醒必须走统一通知器", pending.contains("fun notifyCaptured("))
        assertTrue("每日核对必须更新同一条待办通知", pending.contains("fun notifyDaily("))
        assertTrue("处理后必须能同步更新或撤卡", pending.contains("fun syncAfterDataChange("))
        assertTrue("通知必须提供忽略操作", pending.contains("ACTION_IGNORE"))

        assertTrue(
            "CaptureNotify 只能做薄入口，不能再维护第二套通知",
            src("util/CaptureNotify.kt").contains("PendingCaptureNotifier.notifyCaptured")
        )
        assertTrue(
            "CheckReminder 只能负责闹钟和待办查询，展示交给统一通知器",
            src("util/CheckReminder.kt").contains("PendingCaptureNotifier.notifyDaily")
        )

        val transaction = src("util/TransactionNotify.kt")
        assertTrue("收支系统通知必须直接使用标准 NotificationManager", transaction.contains("nm.notify(NOTIFY_ID, n)"))
        assertFalse("主路径不许再调用私有岛投递口", transaction.contains("PromotedIsland"))

        listOf(
            "util/PendingCaptureNotifier.kt",
            "util/CaptureNotify.kt",
            "util/CheckReminder.kt",
            "util/TransactionNotify.kt",
            "ui/AppState.kt"
        ).forEach { path ->
            val body = src(path)
            assertFalse("$path 主链路不许掐小米服务框架网络", body.contains("XmsfGate"))
            assertFalse("$path 主链路不许启动专用岛前台服务", body.contains("IslandPostService"))
        }
    }

    @Test
    fun `新方案不再申请提升通知权限或展示岛自检入口`() {
        assertFalse(
            "未取得小米正式权益前不声明 Android 提升通知权限",
            manifest().contains("android.permission.POST_PROMOTED_NOTIFICATIONS")
        )
        assertFalse(
            "不再为私有岛方案声明 specialUse 前台服务",
            manifest().contains("IslandPostService") ||
                manifest().contains("FOREGROUND_SERVICE_SPECIAL_USE")
        )
        val panel = src("ui/NotifyPanel.kt")
        assertFalse("设置页不再提供依赖掐网的岛自检", panel.contains("岛自检"))
        assertFalse("设置页不再申请私有提升通知权限", panel.contains("PERMISSION_PROMOTED"))
        assertTrue("设置页必须说明系统焦点/超级岛能力取决于官方权益", panel.contains("小米焦点通知或超级岛"))
        assertTrue("必须提供普通通知测试入口，替代旧岛自检", panel.contains("发一条通知测试"))

        val notifier = src("util/PendingCaptureNotifier.kt")
        assertTrue("测试通知必须独立发送方法", notifier.contains("fun notifyTest("))
        assertTrue("测试通知不能覆盖真实待核对卡片", notifier.contains("TEST_NOTIFY_ID"))
        assertTrue("AppState 必须把测试入口接到通知器", src("ui/AppState.kt").contains("testCaptureNotification()"))
    }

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

        assertTrue(
            "版本号必须形如 1.23 / 0.33.0 / 0.33.0-beta1",
            Regex("""^\d+\.\d+(?:\.\d+)?(?:-[0-9A-Za-z.-]+)?$""").matches(name)
        )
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
    fun `提醒时刻有默认值且重启后要能自己恢复`() {
        // v0.15 起每日提醒没有独立开关，只剩「几点」；默认值必须在，否则没设过时排不出闹钟。
        val prefs = src("data/Prefs.kt")
        assertTrue(
            "提醒小时必须有默认值（21 点）",
            prefs.contains("getInt(\"remind_hour\", 21)")
        )
        assertTrue(
            "提醒分钟必须有默认值（30 分）",
            prefs.contains("getInt(\"remind_minute\", 30)")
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

    // ---------------- v0.7：双档位 / 批量修改 / 小组件（v0.10 起守卫改为底线模型） ----------------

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
    fun `DB_VERSION 13 必须有对应的升级分支`() {
        val db = src("data/Database.kt")
        assertTrue("版本号必须是 35", db.contains("const val DB_VERSION = 35"))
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
        assertTrue(
            "缺 oldVersion < 12 分支，老用户升上来关于页还停在 v0.9.1 的旧公告列表",
            db.contains("if (oldVersion < 12) addV12(db)")
        )
        assertTrue(
            "缺 oldVersion < 13 分支，老用户升上来收不到 v0.18 的岛排版公告",
            db.contains("if (oldVersion < 13) addV13(db)")
        )
        assertTrue(
            "缺 oldVersion < 14 分支，老用户升上来收不到 v0.19 的岛图标公告",
            db.contains("if (oldVersion < 14) addV14(db)")
        )
        assertTrue(
            "缺 oldVersion < 15 分支，老用户升上来收不到 v0.20 的岛参数结构公告",
            db.contains("if (oldVersion < 15) addV15(db)")
        )
        assertTrue(
            "缺 oldVersion < 16 分支，老用户升上来收不到 v0.21 的「去大图 + 点击跳转」公告",
            db.contains("if (oldVersion < 16) addV16(db)")
        )
        assertTrue(
            "缺 oldVersion < 17 分支，老用户升上来收不到 v0.22 的小图标公告",
            db.contains("if (oldVersion < 17) addV17(db)")
        )
        assertTrue(
            "缺 oldVersion < 18 分支，老用户升上来收不到 v0.23 的掐网公告",
            db.contains("if (oldVersion < 18) addV18(db)")
        )
        assertTrue(
            "缺 oldVersion < 19 分支，老用户升上来收不到 v0.24 的提升通知公告",
            db.contains("if (oldVersion < 19) addV19(db)")
        )
        assertTrue(
            "缺 oldVersion < 20 分支，老用户升上来收不到 v0.25 的提升通知修正",
            db.contains("if (oldVersion < 20) addV20(db)")
        )
        assertTrue(
            "缺 oldVersion < 21 分支，老用户升上来收不到 v0.26 的前台服务公告",
            db.contains("if (oldVersion < 21) addV21(db)")
        )
        assertTrue(
            "缺 oldVersion < 22 分支，老用户升上来收不到 v0.27 的主题公告",
            db.contains("if (oldVersion < 22) addV22(db)")
        )
        assertTrue(
            "缺 oldVersion < 23 分支，老用户升上来收不到 v0.28 的小组件与自动记账公告",
            db.contains("if (oldVersion < 23) addV23(db)")
        )
        assertTrue(
            "缺 oldVersion < 24 分支，老用户升上来收不到 v0.28.1 的「只读详情页」公告",
            db.contains("if (oldVersion < 24) addV24(db)")
        )
        assertTrue(
            "缺 oldVersion < 25 分支，老用户升上来收不到 v0.28.2 的「无障碍事件类型」公告",
            db.contains("if (oldVersion < 25) addV25(db)")
        )
        assertTrue(
            "缺 oldVersion < 26 分支，老用户升上来 captures 补不齐五列与唯一索引",
            db.contains("if (oldVersion < 26) addV26(db)")
        )
        assertTrue(
            "缺 oldVersion < 27 分支，老用户升上来没有页面指纹列",
            db.contains("if (oldVersion < 27) addV27(db)")
        )
        assertTrue(
            "缺 oldVersion < 28 分支，老用户升上来收不到 v0.29.2 的岛时长公告",
            db.contains("if (oldVersion < 28) addV28(db)")
        )
        assertTrue(
            "缺 oldVersion < 29 分支，老用户升上来收不到 v0.29.3 的退款口径公告",
            db.contains("if (oldVersion < 29) addV29(db)")
        )
        assertTrue(
            "缺 oldVersion < 30 分支，老用户升上来没有「本期吃饭天数」这一列",
            db.contains("if (oldVersion < 30) addV30(db)")
        )
        assertTrue(
            "缺 oldVersion < 31 分支，老用户升上来收不到 v0.29.5 的「手填单价已生效」公告",
            db.contains("if (oldVersion < 31) addV31(db)")
        )
        assertTrue(
            "缺 oldVersion < 32 分支，老用户升上来单号索引没收紧、存量重复也不会合并",
            db.contains("if (oldVersion < 32) addV32(db)")
        )
        assertTrue(
            "缺 oldVersion < 33 分支，老用户升上来手填天数不会倒数、同一页的存量重复也不会合并",
            db.contains("if (oldVersion < 33) addV33(db)")
        )
        assertTrue(
            "缺 oldVersion < 34 分支，老用户升上来收不到 v0.32 的余额口径公告、帮助也不更新",
            db.contains("if (oldVersion < 34) addV34(db)")
        )
        assertTrue(
            "缺 oldVersion < 35 分支，老用户升上来收不到 v0.33 beta 的通知调整公告",
            db.contains("if (oldVersion < 35) addV35(db)")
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
    fun `通知提醒总开关必须默认开且有旧键迁移`() {
        // 收支回执是用户主动操作后的即时反馈，默认关开箱就等于没提醒。
        // v0.15 起三类卡片共用一个键 `notify_enabled`；旧键只在迁移时读一次，
        // 老用户关过这个开关的不会被重置回开。
        val prefs = src("data/Prefs.kt")
        assertTrue(
            "通知提醒必须默认开",
            prefs.contains("getBoolean(KEY_NOTIFY, true)")
        )
        assertTrue(
            "必须有新键定义",
            prefs.contains("KEY_NOTIFY = \"notify_enabled\"")
        )
        assertTrue(
            "必须承认旧键并迁移（否则老用户的关闭状态会丢）",
            prefs.contains("KEY_LEGACY_NOTIFY") && prefs.contains("remove(KEY_LEGACY_NOTIFY)")
        )
    }

    @Test
    fun `待核对提醒受总闸和分开关约束，手动记账走应用内提示`() {
        val pending = src("util/PendingCaptureNotifier.kt")
        assertTrue(
            "即时捕获通知必须同时读总闸和待确认开关",
            pending.contains("!prefs.notifyEnabled || !prefs.notifyCapture")
        )

        val reminder = src("util/CheckReminder.kt")
        assertTrue(
            "每日闹钟触发时必须同时读总闸和每日核对开关",
            reminder.contains("!prefs.notifyEnabled || !prefs.notifyCheck")
        )

        val dialogs = src("ui/Dialogs.kt")
        assertTrue("手动记账成功提示必须受原有提示偏好控制", dialogs.contains("state.notifyTransaction"))
        assertTrue("保存成功后必须把文案交给界面轻提示", dialogs.contains("onSaved(savedMessage())"))

        // 分开关的默认值必须是开：升级上来的用户行为不该因为改造而少收提醒。
        val prefs = src("data/Prefs.kt")
        listOf("notifyTransaction", "notifyCapture", "notifyCheck").forEach { key ->
            assertTrue(
                "$key 必须默认开（升级后行为不变）",
                Regex("""var $key: Boolean\s*\n\s*get\(\) = sp\.getBoolean\([^)]*,\s*true\)""")
                    .containsMatchIn(prefs)
            )
        }

        val root = File(moduleRoot, "src/main/java")
        val offenders = root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { body -> body.readText().let { it.contains("remindEnabled") || it.contains("transactionNotifyEnabled") } }
            .map { it.name }
            .toList()
        assertTrue("通知开关又分散了：$offenders", offenders.isEmpty())
    }

    @Test
    fun `通知面板三类必须是开关而不是文字`() {
        // 用户明确要求：三行右侧的「开 / 关」换成开关按钮。
        // 断言「这三行由 SettingSwitch 承担」，而不是断言某一版布局的具体写法。
        val panel = src("ui/NotifyPanel.kt")
        assertTrue("三类行必须用真开关", panel.contains("SettingSwitch("))
        assertFalse("不该再退回「开 / 关」两个字", panel.contains("if (active) \"开\" else \"关\""))
        // 总闸关着时开关要变灰但不清零：分开关存的是用户的选择，不是有效值
        assertTrue("总闸关着时开关必须禁用而不是被改写", panel.contains("if (gateOn) onCheckedChange(next)"))
    }

    @Test
    fun `待核对聚合通知必须与收支通知用不同 id，并清理旧每日提醒 id`() {
        val budgetId = Regex("NOTIFY_ID\\s*=\\s*(\\d+)").find(src("util/TransactionNotify.kt"))?.groupValues?.get(1)
        val pending = src("util/PendingCaptureNotifier.kt")
        val captureId = Regex("const val NOTIFY_ID\\s*=\\s*(\\d+)").find(pending)?.groupValues?.get(1)
        assertTrue("收支提醒的通知 id 必须能读出来", budgetId != null)
        assertTrue("待核对通知 id 必须能读出来", captureId != null)
        assertFalse("收支通知和待核对通知必须分开，否则会互相覆盖", budgetId == captureId)
        assertTrue("必须撤销旧版每日提醒通知", pending.contains("LEGACY_REMINDER_ID = 4202"))
    }

    @Test
    fun `在用提醒必须是标准通知，不塞私有岛协议`() {
        // v0.15.1 的取舍：岛参数是「装饰层」——能不能弹只由 POST_NOTIFICATIONS 决定，
        // 系统不认岛参数时仍必须是一条能弹、点得开的普通通知（v0.12 就栽在「认不出就整条消失」）。
        // 所以三类文件只负责造一条标准通知，投递统一交给 PromotedIsland（见上一条守卫）。
        for (file in listOf("util/TransactionNotify.kt", "util/PendingCaptureNotifier.kt")) {
            val body = src(file)
            assertTrue("$file 必须使用 AndroidX 标准通知 Builder", body.contains("NotificationCompat.Builder("))
            // 小图标必须是**应用图标位图**本身：v0.22.0 之前给的是单色剪影 ic_notify，
            // 系统按剪影画，左区就成了染色圆里的三条白杠——用户的原话是「我要的是 app 的图标」
            assertTrue("$file 必须设置通知小图标", body.contains("setSmallIcon("))
            assertFalse("$file 不许借媒体样式换岛皮肤（皮肤该由岛协议决定）", body.contains("MediaStyle"))
            assertFalse("$file 不许自己 setOngoing（收回由投递口统一计时）", body.contains("setOngoing("))
            assertFalse(
                "$file 不许自己往 extras 里塞协议字段（只许经 PromotedIsland）",
                body.contains("notification.superx") || body.contains("miui.focus") || body.contains("island_data")
            )
        }

        val pending = src("util/PendingCaptureNotifier.kt")
        assertTrue("待核对通知必须能点回待核对页", pending.contains("putExtra(CheckReminder.EXTRA_OPEN_CAPTURES, true)"))
        assertTrue("待核对通知必须提供忽略操作", pending.contains("addAction("))
        assertTrue("忽略操作必须接到 BroadcastReceiver", pending.contains("CaptureActionReceiver::class.java"))

        assertFalse(
            "单色剪影资源 ic_notify 已随 v0.22.0 删除（小图标直接用应用图标位图），不许复活",
            File(moduleRoot, "src/main/res/drawable/ic_notify.xml").exists()
        )
    }

    @Test
    fun `岛内图标必须是应用图标位图`() {
        // v0.19.0 的结论（反汇编参考 App 得到，纠正 v0.16.5 的错误）：
        // 参考 App 六个 `miui.focus.pics` 槽位 + 左区图标 + 基准图标，全是同一张
        // `Icon.createWithBitmap` 的应用图标位图，长边压到 96px；一个资源 Icon 都没给。
        // 我们之前给资源 Icon（`Icon.createWithResource`），系统当剪影处理，
        // 左区就退成「小图标染色 + 圆底」——用户从 v0.16.3 追到 v0.18 的那个圆。
        val provider = src("util/island/PromotedIsland.kt")
        assertTrue(
            "岛内图标必须走 Icon.createWithBitmap（资源 Icon 会被当剪影）",
            provider.contains("Icon.createWithBitmap(it)")
        )
        assertTrue("位图必须来自应用图标", provider.contains("getApplicationIcon"))
        assertTrue("位图长边上限必须是 96px", provider.contains("ICON_MAX_PX = 96"))

        // 六个槽位必须是同一个 icon 变量：分槽给不同图是 v0.16 那套错误分工
        listOf(
            "putParcelable(SLOT_TICKER, icon)",
            "putParcelable(SLOT_BIG_ICON, icon)",
            "putParcelable(SLOT_SMALL_ICON, icon)",
            "putParcelable(SLOT_EXPAND_ICON, icon)",
            "putParcelable(SLOT_GLOBAL_LIGHT, icon)",
            "putParcelable(SLOT_GLOBAL_DARK, icon)"
        ).forEach { assertTrue("缺槽位赋值：$it", provider.contains(it)) }
        assertFalse("不许再出现单色剪影那套分工", provider.contains("monoIcon"))

        // 三类通知：不许挂大图（岛卡片右侧那块图就是它，用户要右边空着），也不许染色
        for (file in listOf("util/TransactionNotify.kt", "util/CheckReminder.kt", "util/CaptureNotify.kt")) {
            val body = src(file)
            assertFalse(
                "$file 不许再 setLargeIcon：岛卡片右侧那块大图就是它画出来的",
                body.contains("setLargeIcon(")
            )
            assertFalse(
                "$file 不许给通知设 color：那个圆底是系统给资源 Icon 画的，位图图标没有可染的底",
                body.contains("setColor(")
            )
        }
    }

    @Test
    fun `卡片不许挂大图且必须能点回应用`() {
        // 用户两条明确要求：
        // ① 图标在左边、右边不该有东西 → 通知不许 setLargeIcon；
        // ② 展开后点岛卡片要跳回 App → 通知必须带 contentIntent，自检卡也不例外。
        val provider = src("util/island/PromotedIsland.kt")
        assertFalse("投递层不许再提供大图", provider.contains("fun largeIcon("))
        val sample = provider.substring(provider.indexOf("internal fun sampleNotification("))
            .substringBefore("/**")
        assertTrue("自检卡必须带点击意图", sample.contains("setContentIntent("))
        assertTrue("自检卡必须真的指向本应用", sample.contains("openApp("))
        for (file in listOf("util/TransactionNotify.kt", "util/PendingCaptureNotifier.kt")) {
            assertTrue("$file 必须给通知挂点击意图", src(file).contains("setContentIntent("))
        }
    }

    @Test
    fun `通知小图标必须是应用图标位图而不是剪影资源`() {
        // v0.22.0：用户明确「我要的是 app 的图标」。
        // 之前给单色剪影 ic_notify，系统按剪影画 → 左区成了染色圆里的三条白杠。
        val launcher = File(moduleRoot, "src/main/res/drawable/ic_launcher.xml").readText()
        listOf("M22,30h64v12h-64z", "M22,48h64v12h-64z", "M22,66h40v12h-40z").forEach {
            assertTrue("桌面图标缺 $it", launcher.contains(it))
        }

        val provider = src("util/island/PromotedIsland.kt")
        assertTrue(
            "投递层必须把应用图标做成位图 Icon（Icon.createWithBitmap）",
            provider.contains("Icon.createWithBitmap(")
        )
        val sample = provider.substring(provider.indexOf("internal fun sampleNotification("))
            .substringBefore("/**")
        assertTrue("自检卡小图标必须走应用图标位图", sample.contains("setSmallIcon(notifyIcon("))
        assertFalse("单色剪影资源 ic_notify 已删除，不许复活", File(moduleRoot, "src/main/res/drawable/ic_notify.xml").exists())
        assertFalse(
            "单色剪影资源已随 v0.19 的位图方案删除，不许复活",
            File(moduleRoot, "src/main/res/drawable/ic_island_mono.xml").exists()
        )
    }

    @Test
    fun `主链路不再依赖提升通知前台服务和掐网闸门`() {
        val manifest = manifest()
        assertFalse("不再声明岛代发 specialUse 服务", manifest.contains("IslandPostService"))
        assertFalse("不再申请 specialUse 前台服务权限", manifest.contains("FOREGROUND_SERVICE_SPECIAL_USE"))

        listOf(
            "util/TransactionNotify.kt",
            "util/PendingCaptureNotifier.kt",
            "util/CheckReminder.kt",
            "util/CaptureNotify.kt",
            "ui/AppState.kt",
            "service/CaptureActionReceiver.kt"
        ).forEach { path ->
            val body = src(path)
            assertFalse("$path 不应调用岛前台服务", body.contains("IslandPostService"))
            assertFalse("$path 不应调用掐网闸门", body.contains("XmsfGate"))
        }

        assertTrue(
            "待核对快捷操作接收器必须在清单注册",
            manifest.contains("CaptureActionReceiver")
        )
    }

    @Test
    fun `上岛前必须先断小米服务框架的网`() {
        // v0.23.0：岛是「先鉴权、后渲染」的，个人包没有 APP_ID，鉴权必过不了。
        // 参考 App（灵动蓝盒 1.7.1，dex 里 LC2/h）就是用 Shizuku 跑
        // `cmd connectivity set-package-networking-enabled false com.xiaomi.xmsf`
        // 把鉴权请求憋回去，SystemUI 才肯按本地参数排岛。这一层不许再被「顺手清理」掉。
        val gate = src("util/island/XmsfGate.kt")
        assertTrue(
            "闸门必须断的是小米服务框架",
            gate.contains("com.xiaomi.xmsf")
        )
        assertTrue(
            "闸门必须照参考 App 用 cmd connectivity 关掉该包的网",
            gate.contains("cmd connectivity set-package-networking-enabled false")
        )
        assertTrue(
            "闸门必须先打开 chain3 总闸，否则按包规则不生效",
            gate.contains("cmd connectivity set-chain3-enabled true")
        )
        assertTrue("掐网后必须能恢复", gate.contains("set-package-networking-enabled true"))

        val provider = src("util/island/PromotedIsland.kt")
        assertTrue("投递前必须过闸门", provider.contains("XmsfGate.block()"))
        assertTrue("notify 之后必须恢复网络", provider.contains("XmsfGate.restore()"))
    }

    @Test
    fun `厂商协议字样只许出现在岛投递层里`() {
        // v0.14 把整条协议删了，v0.15.1 只在 util/island/ 里接回一份实现。
        // 这条守卫防两头：一是又被「顺手清理」删掉，二是协议字段散到业务代码里、
        // 下次谁改哪一处都说不清通知为什么不上岛。
        val protocol = listOf(
            "miui.focus", "notification.superx", "island_data",
            "FLAG_SUPERX", "MediaIsland", "XmsfGate", "IslandProbe"
        )
        val root = File(moduleRoot, "src/main/java")
        val offenders = mutableListOf<String>()
        root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { !it.path.replace('\\', '/').contains("/util/island/") }
            .forEach { f ->
                val body = f.readText()
                protocol.forEach { word ->
                    if (body.contains(word)) offenders += "${f.name}: $word"
                }
            }
        assertTrue("这些文件绕过投递层直写了协议字段：$offenders", offenders.isEmpty())
    }

    @Test
    fun `通知渠道必须是中性名且旧渠道被清掉`() {
        // v0.15：渠道 id 从旧链路名改成 xm_transaction，旧渠道在 ensureChannel 里删掉；
        // 否则系统设置里会留下一条用户看不懂、又关不掉的空渠道。
        val notify = src("util/TransactionNotify.kt")
        assertTrue("渠道 id 必须是 xm_transaction", notify.contains("CHANNEL = \"xm_transaction\""))
        assertTrue("旧渠道必须被删除", notify.contains("deleteNotificationChannel(LEGACY_CHANNEL)"))
        val strings = File(moduleRoot, "src/main/res/values/strings.xml").readText()
        assertTrue("收支提醒渠道名必须是「收支提醒」", strings.contains("<string name=\"transaction_channel\">收支提醒</string>"))
        assertFalse("渠道名不许出现私有协议字样", strings.contains("超级岛"))
    }

    @Test
    fun `小组件规格必须是 2x2`() {
        // v0.13.2 产品定的规格：桌面上默认占一个小方块（2×2），不再默认占满一行。
        // v0.16.3：用户要求「宽度和长度都扩一扩，但不改 2×2」——
        // 格子数仍然 2×2（targetCell 是 Android 12+ 唯一看格子数的地方），
        // 变大只能落在 min* 这个箱体基准上（110 → 150dp），别顺手把格子改成 3×3。
        val info = File(moduleRoot, "src/main/res/xml/widget_daily_info.xml").readText()
        assertTrue("必须默认 2 列", info.contains("targetCellWidth=\"2\""))
        assertTrue("必须默认 2 行", info.contains("targetCellHeight=\"2\""))
        assertTrue("箱体宽度要按 2 格上限声明（150dp）", info.contains("minWidth=\"150dp\""))
        assertTrue("箱体高度要按 2 格上限声明（150dp）", info.contains("minHeight=\"150dp\""))
        assertTrue("要能拉回到标准 2 格（110dp）", info.contains("minResizeWidth=\"110dp\""))
        assertTrue("拉大后要能自适应，不能留一块死版", info.contains("resizeMode=\"horizontal|vertical\""))
    }

    @Test
    fun `小组件必须是纸面描边卡且按今日视角排版`() {
        // v0.16 按交接包「方案 A · 今日视角」重做：纸面 + 2dp 墨描边 + 22dp 圆角，
        // 主数字从「余额」换成「今日支出」。守卫断言的是交接包里定死的规格，
        // 而不是某一种实现写法（换实现但规格不变，不该误报）。
        val card = File(moduleRoot, "src/main/res/drawable/widget_card.xml").readText()
        assertTrue("卡片底必须是纸面色（走 @color/widget_paper，深色由 values-night 换）",
            card.contains("@color/widget_paper"))
        assertTrue("必须有墨色描边", card.contains("<stroke") && card.contains("@color/widget_ink"))
        assertTrue("圆角必须 22dp（样机 44px ÷2）", card.contains("android:radius=\"22dp\""))

        // 深色不是另画一套布局，而是同一组色名在 values-night 里覆盖
        val night = File(moduleRoot, "src/main/res/values-night/colors.xml")
        assertTrue("必须提供深色覆盖", night.exists())
        assertTrue("深色纸面必须变暗", night.readText().contains("<color name=\"widget_paper\">#1D1C19</color>"))

        val layout = File(moduleRoot, "src/main/res/layout/widget_daily.xml").readText()
        assertTrue("必须有主数字", layout.contains("@+id/widget_hero"))
        // v0.27：进度条从 ProgressBar 换成 ImageView——ProgressBar 的填充色在
        // RemoteViews 里换不了（setProgressTintList 吃 ColorStateList，传不进去），
        // 主题化必须自己画位图。断言的是「能按主题着色」，不是某一种控件。
        assertTrue("必须有账期进度条", layout.contains("@+id/widget_bar"))
        assertTrue("主数字要能自适应长度", layout.contains("autoSizeTextType=\"uniform\""))
        assertTrue("必须有待还警示行", layout.contains("@+id/widget_alert"))
        assertTrue("必须有记一笔按钮", layout.contains("@+id/widget_plus"))

        val provider = src("ui/widget/DailyWidgetProvider.kt")
        assertTrue("必须真的画进度", provider.contains("barBitmap("))
        assertTrue("无账期也要给 0 进度，不能留着上一次的值", provider.contains("barBitmap(0, trackColor, inkColor)"))
        assertTrue("待还 0 要整行隐藏，不许显示「待还 ¥0.00」", provider.contains("widget_alert, View.GONE"))
        assertTrue("整卡要能打开 App", provider.contains("widget_root"))
        assertTrue("「+」要能直达记一笔", provider.contains("EXTRA_OPEN_ADD"))
        assertTrue("待还行走账本页", provider.contains("EXTRA_OPEN_LEDGER"))
    }

    @Test
    fun `小组件高度不够时必须降级而不是截断`() {
        // v0.16 的真实反馈：小米 4×7 桌面 2×2 只有约 150dp 高，
        // 按样机 1:1 落会把待还那行顶出卡片。约定：读宿主给的实际高度，
        // 偏矮时收起次要行；尺寸变化要立刻重画，不能等下一次刷新。
        // v0.28 起收起的是「本期 / 结余」行——「已过 N/N 天」是账期进度唯一线索，必须一直在。
        val provider = src("ui/widget/DailyWidgetProvider.kt")
        assertTrue("必须读宿主给的实际高度", provider.contains("OPTION_APPWIDGET_MIN_HEIGHT"))
        assertTrue("必须有矮版分支", provider.contains("compact"))
        assertTrue(
            "矮版必须收起本期/结余行",
            provider.contains("R.id.widget_secrow, if (compact) View.GONE else View.VISIBLE")
        )
        assertTrue(
            "矮版不许再把说明行（已过天数）收掉",
            !provider.contains("widget_capline, if (compact) View.GONE")
        )
        assertTrue("尺寸变化要立刻重画", provider.contains("onAppWidgetOptionsChanged"))
        val layout = File(moduleRoot, "src/main/res/layout/widget_daily.xml").readText()
        assertTrue("说明行必须能单独收起（要有 id）", layout.contains("@+id/widget_capline"))
        assertTrue("本期/结余行必须能单独收起（要有 id）", layout.contains("@+id/widget_secrow"))
    }

    @Test
    fun `小组件日期必须每天自己翻篇`() {
        // 组件不靠系统轮询（updatePeriodMillis = 0）：自己排 00:05 的闹钟，
        // 到点重画并把下一次排上；开机/覆盖安装也要能恢复，否则日期会停在重启那天。
        val provider = src("ui/widget/DailyWidgetProvider.kt")
        assertTrue("必须自己排每日刷新", provider.contains("fun scheduleDaily("))
        assertTrue("必须用非精确闹钟（不许为它申请精确闹钟权限）", provider.contains("setAndAllowWhileIdle"))
        assertTrue("接收器必须重画并续排", src("ui/widget/WidgetTickReceiver.kt").contains("scheduleDaily(context)"))
        val boot = src("service/BootReceiver.kt")
        assertTrue("重启后要恢复组件闹钟", boot.contains("DailyWidgetProvider.scheduleDaily(context)"))
        assertTrue("组件被移除要撤闹钟", provider.contains("fun cancelDaily("))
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

    // ---------------- v0.17：观感重做（细线 / 五条公告 / 弹窗排版） ----------------

    @Test
    fun `卡片描边必须是一像素细线`() {
        // v0.16 及以前每张卡 2dp 纯黑框、每个按钮再描一圈，设置页一屏十几条同粗细的线，
        // 用户评价「看着难受、一股无名火」。v0.17 把线降到 1dp 淡线，层级交给字号字重。
        // 守卫锁的是「不许回到粗黑框」，不锁具体颜色值——颜色可以再调，粗细不能回去。
        val components = src("ui/Components.kt")
        val card = components.substring(components.indexOf("fun BrutalCard("))
            .substringBefore("typealias")
        assertTrue("卡片必须走 1dp 细线", card.contains("Modifier.border(1.dp"))
        assertFalse("卡片不许再出现 2dp 描边", card.contains("border(2.dp"))
        assertTrue("卡片圆角必须取统一刻度 Radius.cardShape", card.contains("Radius.cardShape"))

        val uiDir = File(moduleRoot, "src/main/java/com/xm/expense/ui")
        val offenders = uiDir.listFiles { f -> f.extension == "kt" }!!.filter { f ->
            f.readText().contains(".border(2.dp, Palette.Line")
        }.map { it.name }
        assertTrue("还有文件在用 2dp 黑框描卡片：$offenders", offenders.isEmpty())
    }

    @Test
    fun `关于页只列最近五条公告`() {
        // 用户提的两个问题：①公告停在 v0.9.1 断更；②全量倒出来又长又杂。
        // 约定：只列公告类（帮助文档不进这个列表）、按新到旧、最多 5 条。
        val settings = src("ui/SettingsPage.kt")
        assertTrue("标题必须是「近期更新公告」", settings.contains("\"近期更新公告\""))
        assertFalse("不许再叫「历史更新公告」", settings.contains("历史更新公告"))
        assertTrue("必须只取公告类文档", settings.contains("it.kind == DocKind.ANNOUNCEMENT"))
        assertTrue("必须截断到 5 条", settings.contains("take(RECENT_ANNOUNCEMENT_COUNT)"))
        assertTrue("5 这个数必须集中在一处常量", settings.contains("RECENT_ANNOUNCEMENT_COUNT = 5"))
    }

    @Test
    fun `公告必须跟上当前版本号`() {
        // 断更的根因：v0.10 之后每版只发 GitHub Release，库里再没种过新公告，
        // 而且 seedDocuments 只在 DB_VERSION 变化时才跑。这条守卫两头都盯：
        // ① 库里必须有与当前 versionName 对应的公告；② 升级路径必须能跑到种子。
        val gradle = File(moduleRoot, "build.gradle.kts").readText()
        val versionName = Regex("""versionName\s*=\s*"([0-9]+\.[0-9]+)""")
            .find(gradle)?.groupValues?.get(1)
            ?: error("读不到 versionName")
        val db = src("data/Database.kt")
        assertTrue(
            "缺少 v$versionName 的公告种子（发版必须写公告，否则关于页又断更）",
            db.contains("'v$versionName',")
        )
        assertTrue(
            "seedDocuments 必须在升级路径里被调用（DB_VERSION 不动 = 老用户永远看不到新公告）",
            db.contains("private fun addV12(db: SQLiteDatabase)") && db.contains("seedDocuments(db)")
        )
    }

    @Test
    fun `更新弹窗必须渲染 Markdown 而不是原始符号`() {
        // 用户原话：「好多长文本我都看出来是 md 格式了为什么不用 md 阅读器呢」。
        // 项目里早就有 Markdown 渲染器（公告页在用），弹窗却把正文直接塞进 Text。
        val dialogs = src("ui/Dialogs.kt")
        val body = dialogs.substring(dialogs.indexOf("fun UpdatePromptDialog("))
            .substringBefore("/** 账期选择器里用到的辅助")
        assertTrue("发布说明必须走 Markdown 渲染", body.contains("MarkdownText("))
        assertFalse(
            "不许再把 notes 直接丢进 Text",
            Regex("""(?<![A-Za-z])Text\(\s*notes""").containsMatchIn(body)
        )
        val mdPage = src("ui/MarkdownPage.kt")
        assertTrue("MarkdownText 必须复用同一套解析器", mdPage.contains("fun MarkdownText(") && mdPage.contains("Markdown.toAnnotated("))
    }

    // ---------------- v0.18：岛排版；v0.19：图标改位图 ----------------

    @Test
    fun `岛卡片第一行必须是应用名`() {
        // 参考 App 的卡片是「应用名 / 标题：正文」两行。以前第一行是「支出 ¥25.00」，
        // 卡上读不出「谁在说话」。这条守卫锁语义：island 的 title 取 app_name，
        // 正文是「原标题：原文」，而不是把原标题直接当标题用。
        val island = src("util/island/PromotedIsland.kt")
        assertTrue("岛标题必须取应用名", island.contains("R.string.app_name"))
        val body = island.substring(island.indexOf("fun decorate(")).substringBefore("fun post(")
        assertTrue("岛正文必须是「标题：正文」拼起来", body.contains("\$title：\$text"))
        assertFalse(
            "不许再拿业务标题直接当岛标题",
            Regex("""putCharSequence\(KEY_BASE_TITLE,\s*title\)""").containsMatchIn(body)
        )
    }

    @Test
    fun `焦点参数必须是图文岛结构而不是焦点通知结构`() {
        // v0.20.0 的结论：结构写错（islandProperty=1、文字塞左区、缺 iconTextInfo）
        // 时系统不认岛，退回「焦点通知」形态——左区染色圆 + 通知原文 + 右侧大图。
        // 参考 App（D2.n.a，dex 0x0e7884）建的是：islandProperty=2 +
        // imageTextInfoLeft 只放图 / imageTextInfoRight 放文字 + iconTextInfo + picInfo。
        val island = src("util/island/PromotedIsland.kt")
        val body = island.substring(island.indexOf("private fun focusParam("))
            .substringBefore("fun icon(")
        assertTrue("islandProperty 必须是 2", body.contains("put(\"islandProperty\", 2)"))
        assertTrue("必须有 iconTextInfo", body.contains("put(\"iconTextInfo\""))
        assertTrue("必须有 imageTextInfoRight", body.contains("put(\"imageTextInfoRight\""))
        assertTrue("必须给 showSmallIcon", body.contains("put(\"showSmallIcon\", false)"))
        assertTrue("背景图必须给 picDark", body.contains("put(\"picDark\""))
        assertFalse("不许再带 bgInfo（参考 App 没有这个字段）", body.contains("bgInfo"))
        assertFalse("不许再带自造 business 字段", body.contains("\"business\""))
        assertFalse("左区不许再塞 textInfo", body.contains("put(\"subTitle\""))
    }

    @Test
    fun `左区模板恒为一，不许再把它当旋钮`() {
        // v0.18 在真机上试过 1/2/3，三个值一张不差（用户原话「三个都没有变化」）。
        // v0.19 反汇编参考 App 得到答案：它本来就是 1，真正的差别在图标类型上。
        // 所以这里锁两件事：① 生产值只能是 1；② 别再把「模板候选」做回设置页。
        val island = src("util/island/PromotedIsland.kt")
        assertTrue("左区模板必须与参考 App 一致（1）", island.contains("DEFAULT_LEFT_TEMPLATE = 1"))
        assertFalse("模板候选已证伪，不许留在投递层", island.contains("TEMPLATE_CANDIDATES"))
        val panel = src("ui/NotifyPanel.kt")
        assertFalse("设置页不许再有模板按钮", panel.contains("TEMPLATE_CANDIDATES"))
        assertFalse("设置页不许再调模板自检", panel.contains("islandSelfTestTemplate("))
        val state = src("ui/AppState.kt")
        assertFalse("AppState 不许留模板自检入口", state.contains("islandSelfTestTemplate("))
    }

    // ---------------- v0.27：主题（APP / 小部件分开选） ----------------

    @Test
    fun `主题切换必须是真的换色，而不是只改一个名字`() {
        // 最容易做假的地方是「选项能点、点了存进偏好、界面一点不变」。
        // 这条守卫锁的是链路：Palette 读 ThemeState，ThemeState 由设置页写。
        val theme = src("ui/Theme.kt")
        assertTrue(
            "Palette 必须是从 ThemeState 派生的只读视图，写死常量就换不了主题",
            theme.contains("private val t: Tone get() = ThemeState.app.tone")
        )
        assertTrue(
            "Palette.Paper 必须是 getter",
            theme.contains("val Paper: Color get() = t.paper")
        )
        assertTrue(
            "深色主题必须走 darkColorScheme，否则输入框与弹窗按浅色算，深色下糊成一片",
            theme.contains("darkColorScheme(")
        )
        val spec = src("ui/Themes.kt")
        assertTrue("APP 主题必须是枚举", spec.contains("enum class AppTheme("))
        assertTrue("小部件主题必须是独立的一套", spec.contains("enum class WidgetTheme("))
        assertTrue(
            "主题 id 必须存字符串：存序号会在中间插新主题时整体错位",
            spec.contains("val id: String")
        )
        assertTrue("未知 id 必须兜底回默认，不能白屏", spec.contains("?: PAPER"))
    }

    @Test
    fun `设置页必须有主题栏目且 APP 与小部件分开选`() {
        val settings = src("ui/SettingsPage.kt")
        assertTrue("设置页必须挂主题面板", settings.contains("ThemePanel(state = state"))
        val panel = src("ui/ThemePanel.kt")
        assertTrue("必须能选 APP 主题", panel.contains("AppTheme.entries.forEach"))
        assertTrue("必须能选小部件主题", panel.contains("WidgetTheme.entries.forEach"))
        assertTrue("选 APP 主题要真的落地", panel.contains("state.setAppTheme(theme)"))
        assertTrue("选小部件主题要真的落地", panel.contains("state.setWidgetTheme(theme)"))
        val state = src("ui/AppState.kt")
        assertTrue(
            "启动时必须恢复主题，否则冷启动先闪一帧默认色再跳过去",
            state.contains("ThemeState.restore(prefs.appTheme, prefs.widgetTheme)")
        )
        assertTrue(
            "换小部件主题后必须立刻推桌面，不然点完没有任何变化",
            state.contains("DailyWidgetProvider.refreshAll(appContext)")
        )
        val prefs = src("data/Prefs.kt")
        assertTrue("APP 主题必须落库", prefs.contains("\"app_theme\""))
        assertTrue(
            "小部件主题必须独立落库（和 APP 共用一个键就变成「要么都亮要么都暗」）",
            prefs.contains("\"widget_theme\"")
        )
    }

    @Test
    fun `小组件必须按所选主题换底图与字色`() {
        // RemoteViews 两个坑：换不了 ProgressBar 的填充色，也扛不住 setBackgroundColor
        // （会把 22dp 圆角抹成直角）。所以底色换整张 drawable，进度条改成现画位图。
        val widget = src("ui/widget/DailyWidgetProvider.kt")
        assertTrue("必须读小部件主题", widget.contains("WidgetTheme.of(Prefs(app).widgetTheme)"))
        assertTrue(
            "底板必须换整张 drawable",
            widget.contains("setBackgroundResource")
        )
        assertTrue("必须按主题改字色", widget.contains("setTextColor(it, inkColor)"))
        assertTrue(
            "进度条必须现画位图，RemoteViews 换不了 ProgressBar 的填充色",
            widget.contains("setImageViewBitmap(")
        )
        assertTrue("默认主题仍要跟着系统深色走（走 values-night 的资源色）", widget.contains("R.color.widget_track"))
        val layout = File(moduleRoot, "src/main/res/layout/widget_daily.xml").readText()
        assertFalse(
            "布局里不许再留 ProgressBar（它不接受运行时着色）",
            layout.contains("<ProgressBar")
        )
        listOf("widget_card_ink", "widget_card_mist", "widget_card_ember").forEach { name ->
            assertTrue(
                "缺少 $name.xml，换主题会退回默认底图",
                File(moduleRoot, "src/main/res/drawable/$name.xml").exists()
            )
        }
    }

    // ---------------- v0.28：小组件改版 / 单号幂等 / 详情页直读 ----------------

    @Test
    fun `小组件必须显示自由支配与已过天数，主数字按日均分三档上色`() {
        val widget = src("ui/widget/DailyWidgetProvider.kt")
        assertTrue(
            "主数字必须按分档上色，不能还走主题墨色",
            widget.contains("setTextColor(R.id.widget_hero, app.getColor(data.tierColor()))")
        )
        assertTrue("分档点必须单独可测（40 元宽裕线）", widget.contains("COMFORT_DAILY_CENTS = 4_000L"))
        assertTrue("红档", widget.contains("R.color.widget_tier_red"))
        assertTrue("橙档", widget.contains("R.color.widget_tier_orange"))
        assertTrue("绿档", widget.contains("R.color.widget_tier_green"))
        assertTrue(
            "右侧格子必须改成自由支配（日均改由颜色表达）",
            widget.contains("R.id.widget_daily, Money.formatYuan(data.freeCents)")
        )
        assertTrue(
            "已过天数必须一直渲染（矮版不能连它一起收掉）",
            widget.contains("R.id.widget_elapsed")
        )
        assertTrue(
            "矮版收起的是本期/结余那一行",
            widget.contains("R.id.widget_secrow")
        )
        val layout = File(moduleRoot, "src/main/res/layout/widget_daily.xml").readText()
        assertTrue("布局里必须有 widget_secrow 这个 id", layout.contains("@+id/widget_secrow"))
        assertTrue("自由支配标签要落在布局上", layout.contains("@string/widget_free_label"))
        assertTrue("标签 8.5sp", layout.contains("android:textSize=\"8.5sp\""))
        assertTrue("主数字 26sp", layout.contains("android:textSize=\"26sp\""))
        assertFalse("v0.27 定过：布局里不许复活 ProgressBar", layout.contains("<ProgressBar"))
        val colors = File(moduleRoot, "src/main/res/values/colors.xml").readText()
        listOf("widget_tier_red", "widget_tier_orange", "widget_tier_green").forEach {
            assertTrue("缺少 $it，分档会退回默认墨色", colors.contains("name=\"$it\""))
        }
    }

    @Test
    fun `自动保底必须双口径：保底按账期天数，每日可花按剩余天数`() {
        // 数学上「保底 = 余额 ÷ 剩余天数」会让自由支配恒为 0，这条守的是别再改回去
        val floor = src("domain/FloorBudget.kt")
        assertTrue("自动保底口径必须是到账 ÷ 账期天数", floor.contains("period.incomeCents / totalDays"))
        assertTrue("每日可花必须单独给", floor.contains("val dailyFreeCents"))
        assertTrue(
            "不能把余额除剩余天数当成保底（那等于自由支配恒 0）",
            !floor.contains("balanceCents / daysRemaining")
        )
        val prefs = src("data/Prefs.kt")
        assertTrue(
            "开关默认必须关：升级用户手填的保底不能被悄悄改掉",
            prefs.contains("sp.getBoolean(\"floor_auto\", false)")
        )
        val state = src("ui/AppState.kt")
        assertTrue(
            "快照必须把开关传下去，否则设置改了 App 不算",
            state.contains("FloorBudget.snapshot(it, bills, today, prefs.protectMealFloor, prefs.floorAuto)")
        )
        assertTrue(
            "小组件必须用同一个开关，不然桌面和 App 两套数",
            src("ui/widget/DailyWidgetProvider.kt")
                .contains("FloorBudget.snapshot(cur, bills, today, prefs.protectMealFloor, prefs.floorAuto)")
        )
        val settings = src("ui/SettingsPage.kt")
        assertTrue("设置页必须有自动/手动开关", settings.contains("state.setFloorAutoMode(next)"))
        assertTrue("设置页要展示每日可花", settings.contains("snap.dailyFreeCents"))
    }

    @Test
    fun `自动记账必须靠交易单号幂等，且听内容变化而不是只等窗口切换`() {
        val repo = src("data/Repository.kt")
        assertTrue("单号指纹键必须存在", repo.contains("ORDER_KEY = \"|order|\""))
        assertTrue("跨来源近重复窗口必须存在", repo.contains("NEAR_DUP_WINDOW_MS"))
        assertTrue("必须能按单号批量查重", repo.contains("fun existingOrderNos("))
        assertTrue("必须落库单号，否则重启后判重失效", repo.contains("\"source_order_no\""))
        val parser = src("domain/NotificationParser.kt")
        assertTrue(
            "指纹必须支持单号优先的重载",
            parser.contains("fun fingerprint(") && parser.contains("orderNo")
        )
        val svc = src("service/PaymentAccessibilityService.kt")
        assertTrue(
            "必须覆盖内容变化：详情页是同 Activity 换内容，没有窗口切换事件（v0.29.2 改成不挑类型）",
            !svc.contains("TYPE_WINDOW_CONTENT_CHANGED -> return") &&
                svc.contains("if (NotificationParser.WHITELIST.none { it.packageName == pkg }) return")
        )
        assertTrue("必须有分批补枪，否则一屏内容变化只读一次", svc.contains("SHOT_DELAYS"))
        assertTrue(
            "单号必须进指纹，重复问题才不靠时间窗猜",
            svc.contains("fingerprint = NotificationParser.fingerprint(")
        )
        assertTrue("详情页读到的日期要用上，补录不能全记成今天", svc.contains("orderNo"))
    }

    @Test
    fun `碰一碰这类页面没结果页特征也要能读，但没单号宁可漏`() {
        val parser = src("domain/ScreenCaptureParser.kt")
        assertTrue("碰一下成功必须算强特征", parser.contains("碰一下成功"))
        assertTrue("详情页状态词必须单列", parser.contains("DETAIL_STATUS"))
        assertTrue("单号标签必须认得", parser.contains("ORDER_LABELS"))
        assertTrue(
            "详情页准入必须有「没单号就放弃」这道闸",
            parser.contains("if (orderNo.isBlank()) return null")
        )
        assertTrue("详情页要读支付时间", parser.contains("fun pickDate"))
        assertTrue("商户全称优先", parser.contains("MERCHANT_LABELS"))
    }

    // ---------------- v0.28.1：读详情页，不读通知 ----------------

    @Test
    fun `无障碍读屏可用时，通知只许落占位，不许再抢着当一笔`() {
        // 用户原话：「读取支付详情页啊别老是读取通知」。
        // v0.28.1 的做法是通知直接 return，代价是无障碍没读到时这一笔彻底没了。
        // v0.29.0 改成：通知先落一条 placeholder 占位，详情页到了就地升级——
        // 既不重复，也不漏。
        val listener = src("service/PaymentNotificationListener.kt")
        assertTrue(
            "通知必须标记成占位，否则详情页那条会和它并存成两条",
            listener.contains("placeholder = true")
        )
        assertFalse(
            "通知不能再因为「无障碍已授权」整条跳过——那就是漏账",
            listener.contains("A11yAccess.isGranted(this)) return")
        )
        // 两处标题前缀必须来自同一个常量，否则仓库认不出哪条是读屏来的
        assertTrue(
            "无障碍服务必须用 Capture.TITLE_SCREEN_PREFIX 拼标题",
            src("service/PaymentAccessibilityService.kt").contains("Capture.TITLE_SCREEN_PREFIX")
        )
        assertTrue(
            "Capture 必须能从标题判断来源",
            src("domain/Models.kt").contains("val fromScreen: Boolean")
        )

        val a11yService = src("service/PaymentAccessibilityService.kt")
        assertTrue(
            "通知占位与读屏合并后必须刷新仍在栏上的待核对通知",
            a11yService.contains("PendingCaptureNotifier.syncAfterDataChange")
        )
        val capturePanel = src("ui/CapturePanel.kt")
        assertTrue("设置页必须把无障碍标为主路径", capturePanel.contains("无障碍捕获（主路径）"))
        assertTrue(
            "设置页必须说明通知成功与否都不阻塞读屏",
            capturePanel.contains("无论通知捕获是否成功")
        )
        assertFalse(
            "不许再把无障碍写成只有通知失效时才使用的兜底",
            capturePanel.contains("只在通知捕获失效时用它兜底")
        )
    }

    @Test
    fun `详情页那条必须升级已有的通知记录，而不是被当成重复丢掉`() {
        // 先到的通知已经占了「同金额 + 时间窗」那个坑。如果详情页那条被直接丢弃，
        // 用户就永远只看到「微信支付」+ 弹窗时间。所以要就地升级。
        val repo = src("data/Repository.kt")
        assertTrue("必须有升级入口", repo.contains("private fun upgradeCapture(id: String, c: Capture)"))
        assertTrue(
            "近重复命中时，读屏那条要把更准的信息补进旧行",
            repo.contains("if (order.isEmpty() && c.fromScreen && row.orderNo.isBlank() &&")
        )
        assertTrue(
            "升级要写回商户全称与单号",
            repo.contains("put(\"merchant\", c.merchant)") && repo.contains("put(\"order_no\", c.orderNo)")
        )
        assertTrue(
            "查询要带出标题/单号/状态/指纹，否则分不清通知还是读屏、有没有硬键、是否已经核对过",
            repo.contains("SELECT id, title, order_no, status, page_mark, captured_at FROM captures")
        )
    }

    // ---------------- v0.28.2：无障碍事件类型 / 连发三枪 / 支付宝可读性 ----------------

    @Test
    fun `无障碍配置必须同时订阅内容变化事件，否则代码里监听等于摆设`() {
        // v0.28 的真实事故：代码在 onAccessibilityEvent 里处理 TYPE_WINDOW_CONTENT_CHANGED，
        // 但 payment_accessibility.xml 只订了 typeWindowStateChanged。系统不会投递没订的事件，
        // 结果就是「付完要等十多秒（等用户手动切页）」与「支付宝干脆不识别」。
        val cfg = File(moduleRoot, "src/main/res/xml/payment_accessibility.xml").readText()
        // 断言必须落在**属性本身**上：注释里也写着 typeWindowContentChanged，
        // 只 contains 一个词的话，把属性删掉守卫还是绿的（第一版注入验证就栽在这）。
        assertTrue(
            "必须订阅 typeWindowContentChanged",
            cfg.contains("android:accessibilityEventTypes=\"typeWindowStateChanged|typeWindowContentChanged\"")
        )
        assertFalse(
            "只订换页事件就是 v0.28 那个「等十多秒」的根因",
            cfg.contains("android:accessibilityEventTypes=\"typeWindowStateChanged\"")
        )
        assertTrue(
            "必须带上 flagIncludeNotImportantViews，支付宝不少节点被标成无障碍不重要",
            cfg.contains("flagIncludeNotImportantViews")
        )
        assertTrue("系统侧事件节流不许再是 300ms", cfg.contains("notificationTimeout=\"100\""))
        assertTrue(
            "包名白名单里必须有支付宝与微信",
            cfg.contains("com.eg.android.AlipayGphone") && cfg.contains("com.tencent.mm")
        )
    }

    @Test
    fun `读屏必须是连发固定枪数，不许被内容事件无限续命`() {
        val svc = src("service/PaymentAccessibilityService.kt")
        assertTrue("必须有固定枪数的时间点表", svc.contains("SHOT_DELAYS"))
        assertTrue(
            "读不到才补下一枪",
            svc.contains("if (attempt < SHOT_DELAYS.size) fire(SHOT_DELAYS[attempt])")
        )
        assertTrue(
            "已有枪在排队时，内容事件不许重排（重排就是 v0.28 的十多秒 bug）",
            svc.contains("if (!scheduled) fire(")
        )
        assertTrue(
            "换页要清零重试计数，否则一次看账单后就不再读",
            svc.contains("attempt = 0")
        )
        assertTrue(
            "文字挂在 contentDescription 上时也要读（支付宝自定义 View）",
            svc.contains("node.contentDescription")
        )
    }

    @Test
    fun `金额候选上限抬到 5，列表页改由完成文案数量判定`() {
        val parser = src("domain/ScreenCaptureParser.kt")
        assertTrue("上限必须是 5", parser.contains("const val MAX_AMOUNT_CANDIDATES = 5"))
        assertTrue("必须有列表页的完成文案判据", parser.contains("LIST_MARKER_FLOOR"))
        assertTrue("优惠/余额旁的金额要跳过", parser.contains("NOISE_AMOUNT_WORDS"))
        assertTrue("带金额标签的裸数字也要认", parser.contains("LABEL_AMOUNT"))
    }

    // ---------------- v0.29.0：单号硬键 + 占位升级 + 岛卡到期 ----------------

    @Test
    fun `单号必须是数据库层唯一，不能只靠应用层 if`() {
        // 「查一下没有再插」在通知线程与无障碍线程并行时会双写。
        // v0.30 起唯一键从「包名 + 单号」收紧成「单号」：同一笔在通知与详情页里
        // 可能落到不同包名上（微信 / 银行），按包名分组会各放一条进来。
        val db = src("data/Database.kt")
        val 建索引 = Regex("CREATE UNIQUE INDEX IF NOT EXISTS captures_order_uidx").findAll(db).count()
        assertEquals(
            "建库一次、v26 一次、v32 收紧一次；少一处就有一条安装/升级路径没有硬闸",
            3, 建索引
        )
        assertTrue(
            "全新安装的索引必须是全局单号唯一",
            db.contains("ON captures(order_no) WHERE order_no <> ''")
        )
        assertEquals(
            "「包名 + 单号」的旧索引只允许留在 addV26 那段历史迁移里，随后必须被 v32 换掉",
            1,
            Regex("ON captures\\(package_name, order_no\\)").findAll(db).count()
        )
        assertTrue(
            "仓库必须真的处理唯一索引冲突，而不是让它崩",
            src("data/Repository.kt").contains("SQLiteConstraintException")
        )
    }

    @Test
    fun `一笔只能有一行，占位与详情页必须合并`() {
        val repo = src("data/Repository.kt")
        assertTrue("必须有占位查找", repo.contains("private fun findPlaceholder("))
        assertTrue(
            "占位窗口要够用户「付完先忙别的、过一会儿再看账单」",
            repo.contains("PLACEHOLDER_WINDOW_MS = 30 * 60 * 1000L")
        )
        assertTrue("占位命中后要就地升级，不许再插一行", repo.contains("findPlaceholder(db, c)?.let { id ->"))
        assertTrue("必须有统一的同日同价合并判定", repo.contains("private fun mergeNearby("))
        assertTrue("已入账的账单也要参与去重", repo.contains("FROM bills WHERE source_order_no"))
    }

    @Test
    fun `已核对与已忽略的记录必须参与无单号判重`() {
        // 用户核对完再点开账单详情，是「核对完还重复」的主要场景。
        // 判重查询里必须有一支不看时间、只看「用户已经对这笔下过结论」的行。
        val repo = src("data/Repository.kt")
        assertTrue(
            "要查已核对/已忽略的旧行",
            repo.contains("status IN ('ACCEPTED', 'IGNORED')")
        )
        assertTrue(
            "无单号的重复读数至少要覆盖半小时；90 秒只够两条路径前后脚",
            repo.contains("NEAR_DUP_WINDOW_MS = 30 * 60 * 1000L")
        )
        assertTrue(
            "秒级时刻不同的两张详情页要放行（那是真两笔）",
            repo.contains("PageMark.isTimed(c.pageMark) && PageMark.isTimed(row.pageMark)")
        )
    }

    @Test
    fun `升级必须清理存量重复待核对`() {
        // 只修判重逻辑，用户现有的那一堆重复还在列表里，他会以为没修。
        val db = src("data/Database.kt")
        assertTrue("v32 必须真的跑合并", db.contains("mergeDuplicateCaptures(db)"))
        assertTrue("合并要按时间链成簇，不能把上午下午两笔并一起", db.contains("row.at - prev.at <= 30 * 60 * 1000L"))
        assertTrue(
            "两个不同单号必须断开，那是两笔真消费",
            db.contains("val conflict = bothOrders && prev.order != row.order")
        )
        assertTrue("保留顺序：已核对 > 已忽略 > 待核对", db.contains("\"ACCEPTED\" -> 0"))
    }

    @Test
    fun `超级岛必须给系统侧到期时间，不能只靠我们 cancel`() {
        // 岛卡是 ongoing + promoted，cancel 在部分 HyperOS 版本上被 SystemUI 拒掉，
        // 结果就是「弹出来不退」。setTimeoutAfter 是系统侧到期，进程被杀也照样生效。
        val island = src("util/island/PromotedIsland.kt")
        assertTrue("必须给系统侧到期时间", island.contains("builder.setTimeoutAfter(holdMs(context))"))
        assertTrue("时长必须来自设置项，不许写死", island.contains("islandHoldSec"))
        assertTrue("默认 20 秒是用户认可过的值", src("data/Prefs.kt").contains("DEFAULT_ISLAND_HOLD_SEC = 20"))
    }

    // ---------------- v0.29.2：岛时长可调 + 钱迹式事件口径 ----------------

    @Test
    fun `待核对状态变化后必须同步更新或撤销通知`() {
        val state = src("ui/AppState.kt")
        listOf(
            "acceptCapture",
            "ignoreCapture",
            "deleteCapture"
        ).forEach { method ->
            val start = state.indexOf("fun $method(")
            assertTrue("缺少 $method", start >= 0)
            val body = state.substring(start).substringBefore("\n    fun ")
            assertTrue("$method 后必须同步待核对通知", body.contains("PendingCaptureNotifier.syncAfterDataChange"))
        }

        val clearStart = state.indexOf("fun clearCaptures()")
        val clearBody = state.substring(clearStart).substringBefore("\n    //")
        assertTrue("清空全部待核对后必须直接撤卡", clearBody.contains("PendingCaptureNotifier.cancel"))

        val receiver = src("service/CaptureActionReceiver.kt")
        assertTrue("通知快捷忽略必须落库为 IGNORED", receiver.contains("CaptureStatus.IGNORED"))
        assertTrue("快捷操作后必须刷新聚合通知", receiver.contains("PendingCaptureNotifier.syncAfterDataChange"))

        assertFalse("新设置页不再暴露旧岛停留档位", src("ui/NotifyPanel.kt").contains("超级岛停留"))
    }

    @Test
    fun `读屏必须是事件驱动，不许三枪打空就聋`() {
        // 钱迹（SelectToSpeakService#onAccessibilityEvent）对白名单包的任何事件都排一次读，
        // 它没有「读 N 次就放弃」这种计数器。v0.28.2 的 attempt 只在换页清零，
        // 结果 1.85 秒后页面再渲染也不再读——用户端就是「付完十几秒才冒出来」。
        val svc = src("service/PaymentAccessibilityService.kt")
        assertTrue("每次事件都要重新计数", svc.contains("attempt = 0") && svc.contains("if (!scheduled) fire(SHOT_DELAYS[0])"))
        assertTrue("要按钱迹的口径放开事件类型，只跳滚动与输入", svc.contains("TYPE_VIEW_SCROLLED,"))
        assertTrue("要跳输入事件", svc.contains("TYPE_VIEW_TEXT_CHANGED -> return"))
        assertTrue("不许再按两种事件类型硬挑", !svc.contains("AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {"))
    }

    @Test
    fun `读屏必须用事件源窗口，不许只信 rootInActiveWindow`() {
        // 结果页常挂 WebView/弹层，rootInActiveWindow 可能是聊天窗口或 null（钱迹 `E()` 的做法）。
        val svc = src("service/PaymentAccessibilityService.kt")
        assertTrue("必须有爬根函数", svc.contains("private fun climbToWindowRoot"))
        assertTrue("必须优先用事件源根", svc.contains("lastRoot = runCatching { climbToWindowRoot(e.source) }"))
        assertTrue("读窗口要退回 rootInActiveWindow", svc.contains("val root = lastRoot ?: rootInActiveWindow"))
        assertTrue("爬根要有深度护栏", svc.contains("while (guard++ < 64)"))
    }

    @Test
    fun `读屏落库后必须立刻推待确认卡`() {
        // 支付宝经常不推支付通知；读屏这条路以前只落库不推卡，
        // 于是「付完什么都没弹」被当成「识别慢」。
        val svc = src("service/PaymentAccessibilityService.kt")
        assertTrue("落库成功才推", svc.contains("if (Repo.get(applicationContext).insertCaptureIfNew(capture))"))
        assertTrue("必须调同一个推卡入口", svc.contains("CaptureNotify.notifyCaptured(applicationContext, capture, pending)"))
        assertTrue("推卡要在同一把 IO 线程里，别阻塞读屏主线", svc.contains("io.execute"))
    }

    // ---------------- v0.29.1：借自钱迹的页面指纹闸 ----------------

    @Test
    fun `页面指纹必须认内容，不许只看窗口`() {
        // v0.31（用户原话「每次打开微信最近的一笔订单就要被重新记录一次」）：
        // 旧闸只认 120 秒 / 10 秒窗口内的同一指纹——隔半小时、隔一天再打开微信，
        // 同一页又算新的一笔。现在改成「同内容 = 同一笔」，跨天也认。
        val repo = src("data/Repository.kt")
        val 指纹闸 = repo.indexOf("sameReadingSeen(db, c)")
        val 单号闸 = repo.indexOf("if (orderSeen(db, order)) return false")
        val 占位闸 = repo.indexOf("findPlaceholder(db, c)?.let")
        val 近重复 = repo.indexOf("if (mergeNearby(db, c)) return false")
        assertTrue("指纹闸必须存在", 指纹闸 > 0)
        assertTrue("指纹闸必须排在单号闸之后（单号是硬凭据，先让单号和占位认领）", 指纹闸 > 单号闸)
        assertTrue("指纹闸必须排在占位升级之后（新读到单号要优先升级自己的占位）", 指纹闸 > 占位闸)
        assertTrue("指纹闸必须在近重复之前", 指纹闸 < 近重复)
        assertTrue(
            "必须用 sameReading 判同一页（不看日期、时刻到分钟）",
            repo.contains("PageMark.sameReading(row.mark, c.pageMark)")
        )
        assertFalse("不许再按 captured_at 的窗口期判同一页", repo.contains("windowMsOf("))
    }

    @Test
    fun `页面指纹既有建库路径也有升级路径`() {
        val db = src("data/Database.kt")
        val 建索引 = Regex("CREATE INDEX IF NOT EXISTS captures_mark_idx").findAll(db).count()
        assertEquals(
            "全新安装（createCaptures）与升级（addV27）各要建一次，少一处就有一条路径用不上",
            2, 建索引
        )
        assertTrue("addV27 必须真的加列", db.contains("ALTER TABLE captures ADD COLUMN page_mark"))
        assertTrue("老行不参与这道闸，默认值必须是空串", db.contains("page_mark text DEFAULT '' NOT NULL"))
    }

    @Test
    fun `同一页的重读判定不许再有窗口期，也不许看日期`() {
        val mark = src("domain/PageMark.kt")
        assertTrue(
            "必须有「同一次读数」判定",
            mark.contains("fun sameReading(a: String, b: String): Boolean")
        )
        assertTrue("日期段不参与：读不到日期的页面用的是今天兜底，隔天就变了",
            mark.contains("if (pa.pkg != pb.pkg || pa.kind != pb.kind || pa.amount != pb.amount) return false"))
        assertTrue("时刻只认到分钟：详情页 12:17:03 与会话列表 12:17 是同一时刻",
            mark.contains("pa.time.take(5) == pb.time.take(5)"))
        assertTrue("指纹里必须带来源包，否则跨 App 同价会撞", mark.contains("|\$pkg|"))
        assertFalse("窗口期两档常量必须删掉——留着就又回到「隔半小时又算一笔」", mark.contains("WINDOW_TIMED_MS"))
        assertFalse("不许再留窗口期推导函数", mark.contains("fun windowMsOf("))
    }

    @Test
    fun `不同单号撞同一指纹时必须让位给单号`() {
        // 钱迹没有单号概念，所以它只能一路软判；我们有硬凭据，就不能被软判吞掉真消费。
        val repo = src("data/Repository.kt")
        assertTrue(
            "必须显式处理两个不同单号的冲突",
            repo.contains("val conflict = order.isNotEmpty() && row.orderNo.isNotBlank() && order != row.orderNo")
        )
    }

    @Test
    fun `进程内快速闸只挡同一轮的三枪`() {
        val svc = src("service/PaymentAccessibilityService.kt")
        assertTrue("必须有进程内指纹闸", svc.contains("if (mark == lastMark && nowMark - lastMarkAt < MARK_FRESH_MS)"))
        assertTrue("窗口 2 秒：一轮几枪最远 1.42 秒", svc.contains("const val MARK_FRESH_MS = 2_000L"))
        assertTrue("指纹要写进 Capture", svc.contains("pageMark = mark"))
    }

    // ---------------- v0.29.3：退款口径 ----------------

    @Test
    fun `退款必须冲减支出，不许当支出相加`() {
        // 首页大字、报表、日历全部走 Reports.totals；这里一旦退回成 else 分支，
        // 一笔 100 的消费 + 100 的退款就会显示成 200 的支出。
        val reports = src("domain/Reports.kt")
        assertTrue("退款要减支出", reports.contains("BillType.REFUND -> expense -= b.amountCents"))
        assertTrue("支出要显式分支", reports.contains("BillType.EXPENSE -> expense += b.amountCents"))
        assertTrue("收入只认 INCOME", reports.contains("BillType.INCOME -> income += b.amountCents"))
        // 不允许再出现「不是收入就加进支出」这种一刀切
        assertTrue(
            "退款不能被 else 分支吞掉",
            !reports.contains("if (b.type == BillType.INCOME) income += b.amountCents else expense += b.amountCents")
        )
    }

    @Test
    fun `待核对确认退款时必须落成退款类型`() {
        // 落成收入：收入虚高、支出没冲减；落成支出：同一笔钱记账两次。
        val main = src("ui/MainActivity.kt")
        assertTrue("退款要单独映射", main.contains("CaptureKind.REFUND -> BillType.REFUND"))
        assertTrue("收入照旧", main.contains("CaptureKind.INCOME -> BillType.INCOME"))
        assertTrue(
            "不许再用 if/else 二选一",
            !main.contains("if (c.kind == CaptureKind.INCOME) BillType.INCOME")
        )
    }

    @Test
    fun `余额必须计入到账外收入，首页不能再出现结余为正余额为负`() {
        // v0.32：余额 = 到账 + 到账外收入 − 支出。
        // 只算到账的话，记了兼职/礼金等其他收入后，上方结余为正、下方余额为负。
        val floor = src("domain/FloorBudget.kt")
        assertTrue("生活费分类要与到账对账", floor.contains("const val ALLOWANCE_CATEGORY_ID: String = \"i_allowance\""))
        assertTrue(
            "要算出到账外收入",
            floor.contains("val extraIncome = otherIncome + (allowanceIncome - period.incomeCents).coerceAtLeast(0L)")
        )
        assertTrue("余额必须加上到账外收入", floor.contains("period.incomeCents + extraIncome - spent"))
        assertTrue("必须暴露已计入支出，界面与小部件不能再由余额反推", floor.contains("val spentCents: Long"))
        val home = src("ui/Screens.kt")
        assertTrue("余额卡要摊开到账外收入", home.contains("到账外收入"))
        assertTrue("已计入支出直接取 spentCents", home.contains("Money.formatYuan(snap.spentCents)"))
        assertFalse("首页不能再由余额反推已计入支出", home.contains("period.incomeCents - snap.balanceCents"))
        val widget = src("ui/widget/DailyWidgetProvider.kt")
        assertTrue("小组件已计入支出取 spentCents", widget.contains("snap.spentCents"))
        assertFalse("小组件不能再由余额反推支出", widget.contains("cur.incomeCents - snap.balanceCents"))
        assertTrue("收入提示要说明差额口径", home.contains("其中到账") && home.contains("已计入余额"))
    }

    // ---------------- v0.29.4：本期吃饭天数可手动改 ----------------

    @Test
    fun `安全底线必须按还要吃几天算，不许写死剩余天数`() {
        val floor = src("domain/FloorBudget.kt")
        val models = src("domain/Models.kt")
        assertTrue("必须有手动天数字段", models.contains("val floorDaysOverride: Int = 0"))
        assertTrue(
            "必须有手填天数的设定日（v0.31 逐日递减靠它算已经过了几天）",
            models.contains("val floorDaysSetOn: String = \"\"")
        )
        assertTrue(
            "手填的天数要从设定那天起每天减 1",
            floor.contains("?.let { (it - elapsedDays).coerceAtLeast(0) }")
        )
        assertTrue(
            "已经过了几天要按「设定日 → 今天」算，含首尾再减 1",
            floor.contains("Dates.daysInclusiveOrNull(setOn, today)?.minus(1)")
        )
        assertTrue("底线乘的是 floorDays", floor.contains("val floor = if (floorDays <= 0) 0L else rate * floorDays"))
        assertTrue(
            "不许再按日历剩余天数直接乘",
            !floor.contains("val floor = if (daysRemaining <= 0) 0L else rate * daysRemaining")
        )
        assertTrue("每日可花也要用同一个天数", floor.contains("floorDays <= 0 -> freeCents"))
    }

    @Test
    fun `天数必须能存进库，也要能读回来`() {
        val db = src("data/Database.kt")
        assertTrue("全新安装要建这一列", db.contains("floor_days_override integer DEFAULT 0 NOT NULL"))
        assertTrue("升级要补这一列", db.contains("ALTER TABLE periods ADD COLUMN floor_days_override"))
        assertTrue("要有 v30 分支", db.contains("if (oldVersion < 30) addV30(db)"))
        assertTrue("全新安装要建设定日这列", db.contains("floor_days_set_on text DEFAULT '' NOT NULL"))
        assertTrue("升级要补设定日这列", db.contains("ALTER TABLE periods ADD COLUMN floor_days_set_on"))
        assertTrue("要有 v33 分支", db.contains("if (oldVersion < 33) addV33(db)"))
        assertTrue("老账期的设定日要回填，不许升级当天又满血", db.contains("backfillFloorDaysSetOn(db)"))
        val repo = src("data/Repository.kt")
        assertTrue("写入要带上", repo.contains("put(\"floor_days_override\", p.floorDaysOverride)"))
        assertTrue("读取要有兜底", repo.contains("c.int(\"floor_days_override\", 0)"))
        assertTrue("设定日也要写入", repo.contains("put(\"floor_days_set_on\", p.floorDaysSetOn)"))
        assertTrue("设定日也要读回来", repo.contains("c.str(\"floor_days_set_on\")"))
    }

    @Test
    fun `单价和天数要一起保存，不许分两步`() {
        val state = src("ui/AppState.kt")
        assertTrue(
            "必须有一个同时改「单价 + 天数 + 单价来源」的入口",
            state.contains("fun updateMealPlan(dailyCents: Long, floorDays: Int, autoDaily: Boolean)")
        )
        assertTrue(
            "老入口要转调它，且传的是今天还剩几天，不能把倒数拨回第一天",
            state.contains("return updateMealPlan(dailyCents, snapshot?.floorDays ?: p.floorDaysOverride, prefs.floorAuto)")
        )
        assertTrue(
            "保存时两个字段要在同一次 updatePeriod 里写",
            state.contains("floorDailyCents = dailyCents,") && state.contains("floorDaysOverride = floorDays")
        )
        assertTrue(
            "设定日也要一起写：设成几天就从今天重新倒数，清空（自动）就把设定日清掉",
            state.contains("floorDaysSetOn = if (floorDays > 0) today else \"\"")
        )
        val dialogs = src("ui/Dialogs.kt")
        assertTrue("弹窗要调这个入口", dialogs.contains("state.updateMealPlan(f, d, autoMode)"))
        assertTrue("弹窗要有天数输入", dialogs.contains("label = { Text(\"本期还要吃几天\") }"))
        assertTrue("清空 = 恢复自动", dialogs.contains("daysText.isBlank() -> 0"))
        assertTrue(
            "弹窗要回显「今天还剩几天」（倒数后的值），不是当初填的那个数",
            dialogs.contains("val manualDaysNow = if (snap?.floorDaysManual == true) snap.floorDays else 0")
        )
    }

    // ---------------- v0.29.5：手填的单价必须真的生效 ----------------

    @Test
    fun `手填单价必须同时关掉自动，否则显示 26 实际按 57_57 算`() {
        // 用户截图：窗口里填 26，首页写 57.57/天 × 14 天 = 805.98。
        // 病根是保存只写了单价，没管「按账期自动算」这个全局开关。
        val state = src("ui/AppState.kt")
        assertTrue(
            "保存时必须同步单价来源开关",
            state.contains("if (prefs.floorAuto != autoDaily) {") &&
                state.contains("prefs.floorAuto = autoDaily") &&
                state.contains("floorAuto = autoDaily")
        )
        val dialogs = src("ui/Dialogs.kt")
        assertTrue("弹窗必须先表明单价来源", dialogs.contains("ChoiceChip(\"按账期自动\""))
        assertTrue("也要能手填", dialogs.contains("ChoiceChip(\"手填单价\""))
        assertTrue(
            "自动模式要把算式摊开（到账 ÷ 账期天数）",
            dialogs.contains("自动：到账 \${Money.formatYuan(p.incomeCents)} ÷ 账期")
        )
        assertTrue(
            "自动模式下单价框必须收起，只留只读算式",
            dialogs.contains("if (autoMode) {")
        )
    }

    @Test
    fun `首页的剩 N 天必须能点开改天数`() {
        val home = src("ui/Screens.kt")
        assertTrue(
            "手动时显示吃 N/M 天",
            home.contains("if (snap.floorDaysManual) \"吃 \${snap.floorDays}/\${snap.daysRemaining} 天\"")
        )
        assertTrue("这个标签要可点", home.contains(".clickable { onEditMealFloor() }"))
        assertTrue(
            "底线提示要写出乘的天数",
            home.contains("\" × \${snap.floorDays} 天\"")
        )
        assertTrue(
            "自动模式要在提示里标出来，否则 57.57 会被当成用户填的",
            home.contains("if (state.floorAuto) \"（自动）\"")
        )
    }

    @Test
    fun `保底窗口的天数档位必须换行，不许一行塞五个`() {
        // 截图里最后一个 chip 被挤成一条竖线，因为 Row 超宽后把余下的宽度压没了
        val dialogs = src("ui/Dialogs.kt")
        val body = dialogs.substring(dialogs.indexOf("fun MealFloorDialog"))
            .substringBefore("/** 通用二次确认")
        assertTrue("档位要按 3 个一行分块", body.contains("all.chunked(3)"))
        assertTrue("窗口不再用固定高度滚动，避免聚焦时把开头文字顶出可视区", !body.contains("heightIn(max = 460.dp"))
    }

    @Test
    fun `首页三格指标必须平分宽度，天数不许折行`() {
        val home = src("ui/Screens.kt")
        assertTrue(
            "已过天数不能带「天」字（窄列会折成 14/3 / 3 天）",
            home.contains("\"\${snap.daysElapsed}/\${snap.totalDays}\"")
        )
        assertFalse("不许再写 14/33 天", home.contains("\${snap.daysElapsed}/\${snap.totalDays} 天"))
        val components = src("ui/Components.kt")
        assertTrue("指标值单行显示", components.contains("Text(value, style = MoneySmall, color = emphasize, maxLines = 1)"))
    }
}
