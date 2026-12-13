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
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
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
 *
 * ## v0.19.0：左区为什么一直是个圆（真因）
 *
 * 把参考 App 的 `classes.dex` 反汇编逐条读完之后，结论很干脆：
 *
 * - `island.superx.leftTemplate` 参考 App 用的就是 **1**，跟我们一样。
 *   所以 v0.18 的三个模板值「都没有变化」是必然的——这个旋钮根本不是关键，已撤掉。
 * - 关键在**图标类型**：参考 App 六个 `miui.focus.pics` 槽位、
 *   `leftInfo.icon`、`baseInfos.icon` **全都塞同一张位图**
 *   （`Icon.createWithBitmap(...)`，位图来自 `getApplicationIcon` 光栅化）。
 *   它一个资源 Icon 都没给。我们之前给的 `Icon.createWithResource` 被系统当剪影处理，
 *   于是回退成「小图标染色 + 圆底」——就是用户反复看到的那个圆。
 *   v0.16.5「位图 Icon 会被静默丢掉」的结论是错的，当时是别的变量没对齐。
 * - 参考 App 全程**没有** `Notification.setColor`：那个圆底颜色本来就是它自己画的，
 *   我们跟着设 color 只是把回退形态染成墨色而已，属于对着错误现象做修正，已删。
 * - `setLargeIcon` 那边参考 App 给的是 **Bitmap**（被接管那条通知的大图），
 *   不是 Icon；岛卡片右侧那块图就是它。
 *
 * ## v0.20.0：左区还是圆，因为整条通知根本没被当成岛
 *
 * v0.19.0 换成位图之后真机截图**一点没变**，而且卡上是「支出 ¥25.00 / 微信 · 待确认」——
 * 那是通知自己的 title/text，不是我们塞进 `island_data.baseInfos` 的「XM记账 / …：…」。
 * 说明 `notification.superx.*` 与 `island_data` 整包没被采纳，系统走的是**焦点通知**
 * 形态（左区染色圆 + 通知原文 + 右侧大图）。这解释了 v0.16 以来反复看到的那个卡。
 *
 * 真因在 `miui.focus.param` 的 JSON 结构上：参考 App 的 `D2.n.a()` 建的是
 * `param_island.islandProperty = 2`（图文岛）、文字放在 `imageTextInfoRight.textInfo`、
 * 根上还有 `iconTextInfo` 与 `picInfo{pic,picDark}`、`showSmallIcon=false`；
 * 而我们是 `islandProperty = 1`、文字塞在 `imageTextInfoLeft.textInfo`、
 * 多带了 `protocol`/`business`/`bgInfo`。结构不对 → 不是岛。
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
     * 岛卡片在头顶停多久——**v0.29.2 起不再写死**。
     *
     * 以前是常量 20 秒，想调只能改代码重新出包；现在读设置页那个「超级岛停留」，
     * 取值见 [com.xm.expense.data.Prefs.islandHoldSec]（默认 [DEFAULT_HOLD_SEC]）。
     *
     * 卡片是 ongoing（划不掉、点一下也不会自己消失），所以必须由我们收：
     * 记账只是提醒不是实时活动，到时候就腾出岛位，别把状态栏当自家横幅用。
     */
    fun holdMs(context: Context): Long =
        runCatching { com.xm.expense.data.Prefs(context).islandHoldSec }
            .getOrDefault(DEFAULT_HOLD_SEC) * 1000L

    /** 默认停留秒数，与 [com.xm.expense.data.Prefs.DEFAULT_ISLAND_HOLD_SEC] 同值。 */
    const val DEFAULT_HOLD_SEC = 20

    /** 设置页给的四个档位；越界值由 [Prefs.islandHoldSec] 兜住。 */
    val HOLD_SEC_OPTIONS = intArrayOf(10, 15, 20, 30)

    /** 自检用的通知 id：与三类业务 id（4301/4302/4202）都不冲突，不会顶掉真实记录。 */
    const val SELFTEST_ID = 4397

    /**
     * 左区模板值。
     *
     * 参考 App 就是 1（反汇编直接读到 `putInt("island.superx.leftTemplate", 1)`），
     * 且 v0.18 在真机上试过 1/2/3 三个值都没有任何变化——这不是旋钮，别再动它。
     */
    const val DEFAULT_LEFT_TEMPLATE = 1

    /**
     * 递进岛的图最多 96px 见方。
     *
     * 参考 App 光栅化应用图标后也会拿 96 做上限：位图 Icon 一旦过大，
     * 系统侧要么缩得很糊，要么干脆不认。这里照抄这个上限。
     */
    const val ICON_MAX_PX = 96

    private val main = Handler(Looper.getMainLooper())

    private const val KEY_FOCUS_PROTOCOL = "notification_focus_protocol"
    private const val KEY_ISLAND_FEATURE = "persist.sys.feature.island"

    /** 位图缓存：同一张应用图标在一次进程里只光栅化一次（按目标边长分开存）。 */
    private val iconCache = HashMap<Int, Bitmap>()

    /**
     * 图上六个标准槽位（焦点参数 JSON 里的 `pic` 直接写这些名字）。
     *
     * v0.19.0 起六个槽位**全部塞同一张位图**（应用图标），与参考 App 完全一致。
     * v0.16.4 那套「ticker/AOD 给单色剪影、其余给彩色资源」的分工是在
     * 「资源 Icon 才能被读」这个错误前提上推出来的，已作废。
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
        shortCritical: String,
        leftTemplate: Int = DEFAULT_LEFT_TEMPLATE
    ): Notification {
        // 左区、岛内、六个图片槽位用的是同一张位图——参考 App 就是这么给的，
        // 位图 Icon 是唯一能让左区显示「应用图标」而不是「染色圆」的形态。
        val icon = icon(context)

        // 岛上的排版照参考图来：**第一行是应用名，第二行才是「标题：正文」**。
        // 通知栏里仍然是「支出 ¥25.00 / 余额…」——两处的读者不一样：
        // 通知栏是竖着读的一条消息，岛上是一张卡片，需要先回答「谁在说话」。
        val appName = runCatching { context.getString(R.string.app_name) }
            .getOrDefault("XM记账")
        val islandTitle = appName
        val islandText = if (text.isBlank()) title else "$title：$text"

        // v0.25.0：先申请提升通知，再往对象上贴参数——recoverBuilder 会新建对象，
        // 参数贴在旧对象上等于白贴，所以顺序不能反。
        val out = promoteOngoing(context, n)
        out.extras.putAll(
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
                        putInt(KEY_LEFT_TEMPLATE, leftTemplate)
                        putBundle(
                            KEY_LEFT_INFO,
                            Bundle().apply { putParcelable(KEY_LEFT_ICON, icon) }
                        )
                        putBundle(
                            KEY_BASE_INFOS,
                            Bundle().apply {
                                putCharSequence(KEY_BASE_TITLE, islandTitle)
                                putCharSequence(KEY_BASE_CONTENT, islandText)
                                putParcelable(KEY_BASE_ICON, icon)
                            }
                        )
                    }
                )
            }
        )
        out.extras.putBundle(EXTRA_PICS, picsBundle(icon))
        out.extras.putString(EXTRA_PARAM, focusParam(islandTitle, islandText, shortCritical))
        out.flags = out.flags or FLAG_SUPERX
        // 重建出的是新对象时，把同一份参数也贴回入参：
        // 自检要数岛键个数，数的是调用方手里那条通知，不能让两份对不上。
        if (out !== n) {
            n.extras.putAll(out.extras)
            n.flags = out.flags
        }
        return out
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
        shortCritical: String,
        leftTemplate: Int = DEFAULT_LEFT_TEMPLATE
    ): Boolean = runCatching {
        val app = context.applicationContext
        // 岛卡片按真机验证过的形态来：ongoing、不自动消失，由我们限时收。
        // （验证过的那条就是 ongoing；autoCancel 的普通通知在部分版本上会被当静态通知处理。）
        n.flags = (n.flags and Notification.FLAG_AUTO_CANCEL.inv()) or Notification.FLAG_ONGOING_EVENT
        // decorate 可能返回**另一个对象**（提升通知要 recoverBuilder 重新 build），
        // 所以必须用它去 notify，不能还用入参。
        val out = decorate(app, n, title, text, shortCritical, leftTemplate)
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        // v0.23.0：照参考 App 的路子——挂参数前把小米服务框架的出网掐掉 0.7 秒，
        // 让开放平台的 APP_ID 鉴权请求发不出去，SystemUI 才肯按本地参数排岛。
        // 掐网失败（没装/没授权 Shizuku）时照常发普通通知，不影响提醒。
        val blocked = XmsfGate.block()
        try {
            if (blocked) android.os.SystemClock.sleep(XmsfGate.SETTLE_MS)
            // v0.26.0：优先用 specialUse 前台服务发（参考 App 就是从
            // ResidentIslandNotificationService 里 startForeground 的）。
            // 服务起不来就退回普通 notify，提醒不许丢。
            if (!IslandPostService.post(app, id, out)) nm.notify(id, out)
        } finally {
            if (blocked) main.postDelayed({ runCatching { XmsfGate.restore() } }, XmsfGate.RESTORE_DELAY_MS)
        }
        main.postDelayed({ runCatching { dismiss(app, id) } }, holdMs(app))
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

    /** 掐网闸门的一句话状态，给设置页「岛自检」回话用。 */
    fun gateNote(): String = XmsfGate.describe()

    /** 最近一次提升通知申请的结果，给设置页「岛自检」回话用。 */
    fun promoteNote(): String = lastPromote

    /** 最近一次提升通知申请的结果，自检时摊开给人看（null = 还没跑过）。 */
    @Volatile
    var lastPromote: String = "还没发过卡"
        private set

    /**
     * 造通知的统一入口。
     *
     * 三类通知与自检卡都从这里出，避免哪天某一处又漏挂东西。
     * 提升通知的申请**不在这里**——`NotificationCompat.Builder`（core 1.13.1）内部
     * 根本没有平台 Builder 字段（已用 javap 核对：只有 `mNotification`/`mSmallIcon` 等），
     * 拿 `mBuilder` 反射只会抛 NoSuchFieldException 被静默吞掉。真正的申请见 [promoteOngoing]。
     */
    fun newBuilder(context: Context, channel: String): NotificationCompat.Builder =
        NotificationCompat.Builder(context, channel)

    /**
     * 把一条已经建好的通知改造成「提升通知」（promoted ongoing）。
     *
     * v0.25.0：Android 16 的超级岛认的是系统提升通知，必须真的调
     * `Notification.Builder.setRequestPromotedOngoing(true)`——参考 App 的 dex 里就是这么反射调的。
     *
     * compat 的 Builder 里没有平台 Builder，所以走官方后门 `Notification.Builder.recoverBuilder`：
     * 拿回平台 Builder → 反射打上申请 → 重新 build。拿不到/调不通就原样返回，
     * 上不了岛也不能让通知发不出去。
     *
     * 返回值可能是**另一个对象**（recoverBuilder 重新 build 出来的），调用方必须拿它去 notify。
     *
     * v0.26.0：`setRequestPromotedOngoing` 在 android-35/36 的平台 jar 里都**没有**，
     * 直接写编译就报 Unresolved reference（实测两次）。它属 API 37，只能走反射。
     */
    private fun promoteOngoing(context: Context, n: Notification): Notification {
        val rebuilt = runCatching {
            val builder = Notification.Builder.recoverBuilder(context, n)
            builder.javaClass
                .getMethod("setRequestPromotedOngoing", Boolean::class.javaPrimitiveType)
                .invoke(builder, true)
            // v0.29.0：让系统自己收卡，而不是只靠我们那条 postDelayed。
            //
            // 岛卡是 ongoing + promoted 的，`NotificationManager.cancel` 在某些
            // HyperOS 版本上会被 SystemUI 当成「用户划掉」而拒绝，于是卡片一直挂在岛上。
            // `setTimeoutAfter` 是**系统侧**的到期时间，进程被杀也照样生效——
            // 这是「弹一会儿就退」唯一可靠的落点。我们的 cancel 保留，双保险。
            //
            // v0.29.2：时长改读设置项，和本地 cancel、前台服务摘除延时用同一个数。
            if (Build.VERSION.SDK_INT >= 26) builder.setTimeoutAfter(holdMs(context))
            builder.build()
        }
        return rebuilt.fold(
            onSuccess = { out ->
                lastPromote = "已申请提升（SDK ${Build.VERSION.SDK_INT}，目标 " +
                    "${context.applicationInfo.targetSdkVersion}）"
                out
            },
            onFailure = { e ->
                lastPromote = "没申请上：${e.javaClass.simpleName} ${e.message ?: ""}".trim()
                n
            }
        )
    }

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
        val n = sampleNotification(app)
        val ok = post(app, SELFTEST_ID, n, title, text, short)
        return if (ok) countIslandKeys(n) else 0
    }

    /**
     * 自检那张卡用到的通知本体。
     *
     * 单独抽出来是为了能测：卡上要能点开 App（`setContentIntent`），
     * 也**不许**再挂大图；小图标就是应用图标本身的位图（用户要的「app 的图标」）。
     */
    internal fun sampleNotification(context: Context): Notification {
        val title = "支出 ¥25.00"
        val text = "微信 · 待确认"
        return PromotedIsland.newBuilder(context, TransactionNotify.CHANNEL)
            .setSmallIcon(notifyIcon(context))
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(TransactionNotify.openApp(context, SELFTEST_ID))
            .build()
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
     * 六个槽位全部填同一张位图。
     *
     * 值必须是 Icon（Parcelable）；Bitmap 直接塞进 Bundle 系统读不出来。
     */
    private fun picsBundle(icon: Icon): Bundle = Bundle().apply {
        putParcelable(SLOT_TICKER, icon)
        putParcelable(SLOT_BIG_ICON, icon)
        putParcelable(SLOT_SMALL_ICON, icon)
        putParcelable(SLOT_EXPAND_ICON, icon)
        putParcelable(SLOT_GLOBAL_LIGHT, icon)
        putParcelable(SLOT_GLOBAL_DARK, icon)
    }

    /**
     * 焦点参数 payload。
     *
     * v0.20.0 起**逐字段照抄**参考 App（`D2.n.a()`，dex 偏移 0x0e7884–0x0e7ada），
     * 结构是：`{"param_v2": { ticker, tickerPic, showSmallIcon, updatable, enableFloat,
     * islandFirstFloat, baseInfo{type,title,content},
     * iconTextInfo{title,content,animIconInfo{type,src}},
     * picInfo{type,pic,picDark},
     * param_island{islandProperty, bigIslandArea{imageTextInfoLeft{type,picInfo{type,pic}},
     * imageTextInfoRight{type,textInfo{title,content}}}, smallIslandArea{picInfo{type,pic}}} }}`
     *
     * 以前那份是我们自己拼的：`islandProperty` 写成 1、把文字塞进 `imageTextInfoLeft.textInfo`、
     * 多了 `protocol` / `business` / `bgInfo`、少了 `iconTextInfo` / `picInfo` / `showSmallIcon`。
     * 结构不对，系统就整条不认岛，退回「焦点通知」形态——左区一个染色圆、中间直接用
     * 通知自带的标题正文、右侧一张大图，正是 v0.16~v0.19 一直看到的那个卡。
     */
    private fun focusParam(title: String, content: String, ticker: String): String =
        JSONObject().apply {
            put("param_v2", JSONObject().apply {
                put("ticker", ticker)
                put("tickerPic", SLOT_TICKER)
                // 左区已经给了应用图标盘，顶部再挂一颗小图标就重复了
                put("showSmallIcon", false)
                put("updatable", true)
                put("enableFloat", true)
                put("islandFirstFloat", true)
                put("baseInfo", JSONObject().apply {
                    put("type", 2)
                    put("title", title)
                    put("content", content)
                })
                put("iconTextInfo", JSONObject().apply {
                    put("title", title)
                    put("content", content)
                    put("animIconInfo", JSONObject().apply {
                        put("type", 0)
                        put("src", SLOT_EXPAND_ICON)
                    })
                })
                put("picInfo", JSONObject().apply {
                    put("type", 1)
                    put("pic", SLOT_GLOBAL_LIGHT)
                    put("picDark", SLOT_GLOBAL_DARK)
                })
                put("param_island", JSONObject().apply {
                    // 2 = 图文岛（1 是纯图标岛）。参考 App 用的就是 2。
                    put("islandProperty", 2)
                    put("bigIslandArea", JSONObject().apply {
                        put("imageTextInfoLeft", JSONObject().apply {
                            put("type", 1)
                            put("picInfo", JSONObject().apply {
                                put("type", 1)
                                put("pic", SLOT_BIG_ICON)
                            })
                        })
                        put("imageTextInfoRight", JSONObject().apply {
                            put("type", 3)
                            put("textInfo", JSONObject().apply {
                                put("title", title)
                                put("content", content)
                            })
                        })
                    })
                    put("smallIslandArea", JSONObject().apply {
                        put("picInfo", JSONObject().apply {
                            put("type", 1)
                            put("pic", SLOT_SMALL_ICON)
                        })
                    })
                })
            })
        }.toString()

    /**
     * 岛内/左区/通知小图标统一用的图标：应用图标**位图**（`Icon.createWithBitmap`）。
     *
     * 为什么必须是位图：参考 App 全链路只给位图 Icon，能出「左边一块应用图标」的卡；
     * 我们之前给资源 Icon（`ic_notify` 那三条白杠），系统把它当剪影、回退成「染色圆」，
     * 用户看到的就是「没有 app 的图标」。v0.22.0 起 `setSmallIcon` 也走这里。
     * 取不到应用图标时退回资源 Icon——宁可形状不对，也别让整条通知缺图标。
     */
    fun icon(context: Context): Icon =
        appIconBitmap(context, ICON_MAX_PX)
            ?.let { Icon.createWithBitmap(it) }
            ?: Icon.createWithResource(context, R.drawable.ic_launcher)

    /**
     * 通知小图标用的同款应用图标位图。
     *
     * `NotificationCompat.Builder.setSmallIcon` 只吃 [IconCompat]，不吃 `android.graphics.drawable.Icon`，
     * 所以这里另开一个入口；两者取的是同一张位图，岛里和通知栏上是同一颗图标。
     */
    fun notifyIcon(context: Context): IconCompat =
        appIconBitmap(context, ICON_MAX_PX)
            ?.let { IconCompat.createWithBitmap(it) }
            ?: IconCompat.createWithResource(context, R.drawable.ic_launcher)

    /**
     * 把应用图标光栅化成位图，长边不超过 [maxPx]。
     *
     * 与参考 App 的做法一致：`PackageManager.getApplicationIcon` → 画到 Bitmap，
     * 超过上限就等比缩小。按边长缓存，一次记账只算一次。
     *
     * 注意：这里**不再**提供 `setLargeIcon` 用的那张大图。v0.21.0 起通知不再挂大图——
     * 用户要的是「左边一个应用图标，右边空着」，那块大图原来就是 `largeIcon` 画出来的。
     */
    fun appIconBitmap(context: Context, maxPx: Int): Bitmap? {
        iconCache[maxPx]?.let { return it }
        val app = context.applicationContext
        val drawable = runCatching { app.packageManager.getApplicationIcon(app.applicationInfo) }
            .getOrNull()
            // 拿不到系统给的应用图标时，退回我们自己的矢量桌标——仍然是位图，
            // 不能退回资源 Icon：那正是左区变成染色圆的原因。
            ?: runCatching { ContextCompat.getDrawable(app, R.drawable.ic_launcher) }.getOrNull()
            ?: return null
        val raw = runCatching { drawableToBitmap(drawable, maxPx) }.getOrNull() ?: return null
        val side = maxOf(raw.width, raw.height)
        val scaled = if (side > maxPx && side > 0) {
            val k = maxPx.toFloat() / side
            runCatching {
                Bitmap.createScaledBitmap(
                    raw,
                    maxOf(1, (raw.width * k).toInt()),
                    maxOf(1, (raw.height * k).toInt()),
                    true
                )
            }.getOrDefault(raw)
        } else {
            raw
        }
        iconCache[maxPx] = scaled
        return scaled
    }

    /** Drawable → Bitmap；`BitmapDrawable` 直接取原图，矢量按固有尺寸画一张。 */
    private fun drawableToBitmap(drawable: Drawable, fallbackPx: Int): Bitmap {
        (drawable as? BitmapDrawable)?.bitmap?.let { return it }
        val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: fallbackPx
        val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: fallbackPx
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, w, h)
        drawable.draw(canvas)
        return bitmap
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
