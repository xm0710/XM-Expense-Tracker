package com.xm.expense

import com.xm.expense.domain.UpdateChecker
import com.xm.expense.util.UpdateDownloader
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * 「检查更新」的结果分流。
 *
 * 这一组守的是一个真实会误导用户的错：网络失败被当成「已是最新版本」。
 * 国内直连 api.github.com 经常超时，如果两种情况都提示一句话，
 * 用户会以为自己的版本已经到顶，永远收不到更新。
 *
 * 服务端用裸 ServerSocket 手写：Android 单测的 classpath 里没有
 * com.sun.net.httpserver，引它连编译都过不去。
 */
class UpdateCheckTest {

    /** 只回一个固定响应的极简 HTTP/1.1 服务，够 HttpURLConnection 用。 */
    private class TinyServer(private val code: Int, private val body: String) {
        private val socket = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = socket.localPort
        private val worker = Thread {
            while (!socket.isClosed) {
                runCatching {
                    socket.accept().use { conn ->
                        conn.soTimeout = 3000
                        val reader = conn.getInputStream().bufferedReader()
                        // 把请求头读干净，否则客户端可能收不到响应就被 RST
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val payload = body.toByteArray(Charsets.UTF_8)
                        val head = "HTTP/1.1 $code X\r\n" +
                            "Content-Type: application/json; charset=utf-8\r\n" +
                            "Content-Length: ${payload.size}\r\n" +
                            "Connection: close\r\n\r\n"
                        conn.getOutputStream().let { out ->
                            out.write(head.toByteArray(Charsets.UTF_8))
                            out.write(payload)
                            out.flush()
                        }
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        fun stop() {
            runCatching { socket.close() }
        }
    }

    private fun <T> withServer(code: Int, body: String, block: (String) -> T): T {
        val server = TinyServer(code, body)
        return try {
            block("http://127.0.0.1:${server.port}/releases")
        } finally {
            server.stop()
        }
    }

    private fun releaseJson(tag: String, apk: String? = "https://example.com/app.apk") = buildString {
        append("[{\"tag_name\":\"$tag\",\"body\":\"说明\",\"assets\":[")
        if (apk != null) append("{\"browser_download_url\":\"$apk\"}")
        append("]}]")
    }

    private fun check(url: String, localCode: Int = 5, localTag: String = "0.5") =
        runBlocking {
            UpdateDownloader.check(
                repo = "xm0710/XM-Expense-Tracker",
                localCode = localCode,
                prefs = null,
                localTag = localTag,
                apiUrlOverride = url
            )
        }

    // ---------- 有更新 ----------

    @Test
    fun `远端版本更高时报可更新`() {
        val out = withServer(200, releaseJson("v0.5.1")) { check(it) }
        assertTrue("应识别为新版本，实际 $out", out is UpdateDownloader.CheckOutcome.Update)
        assertEquals("v0.5.1", (out as UpdateDownloader.CheckOutcome.Update).release.tagName)
    }

    // ---------- 没有更新（真的没有） ----------

    @Test
    fun `远端同版本报已是最新`() {
        val out = withServer(200, releaseJson("v0.5")) { check(it) }
        assertEquals(UpdateDownloader.CheckOutcome.UpToDate, out)
    }

    @Test
    fun `远端比本机旧报已是最新`() {
        val out = withServer(200, releaseJson("v0.4")) { check(it) }
        assertEquals(UpdateDownloader.CheckOutcome.UpToDate, out)
    }

    @Test
    fun `Release 列表为空报已是最新`() {
        val out = withServer(200, "[]") { check(it) }
        assertEquals(UpdateDownloader.CheckOutcome.UpToDate, out)
    }

    @Test
    fun `Release 没有 APK 附件时不算更新`() {
        // 只有源码包、还没挂 APK 的 Release，不能让用户点进一个下不了的版本
        val out = withServer(200, releaseJson("v0.6", apk = null)) { check(it) }
        assertEquals(UpdateDownloader.CheckOutcome.UpToDate, out)
    }

    // ---------- 请求失败（绝不能说「已是最新」） ----------

    @Test
    fun `服务端 500 报检查失败而不是已是最新`() {
        val out = withServer(500, "boom") { check(it) }
        assertTrue("500 必须是 Failed，实际 $out", out is UpdateDownloader.CheckOutcome.Failed)
        assertTrue((out as UpdateDownloader.CheckOutcome.Failed).reason.contains("500"))
    }

    @Test
    fun `服务端 403 报检查失败`() {
        val out = withServer(403, "{}") { check(it) }
        assertTrue(out is UpdateDownloader.CheckOutcome.Failed)
    }

    @Test
    fun `空响应体报检查失败`() {
        val out = withServer(200, "") { check(it) }
        assertTrue("空响应不能当成「没有新版本」，实际 $out", out is UpdateDownloader.CheckOutcome.Failed)
    }

    @Test
    fun `连不上端口报检查失败`() {
        // 127.0.0.1:1 上不会有服务，连接立即被拒
        val out = check("http://127.0.0.1:1/releases")
        assertTrue("连接失败必须是 Failed，实际 $out", out is UpdateDownloader.CheckOutcome.Failed)
    }

    // ---------- 失败原因文案 ----------

    @Test
    fun `失败原因按异常类型区分`() {
        val dns = UpdateDownloader.describeFailure(UnknownHostException("api.github.com"))
        val timeout = UpdateDownloader.describeFailure(SocketTimeoutException("timeout"))
        val ssl = UpdateDownloader.describeFailure(SSLException("handshake"))
        val io = UpdateDownloader.describeFailure(IOException("reset"))

        assertTrue("DNS 失败要提域名解析：$dns", dns.contains("域名解析"))
        assertTrue("超时要单独说：$timeout", timeout.contains("超时"))
        assertTrue("SSL 失败要单独说：$ssl", ssl.contains("安全连接"))
        assertTrue("IO 中断要有说法：$io", io.contains("网络中断"))

        // 三条文案必须互不相同，否则分流就白做了
        val all = listOf(dns, timeout, ssl, io)
        assertEquals("失败原因不该有重复文案", all.size, all.toSet().size)
    }

    @Test
    fun `未知异常也给得出人话`() {
        val msg = UpdateDownloader.describeFailure(IllegalStateException("???"))
        assertTrue(msg.contains("检查更新失败"))
    }

    // ---------- 真实发布响应 ----------

    /**
     * 用 CI 实际产出的响应形状跑一遍。
     *
     * 守两件事：
     *  ① 本机 0.5 能识别出 v0.5.1（版本比较不能失灵）；
     *  ② 发布工作流把 SHA-256 写在 HTML 注释里，App 端必须仍能取到——
     *     取不到就成了「sha 为空 → 跳过校验」，等于下载了什么就装什么。
     */
    @Test
    fun `真实发布响应能被解析出更新与校验值`() {
        val body = "# v0.5.1 变更说明\\n\\n修复：检查更新把网络失败说成已是最新。\\n\\n## 一、修复\\n\\n说明文字。"
        val json = """[{"tag_name":"v0.5.1","prerelease":false,"draft":false,""" +
            """"body":"$body\\n\\n<!-- APK SHA-256: de32668dba19d511e44ec9bdb89072d83b44dcd559bc10fc9dd553de4e01db37 -->\\n",""" +
            """"assets":[{"name":"app-release-v0.5.1.apk","size":11170516,""" +
            """"browser_download_url":"https://github.com/xm0710/XM-Expense-Tracker/releases/download/v0.5.1/app-release-v0.5.1.apk"}]}]"""

        val r = UpdateChecker.pickBest(json) ?: error("真实响应必须能被解析出来")
        assertEquals("v0.5.1", r.tagName)
        assertTrue("本机 0.5 必须能识别 v0.5.1", UpdateChecker.isUpdateAvailable(r, 5, "0.5"))
        assertEquals(
            "de32668dba19d511e44ec9bdb89072d83b44dcd559bc10fc9dd553de4e01db37",
            r.sha
        )
        assertTrue("下载地址要指向 apk", r.apkUrl.endsWith(".apk"))
    }
}
