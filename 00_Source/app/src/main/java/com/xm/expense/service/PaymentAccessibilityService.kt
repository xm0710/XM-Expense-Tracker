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
 * 为什么要多这一条腿：通知捕获的前提是用户没有关掉支付通知，
 * 而不少人恰恰关着。无障碍能直接看到页面文字，补上这个缺口。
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

        when (e.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                // 换页 = 新一轮：把之前的重试计数清零，并立刻读一次（结果页通常在换页后马上出现）
                lastPackage = pkg
                attempt = 0
                fire(0L)
            }

            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                // 内容变化：**不重置**已经排好的那次读取（v0.28.2）。
                //
                // v0.28 的写法是「每来一个事件就 removeCallbacks + 重排 650ms」，
                // 看起来像去抖，实际是「永远也等不到静默」——支付结果页有金额滚动、
                // 倒计时、banner 这些小动画，事件一路续命，用户端表现就是
                // **付完要等十多秒才冒出来**。现在改成固定次数的连发：
                // 第一次 150ms 就读，读不到再 500ms、1200ms 补两枪，最多三枪。
                lastPackage = pkg
                if (!scheduled) fire(SHOT_DELAYS[attempt.coerceAtMost(SHOT_DELAYS.lastIndex)])
            }

            else -> return
        }
    }

    /** 排一次读取。已有排队的就让它跑，不覆盖（覆盖就是 v0.28 那个「无限续命」的 bug）。 */
    private fun fire(delayMs: Long) {
        scheduled = true
        main.removeCallbacks(pending)
        main.postDelayed(pending, delayMs)
    }

    @Volatile
    private var lastPackage: String = ""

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
     * （金额滚动、倒计时、banner 都会续命），用户感知就是慢到十几秒；
     * 而连发三枪最多 1.85 秒就把这一页读完，读不到就认了，也不至于一直占着主线程。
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
                }
            }
        }
    }

    /** 读当前窗口并解析；读不出东西时返回 null（交给下一枪）。 */
    private fun readWindow(pkg: String): ScreenCaptureParser.Hit? {
        val root = rootInActiveWindow ?: return null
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
        /** 内容变化后的去抖：够异步渲染落地，又不至于让人等。 */
        const val CONTENT_DEBOUNCE_MS = 650L

        /** 深度与节点数上限：详情页是浅树，超过这个数说明在看别的页面。 */
        const val MAX_DEPTH = 32
        const val MAX_NODES = 600

        /**
         * 连发三枪的时间点（毫秒，相对当前）：第一枪够快，第二三枪兜住异步渲染。
         * 合计 1.85 秒还没读到，就是这页没有可记账的东西，继续读也只是白耗电。
         */
        val SHOT_DELAYS = longArrayOf(150L, 500L, 1200L)

        /**
         * 进程内快速闸的窗口（v0.29.1）：同一页面指纹 2 秒内再来一次直接丢掉。
         *
         * 三枪的间隔是 150 / 500 / 1200ms，所以「同一轮的三枪」一定落在 2 秒里；
         * 而用户真正退出去又切回来重读，通常不止 2 秒——那种情况交给仓库的
         * [PageMark.WINDOW_TIMED_MS] / [PageMark.WINDOW_AMOUNT_ONLY_MS] 判。
         */
        const val MARK_FRESH_MS = 2_000L
    }
}
