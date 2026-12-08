package com.xm.expense.util.island

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.app.NotificationCompat
import com.xm.expense.R
import com.xm.expense.util.TransactionNotify
import org.json.JSONObject

/**
 * 焦点通知 / 岛卡片的参数层：把一条普通通知**装饰成**系统认的岛通知。
 *
 * ## 为什么要这么多层
 *
 * 只在 extras 里塞一个 `miui.focus.param` 是不够的（v0.12 的教训：参数挂上了、
 * 岛不出现、通知还被吞）。真机上能出岛的挂法要三层一起给：
 *
 * 1. `notification.superx.*` 一组整型开关（template / islandNotify / showNotify /
 *    operation / legacy）——这是「这条通知要占岛」的显式声明；
 * 2. `island_data` Bundle：左区模板、左区图标、岛内标题/正文/图标——岛上文案从这里取；
 * 3. 旧协议 `miui.focus.param` + `miui.focus.pics` 图片槽位（JSON 里按槽位名引用）；
 * 4. Android 16 的 `android.shortCriticalText`（收起态短文案）与
 *    `android.requestPromotedOngoing`（官方提升常驻）。
 *
 * 四层缺一层，系统就可能当成普通通知；全给了也只是「有资格」，认不认仍由系统决定。
 *
 * ## 证据来源（不是猜的）
 *
 * 这套挂法逆向自用户手机上**确实能上岛**的第三方 App（灵动蓝盒 1.7.1，
 * `com.lingdonglanhe.cjd` 的 `ResidentIslandNotificationService`），
 * 并在 XM记账 v0.13.11~v0.13.13 的真机上逐条验证过：同一套 extras 发出去，
 * 岛卡片能正常弹出。v0.14 清链路时误删，v0.15.1 按原样接回三类通知。
 *
 * **前提**：Android 16 上必须先给「提升通知」权限（`POST_PROMOTED_NOTIFICATIONS`），
 * 没给的时候岛不出现——这也是 v0.13.11 第一次实验「形状变了但没上岛」的原因。
 */
object PromotedIsland {

    // —— 旧协议（焦点参数） ——
    const val EXTRA_PARAM = "miui.focus.param"
    const val EXTRA_PICS = "miui.focus.pics"

    // —— Android 16 官方提升通知 ——
    const val KEY_REQUEST_PROMOTED = "android.requestPromotedOngoing"
    const val KEY_SHORT_CRITICAL = "android.shortCriticalText"
    const val PERMISSION_PROMOTED = "android.permission.POST_PROMOTED_NOTIFICATIONS"

    // —— 澎湃新协议：notification.superx.* ——
    const val KEY_LEGACY = "notification.superx.legacy"
    const val KEY_OPERATION = "notification.superx.operation"
    const val KEY_TEMPLATE = "notification.superx.template"
    const val KEY_ISLAND_NOTIFY = "notification.superx.islandNotify"
    const val KEY_SHOW_NOTIFY = "notification.superx.showNotify"
    const val KEY_BASE_TITLE = "notification.superx.baseInfos.title"
    const val KEY_BASE_CONTENT = "notification.superx.baseInfos.content"
    const val KEY_BASE_ICON = "notification.superx.baseInfos.icon"

    // —— 澎湃新协议：island_data 包 ——
    const val KEY_ISLAND_DATA = "island_data"
    const val KEY_LEFT_TEMPLATE = "island.superx.leftTemplate"
    const val KEY_LEFT_INFO = "island.superx.leftInfo"
    const val KEY_LEFT_ICON = "island.superx.leftInfo.icon"
    const val KEY_BASE_INFOS = "island.superx.baseInfos"

    /** 占岛位标志：0x2 是 ONGOING，0x40000 是系统认的「岛通知」位。 */
    const val FLAG_SUPERX = 0x00040000

    /**
     * 岛卡片在头顶停多久。
     *
     * 卡片是 ongoing（划不掉、点一下也不会自己消失），所以必须由我们收：
     * 记账只是提醒不是实时活动，20 秒后腾出岛位，别把状态栏当自家横幅用。
     */
    const val HOLD_MS = 20_000L

    /** 自检用的通知 id：与三类业务 id（4301/4302/4202）都不冲突，不会顶掉真实记录。 */
    const val SELFTEST_ID = 4397

    private val main = Handler(Looper.getMainLooper())

    private const val KEY_FOCUS_PROTOCOL = "notification_focus_protocol"
    private const val KEY_ISLAND_FEATURE = "persist.sys.feature.island"
    private const val BUSINESS = "expense_tracker"

    /**
     * 图上六个标准槽位（焦点参数 JSON 里的 `pic` 直接写这些名字）。
     *
     * 顺序即语义：**缩小态与状态栏用单色剪影，展开态与通知大图用彩色原图标**。
     * v0.16.4 之前六个槽位一律塞彩色桌标位图，缩小态那颗胶囊拿到的是一块彩色方块，
     * 系统按「非单色」处理，最终显示成默认图——用户看到的就不是「XM记账 的图标」。
     */
    private const val SLOT_TICKER = "ticker"
    private const val SLOT_BIG_ICON = "big_icon"
    private const val SLOT_SMALL_ICON = "small_icon"
    private const val SLOT_EXPAND_ICON = "expand_icon"
    private const val SLOT_GLOBAL_LIGHT = "global_light"
    private const val SLOT_GLOBAL_DARK = "global_dark"

    /**
     * 这台机器有没有岛形态。
     *
     * 两个判据取或：系统属性 `persist.sys.feature.island`（OS3 上为真，不依赖读系统设置），
     * 以及焦点协议版本 ≥ 3。只看协议会在部分版本上读成 0，误判成「不支持」而不敢挂参数。
     */
    fun hasIsland(context: Context): Boolean = hasIslandFeature() || runCatching {
        Settings.System.getInt(context.contentResolver, KEY_FOCUS_PROTOCOL, 0) >= 3
    }.getOrDefault(false)

    private fun hasIslandFeature(): Boolean = runCatching {
        val clazz = Class.forName("android.os.SystemProperties")
        val method = clazz.getDeclaredMethod(
            "getBoolean",
            String::class.java,
            Boolean::class.javaPrimitiveType
        )
        method.invoke(null, KEY_ISLAND_FEATURE, false) as? Boolean ?: false
    }.getOrDefault(false)

    /**
     * 把四层参数盖到一条已有通知上，返回同一条对象。
     *
     * 调用方（三类通知）先用 `NotificationCompat` 建好通知，这里只补 extras 与 flags：
     * 渠道、图标、点击意图仍归各自通知管，避免上岛链路另造一套通知配置。
     *
     * @param shortCritical 收起态那一小段文案，一般就是金额
     */
    fun decorate(
        context: Context,
        n: Notification,
        title: String,
        text: String,
        shortCritical: String
    ): Notification {
        val icon = appIcon(context)
        val mono = monoIcon(context)

        n.extras.putAll(
            Bundle().apply {
                putBoolean(KEY_REQUEST_PROMOTED, true)
                putString(KEY_SHORT_CRITICAL, shortCritical)
                putBoolean(KEY_LEGACY, true)
                putInt(KEY_OPERATION, 1)
                putInt(KEY_TEMPLATE, 7)
                putInt(KEY_ISLAND_NOTIFY, 1)
                putInt(KEY_SHOW_NOTIFY, 1)
                putBundle(
                    KEY_ISLAND_DATA,
                    Bundle().apply {
                        putInt(KEY_LEFT_TEMPLATE, 1)
                        putBundle(
                            KEY_LEFT_INFO,
                            Bundle().apply { putParcelable(KEY_LEFT_ICON, icon) }
                        )
                        putBundle(
                            KEY_BASE_INFOS,
                            Bundle().apply {
                                putCharSequence(KEY_BASE_TITLE, title)
                                putCharSequence(KEY_BASE_CONTENT, text)
                                putParcelable(KEY_BASE_ICON, icon)
                            }
                        )
                    }
                )
            }
        )
        n.extras.putBundle(EXTRA_PICS, picsBundle(icon, mono))
        n.extras.putString(EXTRA_PARAM, focusParam(title, text, shortCritical))
        n.flags = n.flags or FLAG_SUPERX
        return n
    }

    /**
     * 装饰 + 投递 + 计时收回，一条龙。
     *
     * 三类通知都走这里，不在各自文件里各写一遍 notify：投递口径必须只有一份，
     * 否则下一次「某个 Agent 顺手清理」又会出现某一类不上岛。
     *
     * @return true = 已投递；false = 没通知权限/没渠道
     */
    fun post(
        context: Context,
        id: Int,
        n: Notification,
        title: String,
        text: String,
        shortCritical: String
    ): Boolean = runCatching {
        val app = context.applicationContext
        // 岛卡片按真机验证过的形态来：ongoing、不自动消失，由我们限时收。
        // （验证过的那条就是 ongoing；autoCancel 的普通通知在部分版本上会被当静态通知处理。）
        n.flags = (n.flags and Notification.FLAG_AUTO_CANCEL.inv()) or Notification.FLAG_ONGOING_EVENT
        decorate(app, n, title, text, shortCritical)
        (app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .notify(id, n)
        main.postDelayed({ runCatching { dismiss(app, id) } }, HOLD_MS)
        true
    }.getOrDefault(false)

    /** 立刻收卡（回到 App、用户点开、或需要腾岛位时）。 */
    fun dismiss(context: Context, id: Int) {
        runCatching {
            (context.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .cancel(id)
        }
    }

    /** Android 16 起「提升通知」是运行时权限；低于 36 不需要。 */
    fun hasPromotedPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 36) return true
        return runCatching {
            context.checkSelfPermission(PERMISSION_PROMOTED) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    fun needsPromotedPermission(context: Context): Boolean = !hasPromotedPermission(context)

    /**
     * 自检：用与生产完全相同的路径发一张样本卡。
     *
     * 设置页「岛自检」按钮调它。之前删掉实验台之后，出了「一个通知都上不了岛」也没法验证——
     * 这个入口就是为了把「能不能测」这件事固定下来。
     *
     * @return 挂上的岛键数量（0 = 代码没跑到；正常 8）；-1 = 没通知权限
     */
    fun selfTest(context: Context): Int {
        val app = context.applicationContext
        if (!TransactionNotify.canPost(app)) return -1
        TransactionNotify.ensureChannel(app)
        val title = "支出 ¥25.00"
        val text = "微信 · 待确认"
        val short = "¥25.00"
        val n = NotificationCompat.Builder(app, TransactionNotify.CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .build()
        val ok = post(app, SELFTEST_ID, n, title, text, short)
        return if (ok) countIslandKeys(n) else 0
    }


    /**
     * 摘掉全部岛参数，退回一条普通通知。
     *
     * 用于「挂参数后被系统吞掉」的兜底重发：只摘 extras 不摘 flag，系统仍会按岛通知解析。
     */
    fun strip(n: Notification) {
        listOf(
            EXTRA_PARAM, EXTRA_PICS, KEY_REQUEST_PROMOTED, KEY_SHORT_CRITICAL,
            KEY_LEGACY, KEY_OPERATION, KEY_TEMPLATE, KEY_ISLAND_NOTIFY, KEY_SHOW_NOTIFY,
            KEY_ISLAND_DATA
        ).forEach { n.extras.remove(it) }
        n.flags = n.flags and FLAG_SUPERX.inv()
    }

    /**
     * 六个槽位按「单色 / 彩色」分开填。
     *
     * - 缩小态胶囊（`small_icon`）、状态栏 ticker、AOD 常亮：只吃单色剪影 → [mono]；
     * - 展开卡左侧图标（`big_icon`）、通知大图（`expand_icon`）、深色背景图（`global_dark`）：给彩色原图标。
     *
     * 值必须是 Icon（Parcelable）；Bitmap 直接塞进 Bundle 系统读不出来。
     */
    private fun picsBundle(color: Icon, mono: Icon): Bundle = Bundle().apply {
        putParcelable(SLOT_TICKER, mono)
        putParcelable(SLOT_BIG_ICON, color)
        putParcelable(SLOT_SMALL_ICON, mono)
        putParcelable(SLOT_EXPAND_ICON, color)
        putParcelable(SLOT_GLOBAL_LIGHT, mono)
        putParcelable(SLOT_GLOBAL_DARK, color)
    }

    /**
     * 焦点参数 payload。
     *
     * 结构：`param_v2 { protocol, business, enableFloat, updatable, ticker, tickerPic,
     * param_island { islandProperty, bigIslandArea { imageTextInfoLeft { picInfo, textInfo }, picInfo },
     * smallIslandArea { picInfo } }, baseInfo {…}, bgInfo {…} }`，
     * 所有 `pic` 值都指向 [picsBundle] 里的槽位名。
     */
    private fun focusParam(title: String, content: String, ticker: String): String =
        JSONObject().apply {
            put("param_v2", JSONObject().apply {
                put("protocol", 1)
                put("business", BUSINESS)
                put("enableFloat", true)
                put("updatable", true)
                put("ticker", ticker)
                put("tickerPic", "ticker")
                put("aodTitle", ticker)
                put("aodPic", "global_light")
                put("param_island", JSONObject().apply {
                    put("islandProperty", 1)
                    put("bigIslandArea", JSONObject().apply {
                        put("imageTextInfoLeft", JSONObject().apply {
                            put("type", 1)
                            put("picInfo", JSONObject().apply {
                                put("type", 1)
                                put("pic", "big_icon")
                            })
                            put("textInfo", JSONObject().apply {
                                put("title", title)
                                put("content", content)
                            })
                        })
                        put("picInfo", JSONObject().apply {
                            put("type", 1)
                            put("pic", "big_icon")
                        })
                    })
                    put("smallIslandArea", JSONObject().apply {
                        put("picInfo", JSONObject().apply {
                            put("type", 1)
                            put("pic", "small_icon")
                        })
                    })
                })
                put("baseInfo", JSONObject().apply {
                    put("type", 2)
                    put("title", title)
                    put("subTitle", content)
                    put("content", content)
                    put("subContent", ticker)
                    put("pic", "expand_icon")
                })
                put("bgInfo", JSONObject().apply {
                    put("type", 2)
                    put("color", "#1C1C1E")
                    put("pic", "global_dark")
                })
            })
        }.toString()

    /**
     * 彩色原图标：直接取桌面图标，不做任何裁切/重绘——「原本的图标」就是它。
     *
     * 取不到时退到自家的 `ic_launcher` 资源，**不许退系统信息图标**：
     * 岛上出现一个「i」比不出现更让人困惑（v0.16.4 之前就是这条退路）。
     */
    private fun appIcon(context: Context): Icon = runCatching {
        val drawable = context.packageManager.getApplicationIcon(context.packageName)
        Icon.createWithBitmap(drawableToBitmap(drawable))
    }.getOrElse {
        Icon.createWithResource(context, R.drawable.ic_launcher)
    }

    /**
     * 单色剪影：给缩小态胶囊、ticker、AOD 用（`ic_island_mono`，与桌面图标同形）。
     *
     * 走资源 Icon 而不是位图：系统自己按胶囊/状态栏配色染色，深色浅色都不会出现「白块」。
     */
    private fun monoIcon(context: Context): Icon =
        Icon.createWithResource(context, R.drawable.ic_island_mono)

    /**
     * 供三类通知设置 `setLargeIcon`：通知本体（下拉通知栏）显示的也是这张原图标，
     * 不要和岛内那张单色剪影混用——通知栏是彩色的，用剪影会显得像别人的通知。
     */
    fun largeIcon(context: Context): Icon = appIcon(context)

    private fun drawableToBitmap(drawable: Drawable): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) return drawable.bitmap
        val w = maxOf(drawable.intrinsicWidth, 96)
        val h = maxOf(drawable.intrinsicHeight, 96)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, w, h)
        drawable.draw(canvas)
        return bmp
    }

    /** 诊断用：这条通知里到底挂上了几个岛键（少一个都说明代码没跑到）。 */
    fun countIslandKeys(n: Notification?): Int {
        val extras = n?.extras ?: return 0
        return listOf(
            KEY_LEGACY, KEY_OPERATION, KEY_TEMPLATE, KEY_ISLAND_NOTIFY, KEY_SHOW_NOTIFY,
            KEY_ISLAND_DATA, EXTRA_PARAM, EXTRA_PICS
        ).count { extras.containsKey(it) }
    }

    /** 低于 Android 16 没有官方提升通道，但仍可走岛参数。 */
    fun hasPromotedChannel(): Boolean = Build.VERSION.SDK_INT >= 36
}
