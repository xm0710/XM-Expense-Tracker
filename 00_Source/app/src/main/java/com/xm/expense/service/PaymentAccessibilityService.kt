package com.xm.expense.service

import android.accessibilityservice.AccessibilityService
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
 * 无障碍捕获：读支付 App 的「支付成功」结果页。
 *
 * 为什么要多这一条腿：通知捕获的前提是用户没有关掉支付通知，
 * 而不少人恰恰关着。无障碍能直接看到结果页，补上这个缺口。
 *
 * 与通知捕获的区别（也解释了为什么它是可选开关）：
 *  - 通知使用权只能拿到通知本身；
 *  - 无障碍在系统层面能看到当前窗口的文字，权限面大得多。
 * 所以它默认关闭、单独开关、并且在 service 配置里用 `packageNames`
 * 把系统层面能投递给我们的包**限定为三个支付应用**——不是我们自觉不看别的，
 * 而是系统压根不会把别的 App 的事件发过来。
 *
 * 五条自制约束，写在代码里便于后面改的人不越界：
 *  ① 只在白名单包名上工作；② 只认结果页强特征；③ 一屏金额候选超过 3 个就放弃；
 *  ④ 只读节点文字，**从不 performAction**（不点击、不输入、不代用户操作）；
 *  ⑤ 捕获结果进「待确认」，不自动入账。
 */
class PaymentAccessibilityService : AccessibilityService() {

    private val io = Executors.newSingleThreadExecutor()

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        // 只关心「页面切换」。内容变化会随滚动、刷新高频触发，
        // 拿那种事件去遍历全屏既费电，也容易在半截画面上抓错。
        if (e.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return

        val pkg = e.packageName?.toString().orEmpty()
        if (NotificationParser.WHITELIST.none { it.packageName == pkg }) return

        val prefs = Prefs(this)
        if (!prefs.a11yEnabled) return

        // 节流：页面切换可能连着来好几次（结果页 → 完成页 → 回到聊天）
        val now = System.currentTimeMillis()
        if (now - prefs.a11yLastAt < THROTTLE_MS) return

        val root = rootInActiveWindow ?: return
        val texts = runCatching { collect(root) }.getOrDefault(emptyList())
        if (texts.isEmpty()) return

        val hit = ScreenCaptureParser.parse(pkg, texts) ?: return

        val source = NotificationParser.WHITELIST
            .firstOrNull { it.packageName == pkg }?.label.orEmpty()

        val capture = Capture(
            id = "",
            fingerprint = NotificationParser.fingerprint(pkg, hit.amountCents, hit.kind, hit.merchant),
            source = source,
            packageName = pkg,
            amountCents = hit.amountCents,
            merchant = hit.merchant,
            date = Dates.today(),
            capturedAt = now,
            kind = hit.kind,
            // 只记「从哪条路径来的」，不存屏幕正文
            title = "无障碍捕获 · ${hit.marker}"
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
        io.shutdown()
        super.onDestroy()
    }

    private companion object {
        const val THROTTLE_MS = 2500L

        /** 深度与节点数上限：结果页是很浅的一棵树，超过这个数说明在看别的页面。 */
        const val MAX_DEPTH = 22
        const val MAX_NODES = 240
    }
}
