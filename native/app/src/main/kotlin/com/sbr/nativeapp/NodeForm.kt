package com.sbr.nativeapp

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
    groups: List<Membership>, selected: Set<Int>, select: (Int) -> Unit,
    changeType: (NodeSpec) -> Unit, edit: (String, String) -> Unit, raw: () -> Unit
) {
    var sheet by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf(false) }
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
                    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp)
                        .toggleable(value == "true", enabled = !mandatory, role = Role.Switch) {
                            edit(field.key, it.toString())
                        }, verticalAlignment = Alignment.CenterVertically) {
                        Label(field.title, 15, modifier = Modifier.weight(1f))
                        Label(if (value == "true") "已开启" else "已关闭", 14,
                            if (value == "true") palette.mint else palette.dim)
                    }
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
                    Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }.heightIn(min = 56.dp)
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
                Row(Modifier.fillMaxWidth().heightIn(min = 58.dp)
                    .toggleable(checked, role = Role.Checkbox) { select(group.index) }
                    .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Label(group.tag, 16, lines = 2)
                        Label(group.type, 12, palette.dim)
                    }
                    val shape = RoundedCornerShape(6.dp)
                    Box(Modifier.size(23.dp).clip(shape)
                        .then(if (checked) Modifier.background(palette.mint) else Modifier.border(1.dp, palette.dim, shape)),
                        Alignment.Center) { if (checked) Mark(Glyph.CHECK, 17, palette.card) }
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
        } else {
            val choices = if (sheet == "添加设置项") spec.optional else spec.advanced
            choices.filter { it.key !in visible }.forEach { field ->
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
    val secret = field.kind == ValueKind.SECRET
    val number = field.kind == ValueKind.PORT || field.kind == ValueKind.NUMBER
    val multi = field.kind in listOf(ValueKind.OBJECT, ValueKind.ARRAY) || field.key == "private_key"
    val hint = when (field.kind) {
        ValueKind.LIST -> "用逗号分隔"
        ValueKind.OBJECT -> "JSON 对象"
        ValueKind.ARRAY -> "JSON 数组"
        else -> field.key
    }
    val colors = palette
    Column(Modifier.fillMaxWidth().border(1.dp, colors.dim.copy(.32f), RoundedCornerShape(13.dp))
        .padding(horizontal = 13.dp, vertical = 8.dp)) {
        Label(field.title + if (required) " *" else "", 12, colors.dim)
        BasicTextField(value, onEdit, Modifier.fillMaxWidth().heightIn(min = 28.dp)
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
    }
}
