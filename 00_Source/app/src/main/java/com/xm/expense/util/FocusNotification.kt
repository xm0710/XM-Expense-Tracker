package com.xm.expense.util

import android.app.Notification
import android.content.Context
import android.os.Build
import android.provider.Settings
import org.json.JSONObject

/**
 * 小米超级岛适配——v0.12.1 **主动停用**。
 *
 * ## 为什么停用（事故复盘）
 *
 * v0.12 曾在这里给通知塞 `miui.focus.param` 想让 App 自己上岛。真机结果是灾难：
 * 用户装了 LSPosed + HyperCeiler + HyperIsland（抖音「不用开发者账号上岛」教程那套），
 * 模块靠**接管标准安卓通知**来上岛。我们这条被塞了参数的通知，系统先当焦点通知解析，
 * 但个人包没有在小米开放平台开通「超级岛」服务、没有 APP_ID，鉴权失败（`onAuthFailed`
 * / scope mismatch），最后既没上岛、普通通知也被吞成一个「轻提示」——用户彻底收不到提醒。
 *
 * 官方接入文档也确认：客户端上岛虽只是塞一个 extra，但**必须平台审核开通服务 + 配
 * APP_ID 鉴权**，个人小应用走不通；没有开发者账号的现实方案就是用户侧那套 LSPosed 模块。
 *
 * ## 现在的约定
 *
 * App **只发干净的标准安卓通知**（NotificationCompat + 普通渠道），把上岛完全交给
 * 用户手机上可能装着的 HyperIsland 之类的模块。模块识别标准通知 → 正常上岛；
 * 没装模块 → 普通通知照常弹。两条路都不再被我们自己的参数干扰。
 *
 * [attach] 保留为 no-op（永远返回 false、不碰 notification），这样两个调用点
 * 和设置页文案不用大改；[buildPayload] 留作将来真去平台开通时的参考实现，但**不许调用**。
 * 守卫测试守的就是「调用点不能真的挂参数」。
 */
object FocusNotification {

    /** 小米焦点通知的 extras 键。留着做文档与守卫锚点，运行时不再使用。 */
    const val EXTRA_KEY = "miui.focus.param"

    private const val KEY_FOCUS_PROTOCOL = "notification_focus_protocol"
    private const val KEY_ISLAND_FEATURE = "persist.sys.feature.island"
    private const val BUSINESS = "expense_tracker"

    /** 系统有没有焦点通知能力（只用于设置页展示，不参与是否挂参数）。 */
    fun isSupported(context: Context): Boolean = runCatching {
        Settings.System.getInt(context.contentResolver, KEY_FOCUS_PROTOCOL, 0) > 0
    }.getOrDefault(false)

    /**
     * 系统属性里有没有「岛」这个特性。
     *
     * 这是 HyperBridge 用的判据（`persist.sys.feature.island`），比读
     * `notification_focus_protocol` 更靠前：OS3 上这个属性为 true，
     * 而协议值在部分版本里读不到（返回 0），只看协议会误判成「不支持」而不敢挂参数。
     */
    fun hasIslandFeature(): Boolean = runCatching {
        val clazz = Class.forName("android.os.SystemProperties")
        val method = clazz.getDeclaredMethod(
            "getBoolean",
            String::class.java,
            Boolean::class.javaPrimitiveType
        )
        method.invoke(null, KEY_ISLAND_FEATURE, false) as? Boolean ?: false
    }.getOrDefault(false)

    /** 有岛形态：系统属性为真，或协议版本 ≥ 3。任一成立即可尝试上岛。 */
    fun hasIsland(context: Context): Boolean = hasIslandFeature() || runCatching {
        Settings.System.getInt(context.contentResolver, KEY_FOCUS_PROTOCOL, 0) >= 3
    }.getOrDefault(false)

    /**
     * 系统认不认「本包可以发焦点通知」——SystemUI 的 ContentProvider 说了算。
     *
     * 只用于诊断展示：false 说明这个包被系统挡在门外，掐网那套也救不回来；
     * 不拿它做开关，因为部分版本会抛异常，误判成 false 会让功能静默失效。
     */
    fun canShowFocus(context: Context): Boolean = runCatching {
        val extras = android.os.Bundle().apply { putString("package", context.packageName) }
        context.contentResolver
            .call(
                android.net.Uri.parse("content://miui.statusbar.notification.public"),
                "canShowFocus",
                null,
                extras
            )
            ?.getBoolean("canShowFocus", false) ?: false
    }.getOrDefault(false)

    /**
     * 参考实现：platform param_v2 payload。
     *
     * ⚠️ 不要调用它。真正上岛需要小米开放平台开通服务 + APP_ID 鉴权（见类注释）；
     * 在个人包上挂出去会让通知被吞成轻提示。保留仅为将来走正规接入时的起点。
     */
    fun buildPayload(title: String, content: String, ticker: String): String = JSONObject().apply {
        put("param_v2", JSONObject().apply {
            put("business", BUSINESS)
            put("protocol", 1)
            put("timeout", -1)
            put("filterWhenNoPermission", false)
            put("ticker", ticker)
            put("aodTitle", title)
            put("param_island", JSONObject().apply {
                put("islandProperty", 1)
                put("bigIslandArea", JSONObject().apply {
                    put("textInfo", JSONObject().apply {
                        put("title", title)
                        put("content", content)
                        put("showHighlightColor", true)
                    })
                })
                put("smallIslandArea", JSONObject().apply {
                    put("textInfo", JSONObject().apply {
                        put("title", title)
                        put("content", content)
                    })
                })
            })
            put("baseInfo", JSONObject().apply {
                put("type", 1)
                put("title", title)
                put("content", content)
                put("colorTitle", "#E5653A")
            })
        })
    }.toString()

    /**
     * v0.12.1 起是 no-op：绝不往通知上挂任何岛参数。
     *
     * 签名不变是为了不惊动调用点；返回值 false 表示「没有挂」。两个调用点保留这个调用
     * 只是为了语义位置（build 之后、notify 之前），守卫测试会确认它 never 真的塞 extra。
     */
    fun attach(
        context: Context,
        notification: Notification,
        title: String,
        content: String,
        ticker: String
    ): Boolean = false

    /** 设置页文案：不再宣称 App 自己会上岛，说明白实际行为。 */
    fun describe(context: Context): String =
        "记账提醒发标准通知。若你装了超级岛增强模块（如 HyperIsland），通知会自动上岛；否则照常弹通知。"
}
