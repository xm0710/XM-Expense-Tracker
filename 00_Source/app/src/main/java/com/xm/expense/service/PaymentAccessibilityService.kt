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
    private val pending = Runnable { parseActiveWindow() }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        val type = e.eventType
        // 页面切换立刻读一次；内容变化（详情页展开、异步渲染）等 650ms 再读，
        // 免得在半截画面上抓错金额。
        val delay = when (type) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> 0L
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> CONTENT_DEBOUNCE_MS
            else -> return
        }

        val pkg = e.packageName?.toString().orEmpty()
        if (NotificationParser.WHITELIST.none { it.packageName == pkg }) return
        if (!Prefs(this).a11yEnabled) return

        // 去抖：事件风暴只保留最后一个，避免每帧遍历一次全屏节点
        lastPackage = pkg
        main.removeCallbacks(pending)
        main.postDelayed(pending, delay)
    }

    @Volatile
    private var lastPackage: String = ""

    private fun parseActiveWindow() {
        val pkg = lastPackage.ifBlank { return }
        val prefs = Prefs(this)
        if (!prefs.a11yEnabled) return

        val root = rootInActiveWindow ?: return
        val texts = runCatching { collect(root) }.getOrDefault(emptyList())
        if (texts.isEmpty()) return

        val hit = ScreenCaptureParser.parse(pkg, texts) ?: return
        val now = System.currentTimeMillis()

        val source = NotificationParser.WHITELIST
            .firstOrNull { it.packageName == pkg }?.label.orEmpty()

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
            date = hit.date.ifBlank { Dates.today() },
            capturedAt = now,
            kind = hit.kind,
            // 只记「从哪条路径来的」，不存屏幕正文。
            // 前缀用 Capture 里的常量：仓库靠它区分「详情页」与「通知」两条来源（v0.28.1）。
            title = "${Capture.TITLE_SCREEN_PREFIX} · " +
                (if (hit.fromDetail) "账单详情" else hit.marker) +
                if (hit.orderNo.isNotBlank()) " · 单号尾 ${hit.orderNo.takeLast(4)}" else ""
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

    /** 遍历当前窗口的文本节点，按从上到下的顺序返回。 */
    private fun collect(root: AccessibilityNodeInfo): List<String> {
        val out = ArrayList<String>(64)
        walk(root, out, 0)
        return out
    }

    private fun walk(node: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int) {
        if (node == null || depth > MAX_DEPTH || out.size >= MAX_NODES) return
        node.text?.toString()?.trim()?.let { if (it.isNotEmpty()) out += it }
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
        const val MAX_DEPTH = 24
        const val MAX_NODES = 300
    }
}
