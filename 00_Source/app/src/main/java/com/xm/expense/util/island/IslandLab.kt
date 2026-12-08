package com.xm.expense.util.island

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import androidx.core.app.NotificationCompat
import com.xm.expense.util.FocusNotification

/**
 * 岛链路实验台：四条通道各发一条，用排除法定位「到底卡在哪一层」。
 *
 * 为什么需要它：v0.13.1~v0.13.3 连着三轮都是「改了 → 真机没反应 → 只能猜」，
 * 而 SystemUI 不渲染胶囊时是**静默降级**，不报错、不留日志。与其继续猜参数格式，
 * 不如把四条可能通道分别打一发：
 *
 * 1. [postStandard] 基线：普通通知。证明通知服务本身是通的。
 * 2. [postFocus] 焦点参数：掐网 + `miui.focus.param`。验证我们这一套投递有没有进 extras、有没有被吞。
 * 3. [postMedia] 媒体：真 MediaSession + MediaStyle。验证「罗马媒体通道」要不要合法播放态。
 * 4. [postPromoted] 官方实况：Android 16 的 `setShortCriticalText`（Promoted Notifications）。验证官方通道。
 * 5. [dumpExtras] 兜底取证：root 下 `dumpsys notification --noredact` 抓本包通知，看 extras 到底带没带。
 *
 * 这些实验都只发测试通知，不碰账本数据；id 段 4391~4394 与业务通知（4301/4302/4202）完全分开。
 */
object IslandLab {

    const val CHANNEL = "xm_island_lab"

    private const val ID_STANDARD = 4391
    private const val ID_FOCUS = 4392
    private const val ID_MEDIA = 4393
    private const val ID_PROMOTED = 4394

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

    private fun base(context: Context, title: String, text: String) =
        NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)

    /** 1) 基线 */
    fun postStandard(context: Context): String {
        val app = context.applicationContext
        ensureChannel(app)
        val n = base(app, "基线通知", "如果这条都看不到，问题不在岛，在通知权限/渠道").build()
        val ok = runCatching { nm(app)?.notify(ID_STANDARD, n); true }.getOrDefault(false)
        return "基线：投递=$ok（看通知栏有没有这条）"
    }

    /**
     * 2) 焦点参数：走生产同一条链路（掐网 → 挂参数 → notify → 复查）。
     *
     * 关键不是「能不能发出去」，而是「发出去之后还在不在」：被吞掉就是鉴权/白名单没过。
     */
    fun postFocus(context: Context): String {
        val app = context.applicationContext
        ensureChannel(app)
        val n = base(app, "焦点参数实验", "上岛成功的话，这里会变成一个胶囊").build()
        val ok = IslandPoster.post(app, ID_FOCUS, n) {
            FocusNotification.buildPayload("XM记账 · 实验", "支出 ¥25.00", "XM记账")
        }
        Thread.sleep(700)
        val active = runCatching { nm(app)?.activeNotifications?.firstOrNull { it.id == ID_FOCUS } }.getOrNull()
        val alive = active != null
        val hasParam = active?.notification?.extras?.containsKey(FocusNotification.EXTRA_KEY) ?: false
        return buildString {
            append("焦点：投递=").append(ok)
            append("｜通知还在=").append(alive)
            append("｜extras 有参数=").append(hasParam)
            append("｜后端=").append(XmsfGate.lastBackend ?: "未成功")
            if (XmsfGate.lastError.isNotBlank()) append("｜失败=").append(XmsfGate.lastError)
        }
    }

    /**
     * 3) 媒体通道：真起一个 MediaSession 并把播放态置为 PLAYING。
     *
     * 只是给通知套 MediaStyle 而没有活跃 session，系统会判定「不是播放类」，直接不渲染。
     */
    fun postMedia(context: Context): String {
        val app = context.applicationContext
        ensureChannel(app)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return "媒体：需要 Android 8.0 以上才能建带渠道的 MediaStyle"
        }
        val session = runCatching {
            mediaSession ?: MediaSession(app, "XM记账实验").also {
                it.setPlaybackState(
                    PlaybackState.Builder()
                        .setState(PlaybackState.STATE_PLAYING, 0L, 1f)
                        .build()
                )
                it.isActive = true
                mediaSession = it
            }
        }.getOrNull() ?: return "媒体：MediaSession 创建失败，这台机器可能不支持"

        val n = Notification.Builder(app, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("媒体通道实验")
            .setContentText("XM记账 · 测试音轨")
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken))
            .build()

        val ok = runCatching { nm(app)?.notify(ID_MEDIA, n); true }.getOrDefault(false)
        Thread.sleep(500)
        val alive = runCatching {
            nm(app)?.activeNotifications?.any { it.id == ID_MEDIA } ?: false
        }.getOrDefault(false)
        return "媒体：投递=$ok｜通知还在=$alive（播放态已置 PLAYING）"
    }

    /**
     * 4) 官方实况（Android 16 / API 36 的 Promoted Notifications）。
     *
     * 用反射调 `setShortCriticalText`：项目 compileSdk 35，编不过这个方法，
     * 但真机若是 Android 16 就存在。这条能上岛说明「官方通道」可用，不必再折腾私有协议。
     */
    fun postPromoted(context: Context): String {
        val app = context.applicationContext
        ensureChannel(app)
        if (Build.VERSION.SDK_INT < 36) {
            return "官方实况：本机 SDK=${Build.VERSION.SDK_INT}，需要 36（Android 16）才有"
        }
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
     * 5) 取证：root 下把本包通知的 extras 抓出来。
     *
     * 这是唯一能回答「参数到底有没有进 extras」的手段——界面上看不出来，日志里也没有。
     */
    fun dumpExtras(context: Context): String {
        val app = context.applicationContext
        val pkg = app.packageName
        val cmd = "dumpsys notification --noredact | grep -A 30 '$pkg' | head -80"
        val out = RootShell.run(cmd)
            ?: return "抓取失败：${RootShell.lastError}"
        if (out.isBlank()) return "抓取到空内容：通知可能已经消失，先发一条再抓"
        return out.trim().take(1800)
    }
}
