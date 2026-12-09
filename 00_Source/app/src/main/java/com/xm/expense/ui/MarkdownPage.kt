package com.xm.expense.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xm.expense.util.Markdown

/**
 * 公告 / 帮助长文页。
 *
 * 用 `AnnotatedString` 渲染，**不用 WebView**：WebView 即使关掉 JS，
 * 也仍然是一个能发网络请求的运行时，和「纯离线」这条承诺冲突。
 * 这里只有文本 + 样式，最坏情况是排版难看，不存在执行代码的路径。
 *
 * 链接点之前必须确认——外链一旦点开就离开 App，用户得知道要去哪。
 */
@Composable
fun MarkdownPage(
    title: String,
    bodyMd: String,
    onBack: () -> Unit,
    onOpenLink: (String) -> Unit
) {
    val blocks = remember(bodyMd) { Markdown.parse(bodyMd) }
    val annotated = remember(blocks) { Markdown.toAnnotated(blocks, Palette.Base) }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var pendingLink by remember { mutableStateOf<String?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        TopBar(
            leading = { IconSquare(Icons.Outlined.ArrowBack, "返回", onBack) },
            center = {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            trailing = { }
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            Text(
                text = annotated,
                style = MaterialTheme.typography.bodyLarge,
                color = Palette.Ink,
                onTextLayout = { layout = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(annotated) {
                        detectTapGestures { pos ->
                            val l = layout ?: return@detectTapGestures
                            // 点在正文之外（下方空白）时不要误判成最后一行
                            if (pos.y < 0f || pos.y > l.size.height.toFloat()) return@detectTapGestures
                            val offset = l.getOffsetForPosition(pos)
                            annotated
                                .getStringAnnotations(Markdown.LINK_TAG, offset, offset)
                                .firstOrNull()
                                ?.let { pendingLink = it.item }
                        }
                    }
            )
            Text("", modifier = Modifier.padding(bottom = 24.dp))
        }
    }

    pendingLink?.let { url ->
        ConfirmDialog(
            title = "要打开这个链接吗？",
            body = "将交给浏览器打开：\n$url\n\nXM记账本身不联网，是浏览器去访问这个地址。",
            confirmLabel = "用浏览器打开",
            onConfirm = {
                pendingLink = null
                onOpenLink(url)
            },
            onDismiss = { pendingLink = null }
        )
    }
}

/**
 * 只读 Markdown 块：给「没有返回栏」的地方用（更新弹窗的发布说明）。
 *
 * 为什么要单独抽出来：v0.16.6 及以前，更新弹窗直接把 Release 正文当纯文本塞进 `Text`，
 * 用户看到的是整屏 `## 更新内容` `- **加粗**` 的源码——明明同一个 App 里
 * 公告页早就有排版器，却没用上。这里复用同一套解析与样式，字体降一档（弹窗更窄）。
 *
 * 不处理点击链接：弹窗里点走外部链接会盖掉「下载更新」这个主要动作，
 * 要跳转请去公告页。
 */
@Composable
fun MarkdownText(bodyMd: String, modifier: Modifier = Modifier) {
    val blocks = remember(bodyMd) { Markdown.parse(bodyMd) }
    val annotated = remember(blocks) { Markdown.toAnnotated(blocks, Palette.Base) }
    Text(
        text = annotated,
        style = HintStyle,
        color = Palette.Ink,
        modifier = modifier.fillMaxWidth()
    )
}

/**
 * 文档列表行：设置页里的「公告」「帮助」条目用它，保持和其他菜单行同样的点击手感。
 */
@Composable
fun DocRow(
    title: String,
    subtitle: String,
    unread: Boolean,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 10.dp, horizontal = 2.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            if (unread) Tag("未读", Palette.Red)
        }
        if (subtitle.isNotBlank()) {
            Text(subtitle, style = LabelStyle, color = Palette.Muted)
        }
    }
}
