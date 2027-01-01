package com.sbr.nativeapp

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

// Dedicated editor forms for strategy groups, providers and the general
// settings page. Shared contract with the node form: full-screen page,
// values right-aligned, reference fields are selectors (never hand-typed
// tags), blank optionals are not written, and fields outside the form are
// preserved verbatim on save.

@Composable internal fun ValueRow(
    title: String, value: String, hint: String = "未设置",
    masked: Boolean = false, numeric: Boolean = false, change: (String) -> Unit
) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Label(title, 16, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        BasicTextField(value, change,
            Modifier.widthIn(min = 90.dp, max = 200.dp)
                .semantics { contentDescription = title },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = when {
                    masked -> KeyboardType.Password
                    numeric -> KeyboardType.Number
                    else -> KeyboardType.Text
                }, autoCorrectEnabled = false),
            visualTransformation = if (masked) PasswordVisualTransformation()
                else VisualTransformation.None,
            textStyle = TextStyle(color = palette.ink, fontSize = 16.sp,
                textAlign = TextAlign.End),
            cursorBrush = SolidColor(palette.primary),
            decorationBox = { input ->
                Box(Modifier.fillMaxWidth(), Alignment.CenterEnd) {
                    if (value.isEmpty()) Label(hint, 15, palette.dim, end = true)
                    input()
                }
            })
    }
}

@Composable internal fun SelectRow(title: String, value: String, click: () -> Unit) {
    FormRow(title, value.ifBlank { "未设置" }, arrow = true, click = click)
}

@Composable internal fun CheckRow(
    title: String, subtitle: String, checked: Boolean,
    enabled: Boolean = true, toggle: () -> Unit
) {
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp)
        .toggleable(checked, enabled = enabled, role = Role.Checkbox) { toggle() }
        .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Label(title, 16, if (enabled) palette.ink else palette.dim, lines = 2)
            if (subtitle.isNotEmpty()) Label(subtitle, 12, palette.dim)
        }
        val shape = RoundedCornerShape(6.dp)
        Box(Modifier.size(23.dp).clip(shape)
            .then(if (checked) Modifier.background(palette.mint)
                  else Modifier.border(1.dp, palette.dim, shape)),
            Alignment.Center) { if (checked) Mark(Glyph.CHECK, 17, palette.card) }
    }
}

/** Single-choice selector sheet; clearLabel adds an unset entry. */
@Composable internal fun OptionsSheet(
    title: String, options: List<String>, current: String,
    clearLabel: String? = null, labels: Map<String, String> = emptyMap(),
    close: () -> Unit, choose: (String) -> Unit
) {
    ChoiceSheet(title, close) {
        var keyword by remember(title) { mutableStateOf("") }
        if (options.size > 12) {
            Search(keyword, "搜索") { keyword = it }
            Gap(8)
        }
        val matches = options.filter { it.contains(keyword.trim(), true) }
        if (clearLabel != null) FormRow(clearLabel, if (current.isBlank()) "已选" else "",
            blue = current.isBlank()) { close(); choose("") }
        if (matches.isEmpty()) Hint("没有可选项")
        matches.forEach { option ->
            FormRow(labels[option] ?: option, if (option == current) "已选" else "",
                blue = option == current) { close(); choose(option) }
        }
    }
}

@Composable private fun UnknownFields(original: JSONObject, known: Set<String>) {
    val unknown = remember(original) {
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
}

// ---------------------------------------------------------------- groups

@Composable internal fun GroupForm(
    state: GroupFormState, original: JSONObject,
    candidates: List<RefOption>, providerTags: List<String>,
    edit: () -> Unit, raw: () -> Unit
) {
    var sheet by remember { mutableStateOf("") }
    var keyword by remember { mutableStateOf("") }
    ScrollBody(top = 10) {
        Caption("基本信息", 16)
        Group {
            SelectRow("类型", state.type) { sheet = "type" }
            Rule(16)
            ValueRow("名称", state.tag, "策略组名称") { state.tag = it; edit() }
        }
        Gap(18)
        Caption("成员 · 已选 ${state.members.size + state.embedded}", 16)
        Group {
            if (candidates.size > 12) {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Search(keyword, "搜索节点或策略组") { keyword = it }
                }
                Rule(16)
            }
            val matches = candidates.filter {
                it.tag != state.tag.trim() &&
                    (it.tag.contains(keyword.trim(), true) ||
                        it.type.contains(keyword.trim(), true))
            }
            if (matches.isEmpty()) FormRow(if (candidates.isEmpty()) "暂无可选节点" else "没有匹配的成员")
            matches.forEachIndexed { i, option ->
                if (i > 0) Rule(16)
                CheckRow(option.tag, option.type, option.tag in state.members) {
                    state.members = if (option.tag in state.members)
                        state.members - option.tag else state.members + option.tag
                    if (state.defaultTag !in state.members) state.defaultTag = ""
                    edit()
                }
            }
            if (state.embedded > 0) {
                Rule(16)
                FormRow("内嵌成员 ${state.embedded} 个", "保留原值", arrow = false)
            }
            // Selected refs with no matching entry stay selected and are
            // kept on save; surface them instead of hiding the reference.
            val unmatched = state.members.filter { member ->
                candidates.none { it.tag == member }
            }
            unmatched.forEach { member ->
                Rule(16)
                CheckRow(member, "配置中不存在此条目", true) {
                    state.members = state.members - member
                    if (state.defaultTag !in state.members) state.defaultTag = ""
                    edit()
                }
            }
        }
        if (providerTags.isNotEmpty() || state.providers.isNotEmpty()) {
            Gap(18)
            Caption("Provider · 已选 ${if (state.useAll) providerTags.size else state.providers.size}", 16)
            Group {
                SwitchRow("使用全部 Provider", state.useAll) { state.useAll = it; edit() }
                providerTags.forEach { tag ->
                    Rule(16)
                    CheckRow(tag, if (state.useAll) "已通过全部 Provider 包含" else "provider",
                        state.useAll || tag in state.providers, enabled = !state.useAll) {
                        state.providers = if (tag in state.providers)
                            state.providers - tag else state.providers + tag
                        edit()
                    }
                }
                state.providers.filter { it !in providerTags }.forEach { tag ->
                    Rule(16)
                    CheckRow(tag, "配置中不存在此 Provider", true) {
                        state.providers = state.providers - tag
                        edit()
                    }
                }
            }
        }
        if (state.type == "selector") {
            Gap(18)
            Caption("默认选中", 16)
            Group {
                SelectRow("默认出站 default", state.defaultTag) { sheet = "default" }
            }
        }
        if (state.type != "selector") {
            Gap(18)
            Caption(if (state.type == "urltest") "自动测速" else "负载均衡", 16)
            Group {
                ValueRow("测试 URL", state.url, "https://…") { state.url = it; edit() }
                Rule(16)
                ValueRow("测试间隔 interval", state.interval, "如 3m") { state.interval = it; edit() }
                if (state.type == "urltest") {
                    Rule(16)
                    ValueRow("容差 tolerance（毫秒）", state.tolerance, "如 50", numeric = true) {
                        state.tolerance = it; edit()
                    }
                }
                Rule(16)
                ValueRow("空闲超时 idle_timeout", state.idleTimeout, "如 30m") {
                    state.idleTimeout = it; edit()
                }
                if (state.type == "loadbalance") {
                    Rule(16)
                    ValueRow("TTL", state.ttl, "如 10m") { state.ttl = it; edit() }
                    Rule(16)
                    ValueRow("策略 strategy", state.strategy, "未设置") { state.strategy = it; edit() }
                }
            }
        }
        if (state.type != "loadbalance") {
            Gap(18)
            Group {
                SwitchRow("切换中断已有连接", state.interrupt) {
                    state.interrupt = it; state.interruptSet = true; edit()
                }
            }
        }
        UnknownFields(original, GroupFormState.known)
        Gap(18)
        Group { FormRow("编辑此条目的 JSON", icon = Glyph.DOC, click = raw) }
        Hint("成员与默认出站从现有节点和策略组中选择。未填写的可选项不会写入，表单外的字段会保留。保存时将检查整个配置。")
    }
    when (sheet) {
        "type" -> OptionsSheet("类型", Document.groupTypes, state.type,
            close = { sheet = "" }) { state.type = it; edit() }
        "default" -> OptionsSheet("默认出站 default",
            state.members.toList(), state.defaultTag, clearLabel = "未设置（自动）",
            close = { sheet = "" }) { state.defaultTag = it; edit() }
    }
}

// -------------------------------------------------------------- providers

@Composable internal fun ProviderForm(
    state: ProviderFormState, original: JSONObject, isNew: Boolean,
    groups: List<ProviderGroup>, edit: () -> Unit, raw: () -> Unit
) {
    var sheet by remember { mutableStateOf("") }
    val typeLabels = mapOf("remote" to "远程订阅", "local" to "本地文件")
    ScrollBody(top = 10) {
        Caption("基本信息", 16)
        Group {
            if (!state.knownType) {
                FormRow("类型", state.type, arrow = false)
                Hint("未知或内联类型保持原样，仅调整加入的策略组。")
            } else if (isNew) {
                SelectRow("类型", typeLabels[state.type] ?: state.type) { sheet = "type" }
            } else {
                FormRow("类型", typeLabels[state.type] ?: state.type, arrow = false)
            }
            Rule(16)
            if (state.knownType) ValueRow("Tag / 节点前缀", state.tag, "必填") {
                state.tag = it; edit()
            } else FormRow("Tag / 节点前缀", state.tag, arrow = false)
            if (state.knownType && state.type == "remote") {
                Rule(16)
                ValueRow("订阅 URL", state.url, "https://…", masked = true) {
                    state.url = it; edit()
                }
                Rule(16)
                ValueRow("更新间隔（分钟）", state.intervalMinutes, "留空为手动", numeric = true) {
                    state.intervalMinutes = it; edit()
                }
            }
            if (state.knownType && state.type == "local") {
                Rule(16)
                ValueRow("本地文件路径", state.path, "必填") { state.path = it; edit() }
            }
        }
        Gap(18)
        Caption("加入策略组 · 已选 ${state.joined.size +
            groups.count { it.all }}", 16)
        Group {
            if (groups.isEmpty()) FormRow("暂无策略组")
            groups.forEachIndexed { i, group ->
                if (i > 0) Rule(16)
                CheckRow(group.tag,
                    if (group.all) "已通过全部 Provider 包含" else group.type,
                    group.all || group.index in state.joined, enabled = !group.all) {
                    state.joined = if (group.index in state.joined)
                        state.joined - group.index else state.joined + group.index
                    edit()
                }
            }
        }
        UnknownFields(original, ProviderFormState.known)
        Gap(18)
        Group { FormRow("编辑此条目的 JSON", icon = Glyph.DOC, click = raw) }
        Hint("默认不加入任何策略组，勾选后保存才会写入引用。未填写的可选项不会写入，表单外的字段会保留。保存时将检查整个配置。")
    }
    if (sheet == "type") OptionsSheet("类型", Document.providerTypes, state.type,
        labels = typeLabels, close = { sheet = "" }) { state.type = it; edit() }
}

