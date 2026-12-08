package com.xm.expense.util.island

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import androidx.core.app.NotificationCompat
import com.xm.expense.util.FocusNotification
import org.json.JSONObject

/**
 * 岛链路实验台：几条通道各发一条，用排除法定位「到底卡在哪一层」。
 *
 * v0.13.4 真机回传的 root dumpsys 暴露了两件此前完全看不到的事：
 *
 * 1. 实验通知被系统自动分组了：flags 同时有 `GROUP_SUMMARY|AUTOGROUP_SUMMARY|SILENT`。
 *    同包同时存在多条通知时，AOSP 会自动生成一条聚合 summary，并把子通知标成 SILENT；
 *    SILENT 的通知不参与 heads-up / 焦点 / 实况渲染 → 于是「全都没上岛」。
 *    → v0.13.5 起每次实验前先清场（撤掉 4391~4395 并等 SystemUI 拆组）。
 * 2. `focusType=null`，抓到的 extras 里根本没有 `miui.focus.param`。
 *    但抓到的极可能只是被折叠出来的聚合 summary（summary 不带子通知 extras）。
 *    → 抓取改成「三问」：参数在库里有几条、focusType 分布、本包每条通知的 flags。
 *
 * 媒体那条是唯一正反馈：能上岛，只是延迟约一分钟 —— 说明这台 ROM 的岛对媒体路线是开着的。
 */
object IslandLab {

    const val CHANNEL = "xm_island_lab"

    private const val ID_STANDARD = 4391
    private const val ID_FOCUS = 4392
    private const val ID_MEDIA = 4393
    private const val ID_PROMOTED = 4394
    private const val ID_GROUPED = 4395
    private const val ID_FOCUS_FULL = 4396

    /** v0.13.11：复刻灵动蓝盒的 superx 新协议 + Android 16 官方提升通道。 */
    private const val ID_SUPERX = 4397

    /** v0.13.12：把同一条 superx 卡片改成「前台服务通知」发。 */
    private const val ID_SUPERX_FGS = 4398

    /** v0.13.12：给已经能上岛的媒体通知再盖一层 superx，看能不能换掉播放器皮肤。 */
    private const val ID_MEDIA_SUPERX = 4399

    private val LAB_IDS = intArrayOf(
        ID_STANDARD, ID_FOCUS, ID_MEDIA, ID_PROMOTED, ID_GROUPED, ID_FOCUS_FULL, ID_SUPERX,
        ID_SUPERX_FGS, ID_MEDIA_SUPERX
    )

    /** 媒体实验必须保住 session 引用，token 失效就不算播放类了。 */
    private var mediaSession: MediaSession? = null

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = nm(context) ?: return
        if (nm.getNotificationChannel(CHANNEL) != null) return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL,
                "上岛实验台",
                NotificationManager.IMPORTANCE_HIGH
            ).apply { description = "只在设置页手动触发，不会自动弹" }
        )
    }

    private fun nm(context: Context): NotificationManager? =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager

    /**
     * 清场：把上一次实验的通知全撤掉再等 350ms。
     *
     * v0.13.5 的核心修复。dumpsys 已证明同包多条通知会被 AUTOGROUP 打成
     * `SILENT|GROUP_SUMMARY`，而 SILENT 的通知 SystemUI 一律按静态通知处理，不上岛不弹胶囊。
     * 测试时人是一条一条点的，但上一条不清掉，就永远测不出真实结果。
     */
    private fun clearLab(context: Context) {
        val nm = nm(context) ?: return
        runCatching { com.xm.expense.service.IslandProbeService.stop(context) }
        LAB_IDS.forEach { runCatching { nm.cancel(it) } }
        Thread.sleep(350)
    }

    private fun base(context: Context, title: String, text: String) =
        NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)

    /** 1) 基线：证明通知服务本身通不通。 */
    fun postStandard(context: Context): String {
        val app = context.applicationContext
        ensureChannel(app)
        clearLab(app)
        val n = base(app, "基线通知", "如果这条都看不到，问题不在岛，在通知权限/渠道").build()
        val ok = runCatching { nm(app)?.notify(ID_STANDARD, n); true }.getOrDefault(false)
        return "基线：投递=$ok（清场后只留这一条，看通知栏）"
    }

    /**
     * 2) 焦点参数：走生产同一条链路（掐网 → 挂 miui.focus.param → notify → 复查）。
     *
     * 重点不是「发出去了没」，而是「还在不在、参数在不在」：被吞=鉴权没过；
     * 有参数但没胶囊=参数格式或白名单。
     */
    fun postFocus(context: Context): String {
        val app = context.applicationContext
        ensureChannel(app)
        clearLab(app)
        val n = base(app, "焦点参数实验", "上岛成功的话，这里会变成一个胶囊").build()
        val ok = IslandPoster.post(app, ID_FOCUS, n) {
            FocusNotification.buildPayload("XM记账 · 实验", "支出 ¥25.00", "XM记账")
        }
        Thread.sleep(700)
        val active = runCatching { nm(app)?.activeNotifications?.firstOrNull { it.id == ID_FOCUS } }.getOrNull()
        val alive = active != null
        val hasParam = active?.notification?.extras?.containsKey(FocusNotification.EXTRA_KEY) ?: false
        val flags = active?.notification?.flags
        // 自动取证：用户很容易「先发别的再抓」，顺序一错 A 段就归零。这里发完立刻数一次。
        val autoCount = if (RootShell.available()) {
            RootShell.run("dumpsys notification --noredact | grep -c 'miui.focus.param'", allowNonZero = true)?.trim()
        } else null
        return buildString {
            append("焦点：投递=").append(ok)
            append("｜通知还在=").append(alive)
            append("｜extras 有参数=").append(hasParam)
            append("｜flags=").append(flags)
            append("｜全库带参数=").append(autoCount ?: "无 root")
            append("｜后端=").append(XmsfGate.lastBackend ?: "未成功")
            if (XmsfGate.lastError.isNotBlank()) append("｜失败=").append(XmsfGate.lastError)
        }
    }

    /**
     * 2b) 焦点·完整：把 kit 模板里的字段和图片全补齐再发一次。
     *
     * 为什么要这一条：v0.13.6 的真机 dump 已经证明 `focusType=PARAMS`——系统**读到并解析了**我们的参数，
     * 但没渲染胶囊。对照 HyperBridge 实际使用的 RAW_PARAM_V2 模板后，我们那份 payload 缺了：
     * `enableFloat` / `updatable` / `tickerPic` / `aodPic` / 各处 `picInfo` / `bgInfo`，
     * 以及 extras 里的 `miui.focus.pics` Bundle（值必须是 `android.graphics.drawable.Icon`）。
     *
     * 换句话说：参数这条路已经通了，缺的是「画出来的素材」。这一条就是验证这个判断。
     */
    fun postFocusFull(context: Context): String {
        val app = context.applicationContext
        ensureChannel(app)
        clearLab(app)
        val n = base(app, "焦点·完整实验", "补齐字段与图片后的原生岛卡片")
            .setLargeIcon(appIcon(app))
            .build()
        // pics 必须在 notify 之前塞进 extras，且值类型是 Icon，不是 Bitmap
        runCatching { n.extras.putBundle("miui.focus.pics", picsBundle(app)) }
        val ok = IslandPoster.post(app, ID_FOCUS_FULL, n) {
            fullFocusPayload("支出 ¥25.00", "微信 · 待确认")
        }
        Thread.sleep(700)
        val active = runCatching {
            nm(app)?.activeNotifications?.firstOrNull { it.id == ID_FOCUS_FULL }
        }.getOrNull()
        val alive = active != null
        val hasParam = active?.notification?.extras?.containsKey(FocusNotification.EXTRA_KEY) ?: false
        val hasPics = active?.notification?.extras?.containsKey("miui.focus.pics") ?: false
        return "焦点·完整：投递=$ok｜还在=$alive｜有参数=$hasParam｜有图片包=$hasPics" +
            "｜后端=${XmsfGate.lastBackend ?: "未成功"}" +
            (if (XmsfGate.lastError.isNotBlank()) "｜失败=${XmsfGate.lastError}" else "")
    }

    /** 对齐 HyperBridge RAW_PARAM_V2 模板的完整 payload。 */
    private fun fullFocusPayload(title: String, content: String): String = JSONObject().apply {
        put("param_v2", JSONObject().apply {
            put("protocol", 1)
            put("business", "expense_tracker")
            put("enableFloat", true)
            put("updatable", true)
            put("ticker", title)
            put("tickerPic", "miui.focus.pic_imageText")
            put("aodTitle", "XM记账")
            put("aodPic", "miui.focus.pic_imageText")
            put("param_island", JSONObject().apply {
                put("islandProperty", 1)
                put("bigIslandArea", JSONObject().apply {
                    put("imageTextInfoLeft", JSONObject().apply {
                        put("type", 1)
                        put("picInfo", JSONObject().apply {
                            put("type", 1)
                            put("pic", "miui.focus.pic_imageText")
                        })
                        put("textInfo", JSONObject().apply {
                            put("title", title)
                            put("content", content)
                        })
                    })
                    put("picInfo", JSONObject().apply {
                        put("type", 1)
                        put("pic", "miui.focus.pic_imageText")
                    })
                })
                put("smallIslandArea", JSONObject().apply {
                    put("picInfo", JSONObject().apply {
                        put("type", 1)
                        put("pic", "miui.focus.pic_imageText")
                    })
                })
            })
            put("baseInfo", JSONObject().apply {
                put("type", 2)
                put("title", "XM记账")
                put("subTitle", title)
                put("content", "待确认")
                put("subContent", content)
                put("pic", "miui.focus.pic_imageText")
            })
            put("bgInfo", JSONObject().apply {
                put("type", 2)
                put("color", "#1C1C1E")
                put("pic", "miui.focus.pic_imageText")
            })
        })
    }.toString()

    /**
     * 图片包：值必须是 Icon（Parcelable），Bitmap 不行。
     *
     * v0.13.11 更正槽位名：逆向灵动蓝盒发现它对外的键是
     * `ticker / big_icon / small_icon / expand_icon / global_light / global_dark`，
     * JSON 里的 `pic` 字段直接引用这些名字；此前用的 `miui.focus.pic_*` 是 HyperBridge
     * 的自命名，两者都能被解析，但先按主流写法对齐。
     */
    private fun picsBundle(context: Context): android.os.Bundle {
        val icon = appIcon(context)
        return android.os.Bundle().apply {
            listOf("ticker", "big_icon", "small_icon", "expand_icon", "global_light", "global_dark")
                .forEach { putParcelable(it, icon) }
            putParcelable("miui.focus.pic_imageText", icon)
            putParcelable("miui.focus.pic_large_icon", icon)
            putParcelable("miui.focus.pic_app_icon", icon)
            putParcelable("miui.focus.pic_sender_avatar", icon)
        }
    }

    private fun appIcon(context: Context): android.graphics.drawable.Icon = runCatching {
        val drawable = context.packageManager.getApplicationIcon(context.packageName)
        android.graphics.drawable.Icon.createWithBitmap(drawableToBitmap(drawable))
    }.getOrElse {
        android.graphics.drawable.Icon.createWithResource(context, android.R.drawable.ic_menu_info_details)
    }

    private fun drawableToBitmap(drawable: android.graphics.drawable.Drawable): android.graphics.Bitmap {
        if (drawable is android.graphics.drawable.BitmapDrawable && drawable.bitmap != null) {
            return drawable.bitmap
        }
        val w = maxOf(drawable.intrinsicWidth, 96)
        val h = maxOf(drawable.intrinsicHeight, 96)
        val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        drawable.setBounds(0, 0, w, h)
        drawable.draw(canvas)
        return bmp
    }

    /**
     * 2c) 焦点·完整·退后台：把「补全版焦点」和「退后台」两个条件叠起来。
     *
     * 媒体那条已经证明过：**同一个 App 在前台时，SystemUI 不给出岛**（上滑退出立刻出）。
     * 焦点卡大概同一套逻辑——你是在设置页里点按钮，本 App 正在前台，
     * 那么 4392 / 4396 全都「focusType=PARAMS 但不画」就完全说得通：
     * 参数、图片、字段都对，只是系统不想在你自己脸上弹自己的岛。
     *
     * 这一条是最后一块拼图：发完 2.5 秒自动退到桌面，你只需要回桌面看一眼。
     */
    fun postFocusFullRetreat(context: Context): String {
        val app = context.applicationContext
        val verdict = postFocusFull(app)
        val activity = activityOf(app) ?: activityOf(context)
        if (activity == null) return "$verdict｜找不到 Activity，请手动上滑退出再看"
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            runCatching { activity.moveTaskToBack(true) }
        }, 2500)
        return "$verdict｜2.5 秒后自动退到桌面，请回桌面看岛"
    }

    /**
     * 2d) 灵动复刻：把第三方 App（灵动蓝盒 1.7.1）那套「能出岛」的完整挂法照搬一次。
     *
     * 它比我们此前所有的尝试都多了三层，缺一层系统就不认（详见 [SuperxIsland] 类注释）：
     *  - `notification.superx.*` 新协议开关（template=7 / islandNotify=1 / showNotify=1）；
     *  - `island_data` 包（左图标 + baseInfos 标题正文图标）；
     *  - Android 16 官方提升通道（`android.requestPromotedOngoing` + 反射
     *    `setRequestPromotedOngoing(true)` + `android.shortCriticalText`）。
     *
     * 返回值把「系统到底收到了什么」一起报出来：键数、flags、提升权限、全库参数条数、
     * focusType。这样一次点击就能分清是「没挂上」还是「挂上了但不画」。
     */
    fun postSuperx(context: Context): String {
        val app = context.applicationContext
        ensureChannel(app)
        SuperxIsland.ensureChannel(app)
        clearLab(app)
        val title = "支出 ¥25.00"
        val text = "微信 · 待确认"
        val short = "¥25.00"
        val n = SuperxIsland.build(app, title, text, short, null)
        val ok = runCatching { nm(app)?.notify(ID_SUPERX, n); true }.getOrDefault(false)
        val keys = SuperxIsland.countSuperxKeys(n)
        Thread.sleep(700)
        val active = runCatching {
            nm(app)?.activeNotifications?.firstOrNull { it.id == ID_SUPERX }
        }.getOrNull()
        val alive = active != null
        val flags = active?.notification?.flags
        val a = if (RootShell.available()) RootShell.run("dumpsys notification --noredact | grep -c 'miui.focus.param'", allowNonZero = true)?.trim() else null
        val focus = if (RootShell.available()) {
            RootShell.run(
                "dumpsys notification --noredact | grep -A 6 'pkg=$app.packageName' | grep -o 'focusType=[^ ]*' | sort | uniq -c",
                allowNonZero = true
            )?.trim()
        } else null
        val promoted = when {
            Build.VERSION.SDK_INT < 36 -> "SDK ${Build.VERSION.SDK_INT} 无提升通道"
            SuperxIsland.promotedGranted(app) -> "提升通知已授权"
            else -> "提升通知未授权（先点「授权提升通知」）"
        }
        return buildString {
            append("灵动复刻：投递=").append(ok)
            append("｜还在=").append(alive)
            append("｜superx 键=").append(keys).append("/8")
            append("｜flags=").append(flags)
            append("｜").append(promoted)
            append("｜全库参数=").append(a ?: "无 root")
            append("｜focusType=").append(focus?.ifBlank { "无" } ?: "无 root")
        }
    }

    /** 申请 Android 16 的「提升通知」权限（运行时权限，不授权官方通道走不通）。 */
    fun requestPromoted(context: Context): String {
        val activity = activityOf(context)
            ?: return "提升通知：拿不到 Activity，请去系统设置手动授予"
        return SuperxIsland.requestPromoted(activity)
    }

    /**
     * 2e) 灵动复刻·前台服务版（4398）。
     *
     * 用户反馈「通知形状变了但没上岛」——说明 extras 确实被系统认了、样式变了，
     * 但没占岛。剩下最大的架构差异就是这个：灵动蓝盒那条卡片是**常驻前台服务**的通知，
     * 而我们的通知一直是「进程里 notify 一下」。澎湃的岛更像实时活动位，可能只收 FGS 的通知。
     */
    fun postSuperxService(context: Context): String {
        val app = context.applicationContext
        ensureChannel(app)
        SuperxIsland.ensureChannel(app)
        clearLab(app)
        com.xm.expense.service.IslandProbeService.start(app)
        Thread.sleep(1_500)
        val active = runCatching {
            nm(app)?.activeNotifications?.firstOrNull { it.id == com.xm.expense.service.IslandProbeService.ID }
        }.getOrNull()
        val alive = active != null
        val keys = SuperxIsland.countSuperxKeys(active?.notification)
        val flags = active?.notification?.flags
        val a = if (RootShell.available()) RootShell.run("dumpsys notification --noredact | grep -c 'miui.focus.param'", allowNonZero = true)?.trim() else null
        return "灵动复刻·前台服务：投递=${alive}｜superx 键=$keys/8｜flags=$flags｜全库参数=${a ?: "无 root"}" +
            "（12 秒后自动摘掉，回桌面看岛）"
    }

    /**
     * 2f) 媒体 + superx 叠加（4399）。
     *
     * 媒体通道是已经能出岛的路，只是在岛上是个「播放器」。如果把 superx 的三层盖到媒体通知上，
     * 系统要么给一张账单卡（成），要么仍按播放器画（说明岛皮肤由 media style 决定，盖不动）。
     */
    fun postMediaSuperx(context: Context): String {
        val app = context.applicationContext
        ensureChannel(app)
        SuperxIsland.ensureChannel(app)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return "媒体+superx：需要 Android 8.0 以上"
        clearLab(app)
        val session = labSession(app) ?: return "媒体+superx：MediaSession 创建失败"
        runCatching {
            session.setPlaybackState(
                PlaybackState.Builder()
                    .setState(PlaybackState.STATE_PLAYING, System.currentTimeMillis(), 1f)
                    .build()
            )
            session.isActive = true
        }
        val n = Notification.Builder(app, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("支出 ¥25.00")
            .setContentText("微信 · 待确认")
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setShowWhen(false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken))
            .build()
        SuperxIsland.decorate(n, "支出 ¥25.00", "微信 · 待确认", "¥25.00", SuperxIsland.iconFor(app))
        val ok = runCatching { nm(app)?.notify(ID_MEDIA_SUPERX, n); true }.getOrDefault(false)
        Thread.sleep(600)
        val keys = SuperxIsland.countSuperxKeys(
            runCatching { nm(app)?.activeNotifications?.firstOrNull { it.id == ID_MEDIA_SUPERX }?.notification }.getOrNull()
        )
        return "媒体+superx：投递=$ok｜superx 键=$keys/8（岛上若是账单卡就成，仍是播放器就说明皮肤由 MediaStyle 决定）"
    }

    /** 实验用的 MediaSession：复用同一个，token 失效就重建。 */
    private fun labSession(app: Context): MediaSession? = runCatching {
        mediaSession ?: MediaSession(app, "XM记账实验").also {
            it.setFlags(
                MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or
                    MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS
            )
            it.setMetadata(
                MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, "XM记账 · 实验音轨")
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, "XM记账")
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, 600_000L)
                    .build()
            )
            it.setPlaybackState(
                PlaybackState.Builder()
                    .setState(PlaybackState.STATE_PLAYING, 0L, 1f)
                    .build()
            )
            it.isActive = true
            mediaSession = it
        }
    }.getOrNull()

    /** 3) 媒体通道：真起 MediaSession（metadata + 播放态 + 媒体键 flag）再发 MediaStyle。
     *
     * v0.13.4 只置了 PLAYING，没给 metadata、没置 flag、没有 ongoing，
     * 结果延迟约一分钟才上岛 —— 很像系统在等「这条到底是不是在播」。
     * 这里把该给的都给齐：metadata、HANDLES_MEDIA_BUTTONS、HANDLES_TRANSPORT_CONTROLS、ongoing。
     */
    fun postMedia(context: Context): String {
        val app = context.applicationContext
        ensureChannel(app)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return "媒体：需要 Android 8.0 以上才能建带渠道的 MediaStyle"
        }
        clearLab(app)
        val session = runCatching {
            mediaSession ?: MediaSession(app, "XM记账实验").also {
                it.setFlags(
                    MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or
                        MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS
                )
                it.setMetadata(
                    MediaMetadata.Builder()
                        .putString(MediaMetadata.METADATA_KEY_TITLE, "XM记账 · 实验音轨")
                        .putString(MediaMetadata.METADATA_KEY_ARTIST, "XM记账")
                        .putLong(MediaMetadata.METADATA_KEY_DURATION, 600_000L)
                        .build()
                )
                it.setPlaybackState(
                    PlaybackState.Builder()
                        .setState(PlaybackState.STATE_PLAYING, 0L, 1f)
                        .build()
                )
                it.isActive = true
                mediaSession = it
            }
        }.getOrNull() ?: return "媒体：MediaSession 创建失败，这台机器可能不支持"

        runCatching {
            session.setPlaybackState(
                PlaybackState.Builder()
                    .setState(PlaybackState.STATE_PLAYING, System.currentTimeMillis(), 1f)
                    .build()
            )
            session.isActive = true
        }

        val n = Notification.Builder(app, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("媒体通道实验")
            .setContentText("XM记账 · 测试音轨")
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setShowWhen(false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken))
            .build()

        val ok = runCatching { nm(app)?.notify(ID_MEDIA, n); true }.getOrDefault(false)
        Thread.sleep(500)
        val alive = runCatching {
            nm(app)?.activeNotifications?.any { it.id == ID_MEDIA } ?: false
        }.getOrDefault(false)
        return "媒体：投递=$ok｜通知还在=$alive（metadata + 播放态 + 媒体键 flag 已齐）"
    }

    /**
     * 4) 官方实况（Android 16 / API 36 的 Promoted Notifications）。
     *
     * 反射调 `setShortCriticalText`：项目 compileSdk 35 编不过这个方法，真机若是 16 就存在。
     * 这条能上岛说明官方通道可用，不必再折腾私有协议。
     */
    fun postPromoted(context: Context): String {
        val app = context.applicationContext
        ensureChannel(app)
        if (Build.VERSION.SDK_INT < 36) {
            return "官方实况：本机 SDK=${Build.VERSION.SDK_INT}，需要 36（Android 16）才有"
        }
        clearLab(app)
        val builder = Notification.Builder(app, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentTitle("官方实况实验")
            .setContentText("若支持，这里会出现在状态栏胶囊/实况位")
        val err = runCatching {
            val m = builder.javaClass.getMethod("setShortCriticalText", String::class.java)
            m.invoke(builder, "¥25.00 待确认")
            null
        }.getOrElse { it.message ?: it.javaClass.simpleName }
        if (err != null) return "官方实况：setShortCriticalText 调不通（$err）"
        val ok = runCatching { nm(app)?.notify(ID_PROMOTED, builder.build()); true }.getOrDefault(false)
        return "官方实况：投递=$ok（SDK ${Build.VERSION.SDK_INT}）"
    }

    /**
     * 5) 防聚合：显式给独立 group key，看系统还会不会强塞 AUTOGROUP_SUMMARY|SILENT。
     *
     * 这一步是给生产路径铺路。若 flags 变干净，那 4301 收支 / 4302 待确认 同时存在时
     * 也能各自上岛，不会再被打成 SILENT；若反而被隐藏，就说明只能靠「只留一条」。
     */
    fun postGrouped(context: Context): String {
        val app = context.applicationContext
        ensureChannel(app)
        clearLab(app)
        val n = base(app, "防聚合实验", "带独立 group key 的单条通知").apply {
            setGroup("xm_lab_solo")
            setGroupSummary(false)
        }.build()
        val ok = runCatching { nm(app)?.notify(ID_GROUPED, n); true }.getOrDefault(false)
        Thread.sleep(500)
        val flags = nm(app)?.activeNotifications?.firstOrNull { it.id == ID_GROUPED }?.notification?.flags
        val silent = flags != null && flags and Notification.FLAG_ONLY_ALERT_ONCE != 0
        return "防聚合：投递=$ok｜flags=$flags（ONLY_ALERT_ONCE=$silent，发完点「抓 extras」看还有没有 AUTOGROUP_SUMMARY）"
    }

    /** 6) 系统判定：这台 ROM 认不认岛、认不认焦点通知。 */
    fun systemVerdict(context: Context): String {
        val app = context.applicationContext
        val feature = runCatching { FocusNotification.hasIslandFeature() }.getOrDefault(false)
        val island = runCatching { FocusNotification.hasIsland(app) }.getOrDefault(false)
        val focus = runCatching { FocusNotification.canShowFocus(app) }.getOrDefault(false)
        return "系统判定：island 特性=$feature｜hasIsland=$island｜canShowFocus=$focus" +
            if (!focus) "（canShowFocus=false = 焦点通道关死，只能走媒体/官方）" else ""
    }

    /**
     * 7) 三问取证（root）。
     *
     * 上一版只 grep 一个片段，抓到的恰好是被 AUTOGROUP 折叠出来的 summary，
     * 于是看到 extras 干净、focusType=null，很容易误判成「参数没挂上」。
     * 现在分三问，各一条命令，避免再被聚合 summary 带偏：
     *   A. 全库有几条通知带 miui.focus.param（>0 = 参数确实挂进去了）
     *   B. 系统给这些通知判的 focusType（null = 根本没当焦点通知）
     *   C. 本包每条通知的 flags（看 AUTOGROUP_SUMMARY / SILENT 还在不在）
     */
    fun dumpExtras(context: Context): String {
        val app = context.applicationContext
        val pkg = app.packageName
        if (!RootShell.available()) return "抓取失败：没有 root（${RootShell.lastError}）"

        // allowNonZero：grep -c 数到 0 时退出码是 1，但那个「0」正是最关键的答案，
        // 不能当失败处理——v0.13.5 就是在这里整段中断，白丢两轮数据。
        val a = RootShell.run("dumpsys notification --noredact | grep -c 'miui.focus.param'", allowNonZero = true)
        val b = RootShell.run(
            "dumpsys notification --noredact | grep -o 'focusType=[^ ]*' | sort | uniq -c",
            allowNonZero = true
        )
        val c = RootShell.run(
            "dumpsys notification --noredact | grep -A 8 'pkg=$pkg' | grep -E 'id=|flags=|channel=' | head -24",
            allowNonZero = true
        )
        return buildString {
            append("A 参数计数：全库 ").append(a?.trim() ?: "读取失败")
            append(" 条通知带 miui.focus.param\n")
            append("B focusType 分布：\n").append(b?.trim()?.ifBlank { "（一条都没有）" } ?: "读取失败").append("\n")
            append("C 本包通知：\n").append(c?.trim()?.ifBlank { "（本包当前没有活跃通知）" } ?: "读取失败")
        }.take(1800)
    }

    /**
     * 8) 媒体·退后台：发完自动把 App 退到后台。
     *
     * 这一条来自真机最关键的一次观察：媒体通知在 App 前台时怎么都不上岛，
     * 手一上滑退出进程，岛立刻就出来了。
     * 换句话说 SystemUI 对**前台应用**的媒体通知是刻意不展示的——它怕打断你正在用的界面，
     * 只有判定「你在后台播放」时才把媒体岛拉起来。
     *
     * 对我们反而是好消息：捕获支付通知的那一刻，XM记账本来就该在后台。
     * 所以这条实验必须在后台做，前台测多少次都是错的。
     */
    fun postMediaRetreat(context: Context): String {
        val app = context.applicationContext
        val verdict = postMedia(app)
        val activity = activityOf(app) ?: activityOf(context)
        if (activity == null) return "$verdict｜但找不到 Activity，无法自动退后台，请手动上滑"
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            runCatching { activity.moveTaskToBack(true) }
        }, 2500)
        return "$verdict｜2.5 秒后自动退到后台，请在桌面/通知栏看岛（前台不展示是正常的）"
    }

    private fun activityOf(context: Context): android.app.Activity? {
        var c: Context? = context
        while (c is android.content.ContextWrapper) {
            if (c is android.app.Activity) return c
            c = c.baseContext
        }
        return null
    }
}
