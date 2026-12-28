package com.xm.expense.service

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.xm.expense.data.Prefs
import com.xm.expense.data.Repo
import com.xm.expense.domain.Capture
import com.xm.expense.domain.Dates
import com.xm.expense.domain.NotificationParser
import com.xm.expense.domain.PageMark
import com.xm.expense.domain.ScreenCaptureParser
import java.util.concurrent.Executors

/**
 * 无障碍捕获：读支付 App 的「支付成功」结果页与「账单详情」页。
 *
 * 捕获主路径：只要用户开启无障碍捕获，就直接读取支付结果页/详情页；
 * 通知监听只负责在页面解析失败或信息不全时先落占位，不决定读屏是否执行。
 *
 * 与通知捕获的区别（也解释了为什么它是可选开关）：
 *  - 通知使用权只能拿到通知本身；
 *  - 无障碍在系统层面能看到当前窗口的文字，权限面大得多。
 * 所以它默认关闭、单独开关、并且在 service 配置里用 `packageNames`
 * 把系统层面能投递给我们的包**限定为三个支付应用**——不是我们自觉不看别的，
 * 而是系统压根不会把别的 App 的事件发过来。
 *
 * 六条自制约束，写在代码里便于后面改的人不越界：
 *  ① 只在白名单包名上工作；② 只认结果页与详情页；③ 一屏金额候选超过 3 个就放弃；
 *  ④ 只读节点文字，**从不 performAction**（不点击、不输入、不代用户操作）；
 *  ⑤ 捕获结果进「待确认」，不自动入账；
 *  ⑥ v0.28 起读到交易单号就用它做幂等键，同一笔只进一次。
 *
 * v0.28 的两处修改都来自用户反馈「重复 + 反应太慢」：
 *  - **反应慢**：以前只听 `TYPE_WINDOW_STATE_CHANGED`（页面切换）且全局节流 2.5 秒。
 *    详情页是同一个 Activity 内部换内容，根本收不到那个事件；现在同时听
 *    `TYPE_WINDOW_CONTENT_CHANGED`，用 650ms 去抖等页面稳住再读一次；
 *  - **重复**：以前只按「金额 + 商户 + 3 分钟」判重，而通知与无障碍给出的商户名
 *    经常不一样（一个「微信支付」一个「古茗」）。现在优先用单号，其次按
 *    「同金额 + 同方向 + 2 分钟内」跨来源判重（见 [Repo.insertCaptureIfNew]）。
 */
class PaymentAccessibilityService : AccessibilityService() {

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /** 待执行的解析任务：连续事件只跑最后一次。 */
    private val pending = Runnable { shot() }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        val pkg = e.packageName?.toString().orEmpty()
        if (NotificationParser.WHITELIST.none { it.packageName == pkg }) return
        if (!Prefs(this).a11yEnabled) return

        // v0.29.2：照钱迹（`SelectToSpeakService#onAccessibilityEvent`）的口径——
        // 它**不按事件类型挑**，只要包名在白名单里，任何事件都当成「页面可能变了」，
        // 直接排一次读（微信 150ms、其它 300ms、支付宝 160ms + 450ms 双通道）。
        // 它只跳过两类明确不是支付页的高频动作，我们同样跳过：
        //   · 滚动（聊天列表每滑一下就重读一遍屏幕，纯耗电）；
        //   · 输入（打字时每次 text changed 都读，同样没意义）。
        when (e.eventType) {
            AccessibilityEvent.TYPE_VIEW_SCROLLED,
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> return
            else -> Unit
        }

        lastPackage = pkg
        // 用**事件源节点**往上爬到窗口根，而不是只信 rootInActiveWindow（钱迹 `E()`）：
        // 结果页常挂在 WebView 或弹层上，此时 rootInActiveWindow 可能是聊天窗口甚至 null，
        // 于是「明明在结果页却读不到」——v0.28 的「读不到就补枪」有一半是在补这个洞。
        lastRoot = runCatching { climbToWindowRoot(e.source) }.getOrNull()

        // 关键：**每来一次事件就重新给一次机会**（v0.29.2 修的就是这里）。
        // 以前 attempt 只在换页时清零，三枪（150/500/1200，共 1.85 秒）打空之后，
        // 页面再渲染出金额也不会再读，用户端就是「付完十几秒才冒出来」甚至「一直不识别」。
        attempt = 0
        if (!scheduled) fire(SHOT_DELAYS[0])
    }

    /** 从任意节点往上爬到窗口根：钱迹 `E()` 就是这么做的，只信 `rootInActiveWindow` 会漏页面。 */
    private fun climbToWindowRoot(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        var n = node ?: return null
        var guard = 0
        while (guard++ < 64) {
            val parent = runCatching { n.parent }.getOrNull() ?: return n
            n = parent
        }
        return n
    }

    /** 排一次读取。已有排队的就让它跑，不覆盖（覆盖就是 v0.28 那个「无限续命」的 bug）。 */
    private fun fire(delayMs: Long) {
        scheduled = true
        main.removeCallbacks(pending)
        main.postDelayed(pending, delayMs)
    }

    @Volatile
    private var lastPackage: String = ""

    /** 最近一次事件源所在的窗口根（v0.29.2）：读屏时优先用它，退回 rootInActiveWindow。 */
    private var lastRoot: AccessibilityNodeInfo? = null

    /** 当前窗口这一轮已经读了几枪（0 表示还没读过）。 */
    private var attempt = 0

    /** 是否已有一枪在排队。内容变化事件来得再多也只排一枪。 */
    private var scheduled = false

    /** 上一次落库的页面指纹，以及那个时刻（v0.29.1 的进程内快速闸）。 */
    private var lastMark = ""
    private var lastMarkAt = 0L

    /**
     * 开一枪：读一次当前窗口，读到就落库，读不到就按 [SHOT_DELAYS] 补下一枪。
     *
     * 为什么是「连发几枪」而不是「等静默」：等待静默在会动的页面上永远等不到
     * （金额滚动、倒计时、banner 都会续命），用户感知就是慢；
     * 而连发几枪最多不到一秒就把这一页读完，读不到就等下一次事件——
     * v0.29.2 起不再「三枪打空就彻底不读」，任何新事件都会重新开一轮。
     */
    private fun shot() {
        scheduled = false
        val pkg = lastPackage.ifBlank { return }
        val prefs = Prefs(this)
        if (!prefs.a11yEnabled) return

        val hit = runCatching { readWindow(pkg) }.getOrNull()
        attempt++
        if (hit == null) {
            if (attempt < SHOT_DELAYS.size) fire(SHOT_DELAYS[attempt])
            return
        }
        attempt = 0
        val now = System.currentTimeMillis()

        val source = NotificationParser.WHITELIST
            .firstOrNull { it.packageName == pkg }?.label.orEmpty()

        // v0.29.0：详情页上的「日期 + 时刻」拼成真实支付时刻。
        // 读不到秒就返回 0，绝不拿 00:00 冒充——这个 0 在库里表示「只知道天」。
        val paidAt = Dates.epochOfOrZero(hit.date, hit.time)
        val date = hit.date.ifBlank { Dates.today() }

        // v0.29.1：页面指纹（借自钱迹 billMark）。同一页再被读一次时，这个串会一模一样，
        // 仓库那边直接判重，不再产生第二条待核对。见 [PageMark]。
        val mark = PageMark.of(pkg, hit.kind, hit.amountCents, date, hit.time)

        // 进程内的快速闸：同一指纹 2 秒内又来一次，连库都不用查。
        // 钱迹也是这么干的（`q()` 里 busy 就 `FLOAT_SERVICE busy, ignore`），
        // 只不过它是为了不叠两张悬浮卡，我们是为了不重复写库。
        val nowMark = System.currentTimeMillis()
        if (mark == lastMark && nowMark - lastMarkAt < MARK_FRESH_MS) {
            attempt = 0
            return
        }
        lastMark = mark
        lastMarkAt = nowMark

        val capture = Capture(
            id = "",
            fingerprint = NotificationParser.fingerprint(
                pkg, hit.amountCents, hit.kind, hit.merchant, hit.orderNo
            ),
            source = source,
            packageName = pkg,
            amountCents = hit.amountCents,
            merchant = hit.merchant,
            // 详情页能读到支付日期：读历史账单不该记成今天
            date = date,
            capturedAt = now,
            kind = hit.kind,
            orderNo = hit.orderNo,
            paidAt = paidAt,
            paidAtSource = when {
                paidAt > 0L -> Capture.TIME_DETAIL
                hit.date.isNotBlank() -> Capture.TIME_ASSUMED
                else -> ""
            },
            // 只有详情页才有「商户全称」这行字；结果页那个商户名是标题级的
            merchantFull = if (hit.fromDetail) hit.merchant else "",
            // 只记「从哪条路径来的」，不存屏幕正文。
            // 前缀用 Capture 里的常量：仓库靠它区分「详情页」与「通知」两条来源（v0.28.1）。
            title = "${Capture.TITLE_SCREEN_PREFIX} · " +
                (if (hit.fromDetail) "账单详情" else hit.marker) +
                if (hit.orderNo.isNotBlank()) " · 单号尾 ${hit.orderNo.takeLast(4)}" else "",
            pageMark = mark
        )

        prefs.a11yLastAt = now
        io.execute {
            runCatching {
                if (Repo.get(applicationContext).insertCaptureIfNew(capture)) {
                    prefs.captureLastAt = now
                    // 读屏是主路径：无论通知监听是否成功、是否先落了占位，
                    // 只要这一轮读到一笔新的待核对，就按统一队列通知。
                    val pending = runCatching {
                        Repo.get(applicationContext)
                            .captures(com.xm.expense.domain.CaptureStatus.PENDING).size
                    }.getOrDefault(1)
                    com.xm.expense.util.CaptureNotify.notifyCaptured(applicationContext, capture, pending)
                } else {
                    // 通知占位已存在时，读屏结果会就地补全商户、单号和真实时间。
                    // 若通知还在栏里，用补全后的队列刷新它；用户已划掉则不主动弹回。
                    com.xm.expense.util.PendingCaptureNotifier.syncAfterDataChange(applicationContext)
                }
                com.xm.expense.util.CaptureChangeBus.notifyChanged()
            }
        }
    }

    /** 读当前窗口并解析；读不出东西时返回 null（交给下一枪）。 */
    private fun readWindow(pkg: String): ScreenCaptureParser.Hit? {
        // v0.29.2：优先用**事件源所在的那个窗口根**（钱迹同样从 event.source 爬根）。
        // 只用 rootInActiveWindow 时，结果页挂在 WebView / 弹层、或者输入法抢了焦点，
        // 拿到的就是错窗口甚至 null——表现就是「读不到，补枪，还是读不到」。
        val root = lastRoot ?: rootInActiveWindow ?: return null
        val texts = collect(root)
        if (texts.isEmpty()) return null
        return ScreenCaptureParser.parse(pkg, texts)
    }

    /**
     * 遍历当前窗口的文本节点，按从上到下的顺序返回。
     *
     * v0.28.2 起**也读 contentDescription**：支付宝的收银台/碰一碰页面大量用
     * 自定义 View，文字挂在 contentDescription 上，`text` 是空的。只读 text
     * 的后果就是「支付宝干脆不识别」，而微信恰好是标准文本控件、所以能认。
     */
    private fun collect(root: AccessibilityNodeInfo): List<String> {
        val out = ArrayList<String>(96)
        walk(root, out, 0)
        return out
    }

    private fun walk(node: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int) {
        if (node == null || depth > MAX_DEPTH || out.size >= MAX_NODES) return
        val text = node.text?.toString()?.trim()
        if (!text.isNullOrEmpty()) {
            out += text
        } else {
            val desc = runCatching { node.contentDescription?.toString()?.trim() }.getOrNull()
            if (!desc.isNullOrEmpty()) out += desc
        }
        val n = node.childCount
        for (i in 0 until n) {
            if (out.size >= MAX_NODES) return
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            walk(child, out, depth + 1)
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        main.removeCallbacks(pending)
        io.shutdown()
        super.onDestroy()
    }

    private companion object {
        /** 深度与节点数上限：详情页是浅树，超过这个数说明在看别的页面。 */
        const val MAX_DEPTH = 32
        const val MAX_NODES = 600

        /**
         * 连发几枪的时间点（毫秒，相对当前）：第一枪够快，后面几枪兜住异步渲染。
         *
         * v0.29.2 从 150/500/1200 收到 120/400/900，对齐钱迹的节奏——
         * 它对微信是 150ms 一枪，对支付宝是 **160ms 快通道 + 450ms 兜底通道**两路并行，
         * 也就是「页面一出现就先读一次，再给一次晚到的机会」，而不是拉长到秒级再去读。
         *
         * 注意：这里只是**一轮**里的补枪。一轮打空不代表放弃——任何新事件都会重新开一轮
         * （见 [onAccessibilityEvent]），这是 v0.28.2「三枪打完就聋」的根治。
         */
        val SHOT_DELAYS = longArrayOf(120L, 400L, 900L)

        /**
         * 进程内快速闸的窗口（v0.29.1）：同一页面指纹 2 秒内再来一次直接丢掉。
         *
         * 一轮几枪的间隔都在 1.5 秒内，所以「同一轮的几枪」一定落在 2 秒里；
         * 而用户真正退出去又切回来重读，通常不止 2 秒——那种情况交给仓库的
         * [PageMark.sameReading] 判（v0.31 起它不再设时间窗口）。
         */
        const val MARK_FRESH_MS = 2_000L
    }
}
