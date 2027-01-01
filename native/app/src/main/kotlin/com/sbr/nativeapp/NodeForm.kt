package com.sbr.nativeapp

import androidx.compose.animation.core.animateColorAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

@Composable internal fun NodeForm(
    spec: NodeSpec, original: JSONObject, ref: EntryRef, edits: Map<String, String>,
    groups: List<Membership>, selected: Set<Int>,
    detours: List<String> = emptyList(), resolvers: List<String> = emptyList(),
    select: (Int) -> Unit,
    changeType: (NodeSpec) -> Unit, edit: (String, String) -> Unit, raw: () -> Unit
) {
    var sheet by remember { mutableStateOf("") }
    var expanded by remember(spec, original) {
        mutableStateOf(spec.advanced.any { it.read(original).isNotBlank() })
    }
    // Fields whose value is not one of the known choices stay free-text.
    var custom by remember(spec, original) { mutableStateOf(emptySet<String>()) }
    val visible = remember(spec, original) {
        (spec.optional + spec.advanced).filter { it.read(original).isNotBlank() }
            .map { it.key }.toMutableStateList()
    }
    val optional = spec.optional.filter { it.key in visible }
    val advanced = spec.advanced.filter { it.key in visible }
    @Composable fun row(field: NodeField, removable: Boolean = false) {
        val initial = remember(original, field) { field.read(original) }
        val value = edits[field.key] ?: initial
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp,
            end = if (removable) 4.dp else 16.dp, top = 7.dp, bottom = 7.dp)) {
            Box(Modifier.weight(1f)) {
                if (field.kind == ValueKind.FLAG) {
                    val mandatory = field in spec.required && value == "true"
                    val interaction = remember(field.key) { MutableInteractionSource() }
                    val pressed by interaction.collectIsPressedAsState()
                    val tick = rememberTick()
                    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp)
                        .toggleable(value == "true", interactionSource = interaction,
                            indication = null, enabled = !mandatory, role = Role.Switch) {
                            tick()
                            edit(field.key, it.toString())
                        }, verticalAlignment = Alignment.CenterVertically) {
                        Label(field.title, 15, modifier = Modifier.weight(1f))
                        Label(if (value == "true") "已开启" else "已关闭", 14,
                            if (value == "true") palette.mint else palette.dim)
                        Spacer(Modifier.width(10.dp))
                        IosSwitch(value == "true", pressed)
                    }
                } else if (field.key == "detour" && detours.isNotEmpty() && field.key !in custom) {
                    DropdownField(field.title, value.ifBlank { "直连（无前置）" }) { sheet = "detour" }
                } else if (field.key == "domain_resolver" && resolvers.isNotEmpty() && field.key !in custom) {
                    DropdownField(field.title, value.ifBlank { "默认" }) { sheet = "domain_resolver" }
                } else if (field.choices.isNotEmpty() && field.kind == ValueKind.LIST) {
                    Column {
                        Label(field.title, 12, palette.dim)
                        Gap(6)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val chosen = value.split(',').map(String::trim).filter(String::isNotEmpty)
                            field.choices.forEach { option ->
                                Chip(option, option in chosen) {
                                    val next = if (option in chosen) chosen - option else chosen + option
                                    edit(field.key, next.joinToString(", "))
                                }
                            }
                        }
                    }
                } else if (field.choices.isNotEmpty() && field.key !in custom &&
                    (value.isBlank() || value in field.choices)) {
                    DropdownField(field.title + if (field in spec.required) " *" else "",
                        value.ifBlank { "请选择" }) { sheet = "choice:" + field.key }
                } else NodeInput(field, value, field in spec.required) { edit(field.key, it) }
            }
            if (removable) Pill(Glyph.CLOSE, "移除${field.title}") {
                visible.remove(field.key)
                edit(field.key, "")
            }
        }
    }
    ScrollBody(top = 10) {
        Caption("基本信息", 16)
        Group {
            Gap(7)
            Box(Modifier.padding(horizontal = 16.dp, vertical = 7.dp)) {
                if (ref.index < 0) DropdownField("协议", spec.name) { sheet = "协议" }
                else Row(Modifier.fillMaxWidth().heightIn(min = 38.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label("协议", 15, palette.dim, modifier = Modifier.weight(1f))
                    Label(spec.name, 16, palette.primary, FontWeight.Medium)
                }
            }
            spec.required.forEach { row(it) }
            Gap(7)
        }
        if (spec.auth.isNotEmpty()) {
            Gap(18)
            Caption("认证", 16)
            Group {
                Gap(7)
                spec.auth.forEach { row(it) }
                Gap(7)
            }
        }
        if (spec.optional.isNotEmpty() || spec.advanced.isNotEmpty()) {
            Gap(18)
            Group {
                if (optional.isNotEmpty()) {
                    Gap(7)
                    optional.forEach { row(it, true) }
                    Gap(7)
                }
                if (optional.size < spec.optional.size) FormRow("添加设置项", icon = Glyph.PLUS, blue = true) {
                    sheet = "添加设置项"
                }
                if (spec.advanced.isNotEmpty()) {
                    if (spec.optional.isNotEmpty()) Rule(16)
                    Row(Modifier.fillMaxWidth().press({ expanded = !expanded }).heightIn(min = 56.dp)
                        .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Label("高级设置", 16, modifier = Modifier.weight(1f))
                        Label(if (expanded) "收起" else "展开", 14, palette.primary)
                        Mark(if (expanded) Glyph.DOWN else Glyph.NEXT, 18, palette.dim)
                    }
                    if (expanded) {
                        advanced.forEach { row(it, true) }
                        if (advanced.size < spec.advanced.size) FormRow("添加高级设置项", icon = Glyph.PLUS,
                            tint = Tint.teal, blue = true) { sheet = "添加高级设置项" }
                    }
                }
            }
        }
        Gap(18)
        Caption("组归属 · 已选 ${selected.size}", 16)
        Group {
            if (groups.isEmpty()) FormRow("暂无策略组")
            groups.forEachIndexed { i, group ->
                if (i > 0) Rule(16)
                val checked = group.index in selected
                val tick = rememberTick()
                val fill by animateColorAsState(
                    if (checked) palette.mint else Color.Transparent,
                    IosMotion.color, label = "checkbox-fill")
                val mark by androidx.compose.animation.core.animateFloatAsState(
                    if (checked) 1f else 0f, IosMotion.control, label = "checkbox-mark")
                Row(Modifier.fillMaxWidth().heightIn(min = 58.dp)
                    .toggleable(checked, interactionSource = null, indication = null,
                        role = Role.Checkbox) { tick(); select(group.index) }
                    .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Label(group.tag, 16, lines = 2)
                        Label(group.type, 12, palette.dim)
                    }
                    val shape = RoundedCornerShape(6.dp)
                    Box(Modifier.size(23.dp).clip(shape).background(fill)
                        .border(1.dp, if (checked) palette.mint else palette.dim, shape),
                        Alignment.Center) {
                        if (mark > 0.01f) Box(Modifier.graphicsLayer {
                            scaleX = mark; scaleY = mark; alpha = mark
                        }) { Mark(Glyph.CHECK, 17, palette.card) }
                    }
                }
            }
        }
        val known = spec.fields.map { it.key.substringBefore('.') }.toSet() + "type"
        val unknown = remember(original, spec) {
            original.keys().asSequence().filter { it !in known }.toList()
        }
        if (unknown.isNotEmpty()) {
            Gap(18)
            Caption("表单外字段 · ${unknown.size}", 16)
            Group {
                unknown.forEachIndexed { i, key ->
                    if (i > 0) Rule(16)
                    FormRow(key, "保留原值", arrow = false)
                }
            }
        }
        Gap(18)
        Group { FormRow("编辑此条目的 JSON", icon = Glyph.DOC, click = raw) }
        Hint("带 * 的字段必填。未填写的可选项不会写入，表单外的字段会保留。")
    }
    if (sheet.isNotEmpty()) ChoiceSheet(sheet, { sheet = "" }) {
        if (sheet == "协议") {
            val choices = if (ref.section == Page.ENDPOINTS) NodeSchemas.endpoints
                else NodeSchemas.outbounds + NodeSchemas.endpoints
            var keyword by remember { mutableStateOf("") }
            Search(keyword, "搜索协议") { keyword = it }
            val matches = choices.filter { it.name.contains(keyword.trim(), true) || it.type.contains(keyword.trim(), true) }
            if (matches.isEmpty()) Hint("没有匹配的协议")
            matches.forEach { option ->
                FormRow(option.name, if (option == spec) "已选" else if (option.endpoint) "端点" else option.type,
                    blue = option == spec) {
                    sheet = ""
                    if (option != spec) changeType(option)
                }
            }
        } else if (sheet.startsWith("choice:")) {
            val field = spec.fields.first { it.key == sheet.removePrefix("choice:") }
            val current = edits[field.key] ?: field.read(original)
            field.choices.forEach { option ->
                FormRow(option, if (option == current) "已选" else "", blue = option == current) {
                    sheet = ""
                    edit(field.key, option)
                }
            }
            FormRow("自定义输入…", blue = true) {
                sheet = ""
                custom = custom + field.key
            }
            if (field !in spec.required) FormRow("清除", blue = true) {
                sheet = ""
                edit(field.key, "")
            }
        } else if (sheet == "detour" || sheet == "domain_resolver") {
            val field = spec.fields.first { it.key == sheet }
            val options = if (sheet == "detour") detours else resolvers
            val current = edits[field.key] ?: field.read(original)
            FormRow(if (sheet == "detour") "直连（无前置）" else "默认", if (current.isBlank()) "已选" else "",
                blue = current.isBlank()) {
                sheet = ""
                edit(field.key, "")
            }
            options.forEach { option ->
                FormRow(option, if (option == current) "已选" else "", blue = option == current) {
                    sheet = ""
                    edit(field.key, option)
                }
            }
            FormRow("自定义输入…", blue = true) {
                sheet = ""
                custom = custom + field.key
            }
        } else {
            val choices = if (sheet == "添加设置项") spec.optional else spec.advanced
            var keyword by remember(sheet) { mutableStateOf("") }
            Search(keyword, "搜索设置项") { keyword = it }
            val matches = choices.filter { it.key !in visible &&
                (it.title.contains(keyword.trim(), true) || it.key.contains(keyword.trim(), true)) }
            if (matches.isEmpty()) Hint("没有匹配的设置项")
            matches.forEach { field ->
                FormRow(field.title, field.key) {
                    sheet = ""
                    visible.add(field.key)
                    if (field.kind == ValueKind.FLAG)
                        edit(field.key, if (field.key == "tls.enabled") "true" else "false")
                }
            }
        }
    }
}

@Composable private fun NodeInput(field: NodeField, value: String, required: Boolean, onEdit: (String) -> Unit) {
    var revealed by remember(field.key) { mutableStateOf(false) }
    val secret = field.kind == ValueKind.SECRET && !revealed
    val number = field.kind == ValueKind.PORT || field.kind == ValueKind.NUMBER
    val multi = field.kind in listOf(ValueKind.OBJECT, ValueKind.ARRAY) || field.key == "private_key"
    val hint = when (field.kind) {
        ValueKind.LIST -> "用逗号分隔"
        ValueKind.OBJECT -> "JSON 对象"
        ValueKind.ARRAY -> "JSON 数组"
        else -> field.key
    }
    val colors = palette
    val problem = field.problem(value, required)
    var focused by remember(field.key) { mutableStateOf(false) }
    val border by animateColorAsState(when {
        problem != null && value.isNotBlank() -> Color(0xffd70015)
        focused -> colors.primary
        else -> colors.dim.copy(.32f)
    }, IosMotion.color, label = "field-border")
    Column(Modifier.fillMaxWidth()
        .border(if (focused) 1.5.dp else 1.dp, border, RoundedCornerShape(13.dp))
        .padding(horizontal = 13.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label(field.title + if (required) " *" else "", 12, colors.dim, modifier = Modifier.weight(1f))
            if (field.kind == ValueKind.SECRET && value.isNotEmpty())
                Label(if (revealed) "隐藏" else "显示", 12, colors.primary,
                    modifier = Modifier.iosPress({ revealed = !revealed }, scale = 0.9f, dim = 0.7f).padding(4.dp))
            if (multi && value.isNotBlank() && problem == null)
                Label("整理", 12, colors.primary, modifier = Modifier.iosPress({
                    runCatching { prettyJson(value).trim() }.getOrNull()?.let(onEdit)
                }, scale = 0.9f, dim = 0.7f).padding(4.dp))
        }
        BasicTextField(value, onEdit, Modifier.fillMaxWidth().heightIn(min = 28.dp)
            .onFocusChanged { focused = it.isFocused }
            .semantics { contentDescription = field.title }, singleLine = !multi, maxLines = if (multi) 6 else 1,
            keyboardOptions = KeyboardOptions(keyboardType = when {
                secret -> KeyboardType.Password
                number -> KeyboardType.Number
                else -> KeyboardType.Text
            }, autoCorrectEnabled = false),
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            textStyle = TextStyle(color = colors.ink, fontSize = 16.sp), cursorBrush = SolidColor(colors.primary),
            decorationBox = { input -> Box(contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Label(hint, 14, colors.dim.copy(.8f))
                input()
            } })
        if (problem != null && value.isNotBlank()) Label(problem, 12, Color(0xffd70015))
    }
}
