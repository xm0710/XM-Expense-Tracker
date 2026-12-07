package com.xm.expense.domain

/**
 * 线上更新纯逻辑（不依赖 Android，可 JVM 单测）。
 * 解析 GitHub Releases 的 JSON，提取版本号与 APK 下载地址。
 *
 * 机制与 XM-Habit 一致：App 平时零联网，只在用户点「检查更新」或启动时的
 * 节流自动检查里访问 GitHub API；数据本身从不离开本机。
 */
object UpdateChecker {

    data class Release(
        val tagName: String,
        val versionCode: Int,
        val apkUrl: String,
        val notes: String,
        /** APK 的 SHA-256（发布工作流追加到正文，历史版本为空串）。 */
        val sha: String = ""
    )

    /** 内置发布仓库（锁定，用户不可修改）。 */
    const val REPO = "xm0710/XM-Expense-Tracker"

    /** 检查失败时的退路：让用户直接去网页挑包，不用卡在一个失败的按钮上。 */
    val RELEASES_PAGE = "https://github.com/xm0710/XM-Expense-Tracker/releases"

    /**
     * 从 tag / versionName 解析可比较的版本号。
     *
     * 版本策略：正式版 > beta > alpha。排序规则：alpha < 同版本 beta < 同版本正式版。
     *   v0.2-alpha1  -> 20000
     *   v0.2-beta    -> 20001
     *   v0.2         -> 20099
     * 解析失败返回 -1。
     *
     * ⚠️ alpha 必须单独给 0 档：否则 alpha 会落进「正式版」分支拿到 99，
     * 装了 alpha 的机器会一直被告知「已是最新」，永远收不到转 beta 的通知。
     */
    fun parseVersionCode(tag: String): Int {
        val clean = tag.trim().trimStart('v', 'V')
        val m = Regex("""(\d+)(?:\.(\d+))?(?:\.(\d+))?""").find(clean) ?: return -1
        val major = m.groupValues[1].toIntOrNull() ?: 0
        val minor = m.groupValues[2].toIntOrNull() ?: 0
        val patch = m.groupValues[3].toIntOrNull() ?: 0
        if (major == 0 && minor == 0 && patch == 0) return -1

        val isAlpha = clean.contains("alpha", ignoreCase = true)
        val isBeta = clean.contains("beta", ignoreCase = true)
        val isRc = clean.contains("rc", ignoreCase = true)
        val betaNo = if (isBeta) {
            Regex("""beta[\s._-]*(\d+)""", RegexOption.IGNORE_CASE)
                .find(clean)?.groupValues?.get(1)?.toIntOrNull() ?: 1
        } else {
            -1
        }
        val base = major * 10000 + minor * 100 + patch
        val suffix = when {
            isAlpha -> 0                    // 自测通道：永远排在 beta 之下
            betaNo >= 0 -> betaNo.coerceIn(1, 97)
            isRc -> 98                      // 预发布：仅在正式版之下
            else -> 99
        }
        return base * 100 + suffix
    }

    /** 是否有新版本。远程 code 大于本地 code 才提示。 */
    fun hasUpdate(remoteCode: Int, localCode: Int): Boolean = remoteCode > localCode && remoteCode > 0

    /**
     * 更新公告展示文本：Release 正文去掉「SHA-256: …」校验行
     * （那是给下载校验用的，不该出现在用户看的公告里）。
     */
    fun displayNotes(notes: String): String =
        notes.split('\n')
            .filterNot { SHA_LINE.containsMatchIn(it) }
            .joinToString("\n")
            .trim()

    private val SHA_LINE = Regex("""SHA-256[:\s]*[0-9a-fA-F]{64}""", RegexOption.IGNORE_CASE)

    /**
     * 弹窗用的公告正文：滤掉 SHA 校验行、删掉一级标题与裸分隔线、压掉连续空行。
     */
    fun dialogNotes(notes: String): String =
        displayNotes(notes).lines()
            .asSequence()
            .map { it.trimEnd() }
            .filterNot { it.trim().startsWith("# ") }
            .filterNot { it.trim() == "---" }
            .joinToString("\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()

    /** 极简 JSON 字符串取值（处理转义，含 \uXXXX）。 */
    private fun stringField(json: String, key: String): String? {
        val marker = "\"$key\""
        val idx = json.indexOf(marker)
        if (idx < 0) return null
        val afterKey = json.indexOf(':', idx + marker.length)
        if (afterKey < 0) return null
        var i = afterKey + 1
        while (i < json.length && json[i].isWhitespace()) i++
        if (i >= json.length || json[i] != '"') return null
        i++
        val sb = StringBuilder()
        while (i < json.length) {
            val c = json[i]
            if (c == '\\' && i + 1 < json.length) {
                when (val n = json[i + 1]) {
                    'n' -> { sb.append('\n'); i += 2 }
                    'r' -> { sb.append('\r'); i += 2 }
                    't' -> { sb.append('\t'); i += 2 }
                    '"' -> { sb.append('"'); i += 2 }
                    '\\' -> { sb.append('\\'); i += 2 }
                    '/' -> { sb.append('/'); i += 2 }
                    'u' -> {
                        val hex = if (i + 6 <= json.length) json.substring(i + 2, i + 6) else ""
                        val cp = hex.toIntOrNull(16)
                        if (cp != null && cp in 0..0xFFFF) {
                            sb.append(cp.toChar())
                            i += 6
                        } else {
                            sb.append(n)
                            i += 2
                        }
                    }
                    else -> { sb.append(n); i += 2 }
                }
                continue
            }
            if (c == '"') break
            sb.append(c)
            i++
        }
        return sb.toString()
    }

    /** 解析单条 Release。 */
    fun parseRelease(json: String, baseUrl: String = "https://github.com"): Release? {
        val tag = stringField(json, "tag_name") ?: return null
        val code = parseVersionCode(tag)
        if (code < 0) return null

        var apkUrl: String? = null
        var searchFrom = 0
        while (true) {
            val idx = json.indexOf("\"browser_download_url\"", searchFrom)
            if (idx < 0) break
            val url = stringField(json.substring(idx), "browser_download_url")
            if (url != null && url.endsWith(".apk", ignoreCase = true)) {
                apkUrl = if (url.startsWith("http")) url else baseUrl.trimEnd('/') + "/" + url.trimStart('/')
                break
            }
            searchFrom = idx + 22
        }
        val notes = stringField(json, "body") ?: ""
        val sha = Regex("SHA-256[:\\s]+([0-9a-fA-F]{64})").find(notes)?.groupValues?.get(1)?.lowercase() ?: ""
        return Release(tag, code, apkUrl ?: "", notes, sha)
    }

    /** GitHub Releases 列表 API（不用 /releases/latest：它不返回预发布版本）。 */
    fun apiUrl(repo: String): String =
        "https://api.github.com/repos/${repo.trim().trim('/')}/releases?per_page=20"

    /**
     * 普通通道：从 releases 列表里挑出版本号最高且带 APK 附件的条目。
     * 正式版与 beta 都收，alpha 永远排除（自测包不泄漏给普通用户）。
     */
    fun pickBest(json: String, baseUrl: String = "https://github.com"): Release? =
        splitTopLevelObjects(json)
            .mapNotNull { parseRelease(it, baseUrl) }
            .filter { it.apkUrl.isNotBlank() }
            .filter { alphaSeq(it.tagName) < 0 }
            .maxByOrNull { it.versionCode }

    /** alpha 序号：`v0.2-alpha3` → 3；不含 alpha → -1。 */
    fun alphaSeq(tag: String): Int {
        if (!tag.contains("alpha", ignoreCase = true)) return -1
        return Regex("""alpha[\s._-]*(\d+)""", RegexOption.IGNORE_CASE)
            .find(tag)?.groupValues?.get(1)?.toIntOrNull() ?: 1
    }

    private fun normTag(tag: String): String =
        tag.trim().trimStart('v', 'V').lowercase().replace(Regex("""[\s._-]+"""), "")

    /**
     * 三通道统一排序键（正式版 > beta > alpha）：
     * 先比版本基线，同基线内档位已由 parseVersionCode 排好，
     * alpha 全压 0 档，所以还要再比一次序号。
     */
    fun channelRank(tag: String): Long {
        val code = parseVersionCode(tag)
        if (code <= 0) return 0L
        return code.toLong() * 1000L + alphaSeq(tag).coerceAtLeast(0)
    }

    /** 开发者通道：三通道合流取最高。 */
    fun pickBestAny(json: String, baseUrl: String = "https://github.com"): Release? =
        splitTopLevelObjects(json)
            .mapNotNull { parseRelease(it, baseUrl) }
            .filter { it.apkUrl.isNotBlank() }
            .maxByOrNull { channelRank(it.tagName) }

    /** 是否有可装的新版本（绝不降级）。 */
    fun isUpdateAvailable(remote: Release, localCode: Int, localTag: String): Boolean {
        if (normTag(remote.tagName) == normTag(localTag)) return false
        val remoteRank = channelRank(remote.tagName)
        val localRank = channelRank(localTag)
        if (remoteRank > 0L && localRank > 0L) return remoteRank > localRank
        return hasUpdate(remote.versionCode, localCode)
    }

    /** 把 JSON 数组拆成顶层对象（跳过字符串内的括号）。 */
    private fun splitTopLevelObjects(json: String): List<String> {
        val out = mutableListOf<String>()
        var depth = 0
        var start = -1
        var inString = false
        var escaped = false
        for (i in json.indices) {
            val c = json[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
                continue
            }
            when (c) {
                '"' -> inString = true
                '{' -> {
                    if (depth == 0) start = i
                    depth++
                }
                '}' -> {
                    depth--
                    if (depth == 0 && start >= 0) {
                        out += json.substring(start, i + 1)
                        start = -1
                    }
                }
            }
        }
        return out
    }
}
