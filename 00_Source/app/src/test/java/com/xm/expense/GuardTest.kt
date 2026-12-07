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
    fun `不许申请无障碍权限，也不许有无障碍服务`() {
        // 用户的明确要求：只走「通知使用权」，不要无障碍。
        // 无障碍权限拿到的可读范围远超记账所需，属于越界。
        val m = manifest()
        assertFalse("不许声明无障碍服务", m.contains("AccessibilityService"))
        assertFalse("不许申请无障碍绑定权限", m.contains("BIND_ACCESSIBILITY_SERVICE"))
        assertFalse("不许出现在无障碍服务列表里", m.contains("android.accessibilityservice"))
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
        assertTrue(models.contains("fixedCents: Long"))
        assertTrue(models.contains("baseCents: Long"))
        assertTrue(models.contains("flexCents: Long"))
        assertFalse("Models 里不该有 Double 金额", Regex(""":\s*Double\b""").containsMatchIn(models))
        assertFalse("Models 里不该有 Float 金额", Regex(""":\s*Float\b""").containsMatchIn(models))
    }

    @Test
    fun `建表语句里金额列必须是 integer`() {
        val db = src("data/Database.kt")
        assertTrue(db.contains("amount_cents integer"))
        assertTrue(db.contains("income_cents integer"))
        assertTrue(db.contains("fixed_cents integer"))
        assertTrue(db.contains("base_cents integer"))
        assertTrue(db.contains("flex_cents integer"))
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
}
