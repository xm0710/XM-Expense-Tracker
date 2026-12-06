package com.xm.expense

import com.xm.expense.domain.UpdateChecker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {

    // ---------------- 版本号解析 ----------------

    @Test
    fun `正式版排在 beta 之前`() {
        val beta = UpdateChecker.parseVersionCode("v0.2-beta")
        val release = UpdateChecker.parseVersionCode("v0.2")
        assertTrue(release > beta)
    }

    @Test
    fun `alpha 必须低于同版本 beta`() {
        // 旧实现的坑：alpha 落进「正式版」分支拿到 99，装了 alpha 就永远收不到转 beta 的通知
        val alpha = UpdateChecker.parseVersionCode("v0.2-alpha1")
        val beta = UpdateChecker.parseVersionCode("v0.2-beta")
        assertTrue(alpha < beta)
    }

    @Test
    fun `beta 序号参与排序`() {
        assertTrue(
            UpdateChecker.parseVersionCode("v0.2-beta2") > UpdateChecker.parseVersionCode("v0.2-beta1")
        )
    }

    @Test
    fun `补丁位参与排序`() {
        assertTrue(UpdateChecker.parseVersionCode("v0.2.1") > UpdateChecker.parseVersionCode("v0.2"))
    }

    @Test
    fun `解析失败返回负一`() {
        assertEquals(-1, UpdateChecker.parseVersionCode("abc"))
        assertEquals(-1, UpdateChecker.parseVersionCode(""))
        assertEquals(-1, UpdateChecker.parseVersionCode("v0.0.0"))
    }

    @Test
    fun `首版零点一可解析`() {
        assertTrue(UpdateChecker.parseVersionCode("0.1") > 0)
        assertTrue(UpdateChecker.parseVersionCode("v0.1") > 0)
    }

    // ---------------- 通道排序 ----------------

    @Test
    fun `alpha 序号单独比较`() {
        assertTrue(UpdateChecker.channelRank("v0.2-alpha3") > UpdateChecker.channelRank("v0.2-alpha2"))
    }

    @Test
    fun `正式版高于一切同基线通道`() {
        assertTrue(UpdateChecker.channelRank("v0.2") > UpdateChecker.channelRank("v0.2-beta9"))
        assertTrue(UpdateChecker.channelRank("v0.2") > UpdateChecker.channelRank("v0.2-alpha9"))
    }

    @Test
    fun `高基线 alpha 不会被低基线 beta 压过`() {
        assertTrue(UpdateChecker.channelRank("v0.3-alpha1") > UpdateChecker.channelRank("v0.2-beta9"))
    }

    @Test
    fun `不降级`() {
        val remote = UpdateChecker.Release("v0.2-beta", UpdateChecker.parseVersionCode("v0.2-beta"), "u", "")
        assertFalse(UpdateChecker.isUpdateAvailable(remote, 20099, "0.2"))
    }

    @Test
    fun `同版本不提示更新`() {
        val remote = UpdateChecker.Release("v0.1", UpdateChecker.parseVersionCode("v0.1"), "u", "")
        assertFalse(UpdateChecker.isUpdateAvailable(remote, 10099, "0.1"))
    }

    @Test
    fun `新版本提示更新`() {
        val remote = UpdateChecker.Release("v0.2", UpdateChecker.parseVersionCode("v0.2"), "u", "")
        assertTrue(UpdateChecker.isUpdateAvailable(remote, 10099, "0.1"))
    }

    // ---------------- JSON 解析 ----------------

    private fun release(tag: String, prerelease: Boolean = false, apk: Boolean = true) = """
        {
          "tag_name": "$tag",
          "prerelease": $prerelease,
          "body": "本次更新\n<!-- APK SHA-256: ${"a".repeat(64)} -->",
          "assets": [
            ${if (apk) """{"browser_download_url": "https://github.com/x/$tag/app-release-$tag.apk"}""" else ""}
          ]
        }
    """.trimIndent()

    @Test
    fun `解析单条 release`() {
        val r = UpdateChecker.parseRelease(release("v0.2"))!!
        assertEquals("v0.2", r.tagName)
        assertTrue(r.apkUrl.endsWith(".apk"))
        assertEquals("a".repeat(64), r.sha)
    }

    @Test
    fun `没有 apk 附件时地址为空`() {
        val r = UpdateChecker.parseRelease(release("v0.2", apk = false))!!
        assertEquals("", r.apkUrl)
    }

    @Test
    fun `普通通道排除 alpha`() {
        val json = "[${release("v0.3-alpha1", prerelease = true)},${release("v0.2")}]"
        val r = UpdateChecker.pickBest(json)!!
        assertEquals("v0.2", r.tagName)
    }

    @Test
    fun `普通通道取最高的正式版或 beta`() {
        val json = "[${release("v0.2")},${release("v0.3-beta", prerelease = true)}]"
        val r = UpdateChecker.pickBest(json)!!
        assertEquals("v0.3-beta", r.tagName)
    }

    @Test
    fun `开发者通道合流取最高`() {
        val json = "[${release("v0.3-alpha2", prerelease = true)},${release("v0.2")}]"
        val r = UpdateChecker.pickBestAny(json)!!
        assertEquals("v0.3-alpha2", r.tagName)
    }

    @Test
    fun `没有带 apk 的条目返回空`() {
        val json = "[${release("v0.2", apk = false)}]"
        assertNull(UpdateChecker.pickBest(json))
    }

    @Test
    fun `空数组返回空`() {
        assertNull(UpdateChecker.pickBest("[]"))
    }

    // ---------------- 公告清洗 ----------------

    @Test
    fun `展示文本滤掉 sha 校验行`() {
        val notes = "版本号 0.2\n本次更新\n<!-- APK SHA-256: ${"b".repeat(64)} -->\n影响范围"
        val out = UpdateChecker.displayNotes(notes)
        assertFalse(out.contains("SHA-256"))
        assertTrue(out.contains("本次更新"))
    }

    @Test
    fun `弹窗文本删掉一级标题与分隔线`() {
        val notes = "# v0.2\n---\n本次更新\n\n\n\n影响范围"
        val out = UpdateChecker.dialogNotes(notes)
        assertFalse(out.contains("# "))
        assertFalse(out.lines().any { it.trim() == "---" })
        assertFalse(out.contains("\n\n\n"))
        assertTrue(out.contains("本次更新"))
    }

    @Test
    fun `仓库地址锁定为内置值`() {
        assertEquals("xm0710/XM-Expense-Tracker", UpdateChecker.REPO)
        assertTrue(UpdateChecker.apiUrl(UpdateChecker.REPO).contains("releases"))
    }

    @Test
    fun `unicode 转义能正确还原`() {
        val json = """{"tag_name":"v0.2","body":"\u4e2d\u6587\u516c\u544a"}"""
        val r = UpdateChecker.parseRelease(json)
        assertNotNull(r)
        assertTrue(r!!.notes.contains("中文公告"))
    }
}
