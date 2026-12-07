package com.xm.expense.util

import android.app.Notification
import android.content.Context
import android.os.Build
import android.provider.Settings
import org.json.JSONObject

/**
 * 小米超级岛 / 焦点通知的「尽力适配」。
 *
 * 接入方式（澎湃 OS 官方口径）：**还是普通通知**，只是在 extras 里多塞一个
 * `miui.focus.param`，值是 JSON 字符串；系统认得就把它渲染到焦点通知/超级岛，
 * 不认得就当普通通知——所以这条路不改变通知的任何原有行为。
 *
 * 三条保命约定：
 *  1. `filterWhenNoPermission = false`：焦点权限没开、或者系统不认，
 *     通知**照常显示**，只是不上岛。绝不允许因为它变成一个静默丢失的提醒。
 *  2. 协议版本探测不到（`notification_focus_protocol` 为 0）就不塞参数，
 *     少一层可能会被系统解析器抱怨的输入。
 *  3. 所有调用包在 runCatching 里：第三方 ROM 的 extras 解析什么都可能干得出来，
 *     最坏情况也只是「没有岛」，不能是「通知崩了」。
 *
 * ⚠️ 已知边界：官方接入流程还要求向小米提报场景、审核后灰度（7~15 天）。
 * 未提报的包在部分版本上可能不出岛，但通知本身不受影响；
 * `bigIslandArea` / `smallIslandArea` 这里刻意留空对象——模板字段各版本有差异，
 * 猜错的模板会让整条通知被丢弃，而空模板最多是「岛上是空白」。
 */
object FocusNotification {

    /** 小米认的 extras 键。 */
    const val EXTRA_KEY = "miui.focus.param"

    /** 系统属性：有没有岛这个形态。 */
    private const val PROP_ISLAND = "persist.sys.feature.island"

    /** Settings.System 里的焦点通知协议版本：0=无，1=OS1，2=OS2，3=OS3（支持岛）。 */
    private const val KEY_FOCUS_PROTOCOL = "notification_focus_protocol"

    /** 业务场景标识：只用于小米侧统计，随便但必须非空。 */
    private const val BUSINESS = "expense_tracker"

    /** 判断这台机器是不是有焦点通知能力（不判断是否支持岛，两者都能用）。 */
    fun isSupported(context: Context): Boolean {
        val protocol = runCatching {
            Settings.System.getInt(context.contentResolver, KEY_FOCUS_PROTOCOL, 0)
        }.getOrDefault(0)
        if (protocol <= 0) return false
        // 有协议就说明是澎湃 OS；岛是 OS3 才有的形态，这里只用来给设置页显示
        return true
    }

    /** OS3 才有「岛」形态；OS2 只有焦点通知。 */
    fun hasIsland(context: Context): Boolean = runCatching {
        if (!isSupported(context)) return false
        val protocol = Settings.System.getInt(context.contentResolver, KEY_FOCUS_PROTOCOL, 0)
        protocol >= 3
    }.getOrDefault(false)

    /**
     * 构造岛参数 JSON。
     *
     * 字段依据澎湃 OS 开发者平台《开发指南》(pId=2131) 与《超级岛模板库》，
     * 并参考了真机验证过的开源接入：
     *  - `bigIslandArea` / `smallIslandArea` **不能是空对象**。空对象在部分版本上
     *    会被判为「该区域无内容」，整条参数退化成普通通知——这就是之前收支/核对
     *    都上不了岛的直接原因。这里用纯文本组件 `textInfo` 把标题和正文填进两个区域。
     *  - `baseInfo.type = 1`（文本组件 1：title + content 一行），不是 2。
     *  - `filterWhenNoPermission = false`：没权限/不认识的机型上通知照常显示。
     *  - `timeout = -1` / `islandTimeout = 8`：一次提醒，8 秒后自动收，不常驻。
     */
    fun buildPayload(title: String, content: String, ticker: String): String = JSONObject().apply {
        put(
            "param_v2",
            JSONObject().apply {
                put("business", BUSINESS)
                put("protocol", 1)
                put("updatable", true)
                put("enableFloat", true)
                put("islandFirstFloat", true)
                // 一次提醒：几秒后自动收，别在岛上挂一整天
                put("timeout", -1)
                // 关键：没权限/不认识的机型上，通知照常显示，只是不上岛
                put("filterWhenNoPermission", false)
                put("ticker", ticker)
                put("aodTitle", title)
                put(
                    "param_island",
                    JSONObject().apply {
                        put("islandProperty", 1)
                        put("islandTimeout", 8)
                        put("highlightColor", "#E5653A")
                        // 大岛：纯文本组件，A 区标题、正文；B 区正文
                        put(
                            "bigIslandArea",
                            JSONObject().apply {
                                put(
                                    "textInfo",
                                    JSONObject().apply {
                                        put("title", title)
                                        put("content", content)
                                        put("showHighlightColor", true)
                                    }
                                )
                            }
                        )
                        // 小岛（摘要态）：同样用文本，保证两个区域都有真实内容
                        put(
                            "smallIslandArea",
                            JSONObject().apply {
                                put(
                                    "textInfo",
                                    JSONObject().apply {
                                        put("title", title)
                                        put("content", content)
                                    }
                                )
                            }
                        )
                    }
                )
                put(
                    "baseInfo",
                    JSONObject().apply {
                        put("type", 1)
                        put("title", title)
                        put("content", content)
                        put("colorTitle", "#E5653A")
                    }
                )
            }
        )
    }.toString()

    /**
     * 把岛参数挂到通知上。返回 true = 已挂上（不代表一定出岛）。
     *
     * ⚠️ 不要在这里用 [isSupported] 当门禁。真机上岛失败查下来，往往就是
     * `notification_focus_protocol` 这个属性在部分 ROM / 版本上读不到（返回 0），
     * 于是我们主动放弃挂参数——本来能出岛的机型也被自己挡掉了。
     * 既然 payload 里已经写了 `filterWhenNoPermission = false`，挂上去最坏也只是
     * 「系统不认 → 普通通知照常弹」，没有副作用。所以：探测只用于设置页展示，
     * 挂参数一律尽力而为。
     *
     * 失败一律吞掉：这条通知的价值在于「提醒用户核对」，
     * 上不上岛只是锦上添花，绝不能因为挂参数失败把通知本身弄没。
     */
    fun attach(
        context: Context,
        notification: Notification,
        title: String,
        content: String,
        ticker: String
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return false
        return runCatching {
            notification.extras.putString(EXTRA_KEY, buildPayload(title, content, ticker))
            true
        }.getOrDefault(false)
    }

    /** 设置页要展示的一句话，说明这台机器会不会出岛。 */
    fun describe(context: Context): String = when {
        !isSupported(context) -> "这台手机没有小米焦点通知能力，提醒会走普通通知。"
        hasIsland(context) -> "检测到澎湃 OS 超级岛，提醒会以「岛」的形式出现。"
        else -> "检测到澎湃 OS 焦点通知，提醒会出现在状态栏/锁屏上。"
    }
}
