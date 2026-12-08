package com.xm.expense.util.island

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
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
import org.json.JSONObject

/**
 * 「超级岛 · superx」通道 —— 逆向 `灵动蓝盒`（com.lingdonglanhe.cjd 1.7.1）后复刻的投递层。
 *
 * ## 为什么值得再试一次
 *
 * v0.13.1~v0.13.8 的焦点参数路线，在这台机器上参数挂得上（`focusType=PARAMS`）、
 * 图片包也塞了、退后台也不渲染。但那只用到了**旧协议**（`miui.focus.param` + `miui.focus.pics`）。
 *
 * 把灵动蓝盒的 `MiuiGlowTester`（它给用户做的「岛自检」入口）反汇编出来后发现，
 * 它在旧协议之外还多挂了整整一层澎湃 OS 3/4 的**新协议**，并且在 Android 16 上走
 * **官方 promoted 通道**。这几样我们一样都没做过：
 *
 * 1. `notification.superx.*` 一组整型开关（`template=7`、`islandNotify=1`、`showNotify=1`、
 *    `operation=1`、`legacy=true`）——这是「这条通知要占岛」的显式声明，旧协议里没有。
 * 2. `island_data` Bundle：`island.superx.leftTemplate=1`、
 *    `island.superx.leftInfo.icon`（左图标）、`island.superx.baseInfos.title/content/icon`
 *    （岛内正文）——岛上的文案从这里取，而不是只从 `param_island` 的 JSON 里取。
 * 3. `android.shortCriticalText` + 反射 `setShortCriticalText`：Android 16 的实况短文案。
 * 4. `android.requestPromotedOngoing=true` + 反射 `setRequestPromotedOngoing(true)`：
 *    Android 16 的「提升常驻通知」，需要 `POST_PROMOTED_NOTIFICATIONS` 权限。
 * 5. flags 额外置 `0x00040000`（灵动蓝盒的 `flags |= 0x00040002`）。
 * 6. `miui.focus.pics` 的键名用的是 `ticker / big_icon / small_icon / expand_icon /
 *    global_light / global_dark`，JSON 里的 `pic` 字段直接引用这些键名。
 *
 * 换句话说：旧协议我们全对了，缺的是「新版岛协议声明 + Android 16 官方提升通道」这两层。
 *
 * ## 现状（v0.13.13 起）
 *
 * 真机已验证：4397「灵动复刻」与 4398「灵动·前台服务」都上岛，4399「媒体+superx」不上岛换肤
 * （皮肤由 MediaStyle 决定）。→ 进程内 notify 就够，不必伪装播放器、也不必常驻前台服务。
 *
 * 生产因此改走本通道：[BudgetIsland]（4301）/ [CaptureIsland]（4302）都走 [post]；
 * [MediaIsland] 只作回滚保留，正常路径不再引用（守卫强制）。
 */
object SuperxIsland {

    const val CHANNEL = "xm_island_superx"

    // —— 旧协议（焦点参数） ——
    const val EXTRA_PARAM = "miui.focus.param"
    const val EXTRA_PICS = "miui.focus.pics"

    // —— Android 16 官方提升通知 ——
    const val KEY_REQUEST_PROMOTED = "android.requestPromotedOngoing"
    const val KEY_SHORT_CRITICAL = "android.shortCriticalText"
    const val PERMISSION_PROMOTED = "android.permission.POST_PROMOTED_NOTIFICATIONS"
    const val REQUEST_CODE_PROMOTED = 4108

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

    /** 灵动蓝盒给这条通知额外置的位（0x2 是 ONGOING，0x40000 是它自己加的岛位）。 */
    const val FLAG_SUPERX = 0x00040000

    /** 岛卡片在头顶停多久：记账是提醒不是实时活动，20 秒后必须腾出岛位。 */
    const val HOLD_MS = 20_000L

    private val main = Handler(Looper.getMainLooper())

    /**
     * 每个 id 当前挂着的那条「到点收」任务。
     *
     * 必须按 id 记住并互相顶掉：收支卡与待确认卡都用固定 id，连续记账时同一 id 会被刷新，
     * 若只 postDelayed 不撤旧的，第二笔会在「第一笔的 20 秒」到点时被提前收走——
     * 表现为「刚记完第二笔，卡片一闪就没了」。
     */
    private val dismissals = HashMap<Int, Runnable>()

    /** 图上六个标准槽位，JSON 里的 `pic` 直接写这些名字。 */
    private val PIC_SLOTS = listOf(
        "ticker", "big_icon", "small_icon", "expand_icon", "global_light", "global_dark"
    )

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = nm(context) ?: return
        if (nm.getNotificationChannel(CHANNEL) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "记账岛卡片（superx）", NotificationManager.IMPORTANCE_HIGH)
                .apply {
                    description = "记账回执与待确认卡片；到点自动收，回到 App 立刻收"
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                }
        )
    }

    private fun nm(context: Context): NotificationManager? =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager

    fun canPost(context: Context): Boolean = runCatching {
        androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()
    }.getOrDefault(false)

    /** Android 16 的「提升通知」权限给没给。低于 36 一律算「不适用」。 */
    fun promotedGranted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 36) return false
        return runCatching {
            context.checkSelfPermission(PERMISSION_PROMOTED) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    /**
     * 申请「提升通知」。Android 16 把它做成了运行时权限，
     * 不弹框就只能靠系统设置里手动开——实验台留一个按钮，省得去翻设置。
     */
    fun requestPromoted(activity: Activity): String {
        if (Build.VERSION.SDK_INT < 36) return "提升通知：本机 SDK=${Build.VERSION.SDK_INT}，需要 36"
        if (promotedGranted(activity)) return "提升通知：已授权，直接跑「灵动复刻」"
        return runCatching {
            activity.requestPermissions(arrayOf(PERMISSION_PROMOTED), REQUEST_CODE_PROMOTED)
            "提升通知：已弹框，允许后再跑「灵动复刻」"
        }.getOrElse { "提升通知：弹框失败（${it.message ?: it.javaClass.simpleName}），去系统设置手动开" }
    }

    /**
     * 推一条 superx 岛卡片。
     *
     * @param shortCritical 实况位短文案（岛收起时状态栏显示的那一小段），一般就是金额
     */
    fun post(
        context: Context,
        id: Int,
        title: String,
        text: String,
        shortCritical: String,
        contentIntent: PendingIntent? = null
    ): Boolean = runCatching {
        val app = context.applicationContext
        if (!canPost(app)) return false
        ensureChannel(app)
        val n = build(app, title, text, shortCritical, contentIntent)
        nm(app)?.notify(id, n) ?: return false
        scheduleDismiss(app, id)
        true
    }.getOrDefault(false)

    /** 手动收摊（用户点开卡片、回到 App、或需要立刻腾出岛位时）。 */
    fun dismiss(context: Context, id: Int) {
        val app = context.applicationContext
        // 先撤掉这一轮的定时任务：手动收过之后，20 秒后的旧任务不该再跑一遍。
        val pending = synchronized(dismissals) { dismissals.remove(id) }
        if (pending != null) main.removeCallbacks(pending)
        runCatching { nm(app)?.cancel(id) }
    }

    /**
     * 到点自动收：岛卡片是 ongoing（不能划掉），不收就一直占着岛位。
     * 记账只是提醒，不是实时活动，[HOLD_MS] 之后必须腾地方。
     *
     * 同一 id 重发时先把上一轮的定时任务撤掉，保证「最后一笔」拿到完整的停留时间。
     */
    private fun scheduleDismiss(app: Context, id: Int) {
        val task = Runnable { runCatching { dismiss(app, id) } }
        val previous = synchronized(dismissals) { dismissals.put(id, task) }
        if (previous != null) main.removeCallbacks(previous)
        main.postDelayed(task, HOLD_MS)
    }

    /** 单独暴露出来，实验台要先看「建出来的通知里到底有几个 superx 键」。 */
    fun build(
        context: Context,
        title: String,
        text: String,
        shortCritical: String,
        contentIntent: PendingIntent?
    ): Notification {
        val app = context.applicationContext
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(app, CHANNEL)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(app)
        }
        builder
            .setSmallIcon(android.R.drawable.ic_menu_recent_history)
            .setContentTitle(title)
            .setContentText(text)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setShowWhen(false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        if (contentIntent != null) builder.setContentIntent(contentIntent)

        // 编译期是 compileSdk 35，这两个方法在 android.jar 里不存在，只能反射；
        // 真机是 Android 16 时它们才真的存在（灵动蓝盒也是同样的做法）。
        if (Build.VERSION.SDK_INT >= 36) {
            runCatching {
                builder.javaClass
                    .getMethod("setShortCriticalText", String::class.java)
                    .invoke(builder, shortCritical)
            }
            runCatching {
                builder.javaClass
                    .getMethod("setRequestPromotedOngoing", Boolean::class.javaPrimitiveType)
                    .invoke(builder, true)
            }
        }

        val n = builder.build()
        return decorate(n, title, text, shortCritical, appIcon(app))
    }

    /**
     * 把三层 extras 盖到任意一条通知上。
     *
     * 独立成函数是为了两条新实验：
     *  - 4398：由**前台服务**发（灵动蓝盒的岛上卡片就是一个常驻 FGS 的通知）；
     *  - 4399：盖在**媒体通知**上，看能不能把「播放器皮肤」换成账单卡。
     */
    fun decorate(
        n: Notification,
        title: String,
        text: String,
        shortCritical: String,
        icon: Icon
    ): Notification {
        // extras：旧协议 + 官方提升 + 新协议开关，三层一起挂，缺一层系统就不认。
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
        n.extras.putBundle(EXTRA_PICS, picsBundle(icon))
        n.extras.putString(EXTRA_PARAM, focusParam(title, text, shortCritical))

        // 0x2 = FLAG_ONGOING_EVENT（setOngoing 已给），0x40000 是灵动蓝盒额外加的岛位。
        n.flags = n.flags or FLAG_SUPERX
        return n
    }

    /** 六个标准槽位，值必须是 Icon（Parcelable）；Bitmap 塞进 Bundle 系统读不出来。 */
    private fun picsBundle(icon: Icon): Bundle = Bundle().apply {
        PIC_SLOTS.forEach { putParcelable(it, icon) }
    }

    /**
     * 焦点参数 payload。
     *
     * 结构与 HyperBridge 的 RAW_PARAM_V2 / 灵动蓝盒的 `D2.n.a()` 一致：
     * `param_v2 { protocol, business, enableFloat, updatable, ticker, tickerPic,
     *  param_island { islandProperty, bigIslandArea { imageTextInfoLeft { picInfo, textInfo }, picInfo },
     *  smallIslandArea { picInfo } }, baseInfo {…}, bgInfo {…} }`
     * 所有 `pic` 值都指向 [picsBundle] 里的槽位名。
     */
    private fun focusParam(title: String, content: String, ticker: String): String =
        JSONObject().apply {
            put("param_v2", JSONObject().apply {
                put("protocol", 1)
                put("business", "expense_tracker")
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

    private fun appIcon(context: Context): Icon = runCatching {
        val drawable = context.packageManager.getApplicationIcon(context.packageName)
        Icon.createWithBitmap(drawableToBitmap(drawable))
    }.getOrElse {
        Icon.createWithResource(context, android.R.drawable.ic_menu_info_details)
    }

    /** 给外部（媒体叠加、前台服务）复用的应用图标。 */
    fun iconFor(context: Context): Icon = appIcon(context)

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

    /** 诊断用：这条通知里到底挂上了几个 superx 键（少一个都说明代码没跑到）。 */
    fun countSuperxKeys(n: Notification?): Int {
        val extras = n?.extras ?: return 0
        var hit = 0
        listOf(
            KEY_LEGACY, KEY_OPERATION, KEY_TEMPLATE, KEY_ISLAND_NOTIFY, KEY_SHOW_NOTIFY,
            KEY_ISLAND_DATA, EXTRA_PARAM, EXTRA_PICS
        ).forEach { if (extras.containsKey(it)) hit++ }
        return hit
    }

    /** 供设置页/实验台展示的一句话状态。 */
    fun describe(context: Context): String {
        val promoted = when {
            Build.VERSION.SDK_INT < 36 -> "SDK ${Build.VERSION.SDK_INT}，无官方提升通道"
            promotedGranted(context) -> "提升通知已授权"
            else -> "提升通知未授权"
        }
        return "superx 通道：$promoted｜渠道 ${CHANNEL}｜岛数据 6 键 + 图 6 槽"
    }
}
