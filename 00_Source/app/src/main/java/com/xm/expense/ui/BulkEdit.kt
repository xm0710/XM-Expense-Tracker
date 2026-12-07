package com.xm.expense.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xm.expense.domain.Category
import com.xm.expense.domain.ConfirmCode
import com.xm.expense.domain.ExcludeReasons
import com.xm.expense.domain.Money
import com.xm.expense.domain.NeedType
import com.xm.expense.domain.Pool

/**
 * 批量修改：先挑「要改哪些字段」，再手抄随机数确认。
 *
 * 设计上刻意做成**字段可勾选**而不是「一个表单全改」：
 * 批量操作最怕的不是改错值，是「我没想改这一项，但它跟着一起变了」。
 * 没勾的字段在提交时是 `null`，`AppState.bulkUpdate` 会原样保留。
 */
@Composable
fun BulkEditDialog(
    state: AppState,
    count: Int,
    onDismiss: () -> Unit,
    /** 返回 null = 成功；否则返回给用户看的错误。 */
    onApply: (AppState.BulkEdit) -> String?
) {
    // ---- 字段开关：勾上才算「要改」 ----
    var editCategory by remember { mutableStateOf(false) }
    var editPool by remember { mutableStateOf(false) }
    var editTags by remember { mutableStateOf(false) }
    var editNote by remember { mutableStateOf(false) }
    var editExcluded by remember { mutableStateOf(false) }

    var categoryId by remember { mutableStateOf(state.expenseCategories.firstOrNull()?.id ?: "c_other") }
    var pool by remember { mutableStateOf(Pool.DAILY) }
    var tags by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var excluded by remember { mutableStateOf(false) }
    var excludeReason by remember { mutableStateOf("") }

    var error by remember { mutableStateOf("") }

    // ---- 第二阶段：随机数校验 ----
    var code by remember { mutableStateOf("") }
    var typed by remember { mutableStateOf("") }
    var confirmed by remember { mutableStateOf(false) }

    val anyField = editCategory || editPool || editTags || editNote || editExcluded
    val edit = AppState.BulkEdit(
        categoryId = if (editCategory) categoryId else null,
        pool = if (editPool) pool else null,
        tags = if (editTags) tags else null,
        note = if (editNote) note else null,
        excludedFromPeriod = if (editExcluded) excluded else null,
        excludeReason = if (editExcluded) excludeReason else null
    )

    fun applyNow(): String? {
        val err = onApply(edit)
        if (err != null) {
            error = err
            confirmed = false
            typed = ""
        }
        return err
    }

    val title = if (confirmed) "确认批量修改" else "批量修改 $count 笔"
    DialogShell(title, onDismiss) {
        Column(
            modifier = Modifier
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (!confirmed) {
                Text(
                    "只改你勾上的字段；没勾的原样不动。金额和日期不在批量修改范围内——" +
                        "一次改几十笔的金额，出事时没法逐笔核对。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted
                )

                FieldSwitch("分类", editCategory) { editCategory = it; error = "" }
                if (editCategory) {
                    CategoryGrid(
                        state.expenseCategories,
                        categoryId,
                        { c: Category -> categoryId = c.id }
                    )
                }

                FieldSwitch("从哪个池扣", editPool) { editPool = it; error = "" }
                if (editPool) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ChoiceChip("必扣", pool == Pool.FIXED, Palette.Fixed) {
                            pool = Pool.FIXED
                        }
                        ChoiceChip("基础", pool == Pool.BASE, Palette.Base) {
                            pool = Pool.BASE
                        }
                        ChoiceChip("日常", pool == Pool.DAILY, Palette.Flex) {
                            pool = Pool.DAILY
                        }
                        ChoiceChip("享乐", pool == Pool.PLEASURE, Palette.Pleasure) {
                            pool = Pool.PLEASURE
                        }
                    }
                    Text(
                        when (pool) {
                            Pool.FIXED -> "改到必扣池：这些钱不再占日均，也不扣弹性额度。"
                            Pool.BASE -> "改到基础生存池：会计入日均，属于动伙食费。"
                            Pool.DAILY -> "改到日常弹性池：吃的是奶茶零食那份额度。"
                            Pool.PLEASURE -> "改到弹性享乐池：吃的是最后一档的大额娱乐额度。"
                        },
                        style = LabelStyle, color = Palette.Muted
                    )
                }

                FieldSwitch("不计入本账期", editExcluded) { editExcluded = it; error = "" }
                if (editExcluded) {
                    Text(
                        if (excluded) {
                            "勾上后：这批流水全部不占池额度、不进统计，但账本里仍然留着。"
                        } else {
                            "取消勾选后：这批流水重新回到预算和统计里。"
                        },
                        style = LabelStyle, color = Palette.Muted
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ChoiceChip("计入", !excluded, Palette.Base) { excluded = false }
                        ChoiceChip("不计入", excluded, Palette.Orange) { excluded = true }
                    }
                    if (excluded) {
                        ReasonChips(ExcludeReasons.ALL, excludeReason) { excludeReason = it }
                    }
                }

                FieldSwitch("标签（覆盖）", editTags) { editTags = it; error = "" }
                if (editTags) {
                    OutlinedTextField(
                        value = tags,
                        onValueChange = { tags = it; error = "" },
                        label = { Text("统一改成这些标签，留空 = 清空") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "这是覆盖，不是追加：原来有标签的会被换掉。",
                        style = LabelStyle, color = Palette.Muted
                    )
                }

                FieldSwitch("备注", editNote) { editNote = it; error = "" }
                if (editNote) {
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        label = { Text("统一改成这个备注，留空 = 清空") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (error.isNotBlank()) {
                    Text(error, style = MaterialTheme.typography.bodyMedium, color = Palette.Red)
                }

                PrimaryButton(
                    "下一步：确认",
                    onClick = {
                        if (!anyField) {
                            error = "至少勾一项要改的字段"
                            return@PrimaryButton
                        }
                        code = ConfirmCode.generate()
                        typed = ""
                        confirmed = true
                        error = ""
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                // ---- 手抄随机数 ----
                Text(
                    "高危操作。把下面这串数字抄进输入框才能执行——" +
                        "这是防手滑，不是防你。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(2.dp, Palette.Red, RoundedCornerShape(2.dp))
                        .padding(vertical = 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        code,
                        fontSize = 34.sp,
                        fontWeight = FontWeight.Bold,
                        color = Palette.Red,
                        letterSpacing = 6.sp
                    )
                }
                OutlinedTextField(
                    value = typed,
                    onValueChange = { v ->
                        typed = v.filter { it.isDigit() || it.isWhitespace() }.take(9)
                        error = ""
                    },
                    label = { Text("输入上面的 ${ConfirmCode.DIGITS} 位数字") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )

                // 改了哪些字段，在最后一步再列一次：这一刻用户才会真正核对
                Text("将被修改：", style = LabelStyle, color = Palette.Muted)
                val targets = buildList {
                    if (editCategory) add("分类 → ${com.xm.expense.domain.DefaultCategories.name(categoryId)}")
                    if (editPool) add("池 → ${poolLabel(pool)}")
                    if (editTags) add("标签 → ${if (tags.isBlank()) "清空" else tags}")
                    if (editNote) add("备注 → ${if (note.isBlank()) "清空" else note}")
                }
                targets.forEach { Text("· $it", style = MaterialTheme.typography.bodyMedium) }

                if (error.isNotBlank()) {
                    Text(error, style = MaterialTheme.typography.bodyMedium, color = Palette.Red)
                }

                PrimaryButton(
                    "确认修改 $count 笔",
                    onClick = {
                        if (!ConfirmCode.matches(typed, code)) {
                            error = "数字不对，照着上面重新输一遍"
                            return@PrimaryButton
                        }
                        if (applyNow() == null) {
                            // 成功后由调用方关弹窗；这里不再动作
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                GhostButton("返回改字段", {
                    confirmed = false
                    typed = ""
                    error = ""
                })
            }
        }
    }
}

/** 一个「这个字段要不要改」的开关行。 */
@Composable
internal fun FieldSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(18.dp)
                .border(1.dp, Palette.Ink, RoundedCornerShape(2.dp))
                .background(if (checked) Palette.Ink else Color.Transparent, RoundedCornerShape(2.dp)),
            contentAlignment = Alignment.Center
        ) {
            if (checked) Text("✓", style = LabelStyle, color = Palette.Paper)
        }
        Spacer(Modifier.width(8.dp))
        Text(
            if (checked) "改 · $label" else "改 $label",
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (checked) FontWeight.Medium else FontWeight.Normal
        )
    }
}

/** 一个「这个字段要不要改」的开关行。 */