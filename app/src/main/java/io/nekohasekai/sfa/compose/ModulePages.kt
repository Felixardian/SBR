package io.nekohasekai.sfa.compose

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import android.security.KeyChain
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.nekohasekai.sfa.flutter.MitmCertificate
import io.nekohasekai.sfa.flutter.MitmCertificateModule
import io.nekohasekai.sfa.flutter.RootCaInstaller
import io.nekohasekai.sfa.utils.HTTPClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

private val countLabels = linkedMapOf(
    "rules" to "路由规则", "url_rewrite" to "URL 改写", "header_rewrite" to "头部改写",
    "body_rewrite" to "正文改写", "map_local" to "模拟响应", "map_remote" to "远程映射",
    "scripts" to "脚本", "panels" to "面板", "mitm_hosts" to "MitM 主机",
)

internal fun knownOutboundTags(config: ConfigInfo): Set<String> =
    (config.groups + config.nodes).map { it.optString("tag") }.filter { it.isNotEmpty() }.toSet() +
        setOf("direct", "block")

/**
 * Module import: paste a Surge/Loon/QX module link (or text), preview
 * what converts and what does not, map unknown policies, then import.
 * Confirming also opens the MitM/rewrite/scripts master switches the
 * module needs — enabling a module alone does not turn them on.
 */
@Composable
internal fun ModuleImportPage(
    config: ConfigInfo,
    onBack: () -> Unit,
    onSave: (JSONObject) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var conversion by remember { mutableStateOf<ModuleConversion?>(null) }
    var sourceText by remember { mutableStateOf("") }
    var sourceUrl by remember { mutableStateOf<String?>(null) }
    val policyChoices = remember { mutableStateMapOf<String, String>() }
    var openMitm by remember { mutableStateOf(true) }
    var openRewrite by remember { mutableStateOf(true) }
    var openScripts by remember { mutableStateOf(true) }
    var caNote by remember { mutableStateOf("") }

    fun preview(content: String, fromUrl: String?) {
        busy = true; error = ""
        scope.launch {
            runCatching {
                withContext(Dispatchers.Default) {
                    convertModuleText(content, "导入模块", fromUrl, knownOutboundTags(config))
                }
            }.onSuccess { result ->
                conversion = result; sourceText = content; sourceUrl = fromUrl
                policyChoices.clear()
                openMitm = result.needsMitm; openRewrite = result.needsRewrite
                openScripts = result.needsScripts
                caNote = if (result.needsMitm) {
                    val exists = withContext(Dispatchers.IO) {
                        runCatching { MitmCertificate(context).snapshot()["exists"] == true }
                            .getOrDefault(false)
                    }
                    if (exists) "CA 已生成；若未安装信任，HTTPS 改写/脚本不生效（MitM 页可安装）"
                    else "尚未生成 CA：HTTPS 改写/脚本需先在 MitM 页生成并安装信任 CA"
                } else ""
            }.onFailure { error = it.message ?: "转换失败"; conversion = null }
            busy = false
        }
    }

    ListScaffold("导入模块", onBack) {
        GroupTitle("模块链接")
        StashCard {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                BasicField(url, "https://… .sgmodule / .plugin / QX 配置", Modifier.fillMaxWidth()) { url = it }
            }
            Hairline()
            FormRow(if (busy) "拉取中…" else "拉取并预览", "", labelColor = StashColors.blue) {
                val target = url.trim()
                if (!busy && target.isNotEmpty()) {
                    busy = true; error = ""
                    scope.launch {
                        runCatching { HTTPClient.getString(target) }
                            .onSuccess { preview(it, target) }
                            .onFailure { error = friendlyError(it, "拉取失败"); busy = false }
                    }
                }
            }
        }
        GroupTitle("或粘贴内容")
        StashCard {
            MultilineField("模块内容", text, "粘贴 .sgmodule / .plugin / QX 片段 / .bbmd", minLines = 6) { text = it }
            Hairline()
            FormRow("预览转换", "", labelColor = StashColors.blue) {
                if (!busy && text.isNotBlank()) preview(text, null)
            }
        }
        if (error.isNotEmpty()) {
            Text(error, color = StashColors.red, fontSize = 13.sp,
                modifier = Modifier.padding(start = 4.dp, top = 6.dp))
        }
        conversion?.let { result ->
            GroupTitle("转换预览 · ${result.formatName}")
            StashCard {
                val shown = countLabels.entries.filter { (result.counts[it.key] ?: 0) > 0 }
                if (shown.isEmpty()) FormRow("没有可转换内容", "")
                shown.forEachIndexed { index, (key, label) ->
                    if (index > 0) Hairline()
                    FormRow(label, "${result.counts[key]}")
                }
            }
            if (result.unmappedPolicies.isNotEmpty()) {
                GroupTitle("策略映射")
                StashCard {
                    result.unmappedPolicies.forEachIndexed { index, policy ->
                        if (index > 0) Hairline()
                        SingleRefRow(
                            policy, policyChoices[policy] ?: "",
                            outboundSelectorOptions(config) +
                                RefOption("REJECT", "内置", "拒绝"),
                            allowEmpty = false,
                        ) { policyChoices[policy] = it }
                    }
                }
                GroupNote("模块规则里的策略名在当前配置不存在，请选择映射目标；不选则原样保留，启动时会报错。")
            }
            if (result.unsupported.isNotEmpty()) {
                GroupTitle("不支持（已跳过 ${result.unsupported.size} 项）")
                StashCard {
                    result.unsupported.take(30).forEachIndexed { index, item ->
                        if (index > 0) Hairline()
                        Text(item, fontSize = 13.sp, color = StashColors.secondary,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                    }
                    if (result.unsupported.size > 30) {
                        Hairline()
                        FormRow("…等 ${result.unsupported.size} 项", "")
                    }
                }
            }
            if (result.warnings.isNotEmpty()) {
                GroupTitle("提示")
                StashCard {
                    result.warnings.forEachIndexed { index, item ->
                        if (index > 0) Hairline()
                        Text(item, fontSize = 13.sp, color = StashColors.secondary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                    }
                }
            }
            GroupTitle("导入时打开")
            StashCard {
                var first = true
                if (result.needsMitm) {
                    ProcSwitchRow("MitM 解密", openMitm) { openMitm = it }; first = false
                }
                if (result.needsRewrite) {
                    if (!first) Hairline()
                    ProcSwitchRow("HTTP 改写", openRewrite) { openRewrite = it }; first = false
                }
                if (result.needsScripts) {
                    if (!first) Hairline()
                    ProcSwitchRow("脚本", openScripts) { openScripts = it }
                }
                if (!result.needsMitm && !result.needsRewrite && !result.needsScripts) {
                    FormRow("无需打开总开关", "")
                }
            }
            if (caNote.isNotEmpty()) GroupNote(caNote)
            Spacer(Modifier.height(16.dp))
            StashCard {
                FormRow("确认导入", "", labelColor = StashColors.blue) {
                    if (!busy) {
                        busy = true
                        scope.launch {
                            runCatching {
                                withContext(Dispatchers.Default) {
                                    convertModuleText(
                                        sourceText, "导入模块", sourceUrl,
                                        knownOutboundTags(config),
                                        policyChoices.filterValues { it.isNotEmpty() },
                                    )
                                }
                            }.onSuccess { final ->
                                val entry = JSONObject()
                                    .put("id", UUID.randomUUID().toString())
                                    .put("name", final.bbmd.optString("name").ifEmpty { "导入模块" })
                                    .put("content", final.bbmd.toString(2).replace("\\/", "/"))
                                    .put("enabled", true)
                                    .put("updated_at", System.currentTimeMillis())
                                sourceUrl?.let { entry.put("url", it) }
                                mutate(config, onSave) { root ->
                                    val experimental = root.ensureObject("experimental")
                                    experimental.ensureArray("modules").put(entry)
                                    if (final.needsMitm && openMitm) {
                                        experimental.ensureObject("mitm").put("enabled", true)
                                    }
                                    if (final.needsRewrite && openRewrite) {
                                        experimental.ensureObject("http_rewrite").put("enabled", true)
                                    }
                                    if (final.needsScripts && openScripts) {
                                        experimental.ensureObject("scripts").put("enabled", true)
                                    }
                                }
                                Snack.show("已导入模块「${entry.optString("name")}」")
                                onBack()
                            }.onFailure { error = it.message ?: "导入失败" }
                            busy = false
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** Read-only module detail: what this module contributes. */
@Composable
internal fun ModuleDetailPage(
    config: ConfigInfo,
    index: Int,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onSave: (JSONObject) -> Unit,
) {
    val module = modulesOf(config).getOrNull(index)
    ListScaffold(module?.optString("name")?.ifEmpty { "模块" } ?: "模块", onBack) {
        if (module == null) {
            GroupTitle("模块")
            StashCard { FormRow("模块已不存在", "") }
            return@ListScaffold
        }
        val bbmd = runCatching { JSONObject(module.optString("content")) }.getOrNull()
        GroupTitle("模块")
        StashCard {
            ProcSwitchRow("启用", module.optBoolean("enabled")) { value ->
                val rawIndex = modulesIndexedOf(config).getOrNull(index)?.first
                if (rawIndex != null) mutate(config, onSave) { root ->
                    root.optJSONObject("experimental")?.optJSONArray("modules")
                        ?.optJSONObject(rawIndex)?.put("enabled", value)
                }
            }
            if (module.optString("url").isNotEmpty()) {
                Hairline(); FormRow("来源", module.optString("url"))
            }
            val updated = module.optLong("updated_at")
            if (updated > 0) {
                Hairline()
                FormRow("最后更新",
                    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(updated)))
            }
            Hairline()
            FormRow("编辑名称 / URL / 内容", "", labelColor = StashColors.blue) { onEdit() }
        }
        if (bbmd == null) {
            GroupNote("模块内容不是 .bbmd JSON，无法展示贡献项。")
        } else {
            fun names(section: String, vararg keys: String): List<String> {
                val obj = bbmd.optJSONObject(section) ?: return emptyList()
                return keys.flatMap { key ->
                    obj.optJSONArray(key).toObjects().map {
                        it.optString("name").ifEmpty { it.optString("pattern") }
                            .ifEmpty { key }
                    }
                }
            }
            val rules = bbmd.optJSONObject("route")?.optJSONArray("rules")?.length() ?: 0
            val hosts = bbmd.optJSONObject("mitm")?.optJSONArray("hosts")?.let { array ->
                (0 until array.length()).map { array.optString(it) }
            } ?: emptyList()
            val rewrites = names("http_rewrite",
                "url_rewrite", "header_rewrite", "body_rewrite", "map_local", "map_remote")
            val scripts = names("scripts", "http", "stream", "cron", "event", "generic")
            val panels = bbmd.optJSONArray("panels").toObjects()
                .map { it.optString("title").ifEmpty { it.optString("name") } }
            GroupTitle("贡献项（由本模块生成）")
            StashCard {
                FormRow("路由规则", "$rules")
                Hairline(); FormRow("改写", "${rewrites.size}")
                Hairline(); FormRow("脚本", "${scripts.size}")
                Hairline(); FormRow("面板", "${panels.size}")
                Hairline(); FormRow("MitM 主机", "${hosts.size}")
            }
            @Composable fun listCard(title: String, items: List<String>) {
                if (items.isEmpty()) return
                GroupTitle(title)
                StashCard {
                    items.take(50).forEachIndexed { i, item ->
                        if (i > 0) Hairline()
                        Text(item, fontSize = 14.sp, color = StashColors.text,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                    }
                }
            }
            listCard("改写条目", rewrites)
            listCard("脚本条目", scripts)
            listCard("MitM 主机", hosts)
            listCard("面板", panels)
            GroupNote("贡献项随模块启用/停用生效，不写入基础配置；改写/脚本总开关在模块页手动区管理。")
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** Root one-click install/uninstall rows. su is requested only on tap. */
@Composable
private fun RootCaRows(
    exists: Boolean,
    rootManager: RootCaInstaller.Manager?,
    rootBusy: Boolean,
    onInstall: () -> Unit,
    onUninstall: () -> Unit,
) {
    Hairline()
    FormRow("Root 管理器", rootManager?.label ?: "未检测到")
    if (exists) {
        Hairline()
        FormRow(
            if (rootBusy) "Root 操作中…" else "一键安装到系统证书库（Root）", "",
            labelColor = StashColors.blue,
        ) { if (!rootBusy) onInstall() }
    }
    Hairline()
    FormRow(
        if (rootBusy) "Root 操作中…" else "一键卸载系统 CA（Root）", "",
        labelColor = StashColors.red,
    ) { if (!rootBusy) onUninstall() }
}

/** CA status / generate / export / install guide for the MitM page. */
@Composable
internal fun MitmCaSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf<Map<String, Any?>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var rootBusy by remember { mutableStateOf(false) }
    var rootMessage by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    // Detection only: looking for the manager app never requests su.
    val rootManager = remember { RootCaInstaller.detectManager(context) }

    fun refresh() {
        scope.launch {
            snapshot = withContext(Dispatchers.IO) {
                runCatching { MitmCertificate(context).snapshot() }.getOrNull()
            }
        }
    }
    LaunchedEffect(Unit) { refresh() }

    val exportCrt = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/x-x509-ca-cert")) { uri: Uri? ->
        if (uri != null) scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val cert = MitmCertificate(context)
                    val revision = cert.snapshot()["revision"] as String
                    val ca = cert.publicCertificate(revision)
                    context.contentResolver.openOutputStream(uri, "wt")?.use {
                        it.write(MitmCertificate.pem(ca).toByteArray(Charsets.US_ASCII))
                    } ?: error("无法写入")
                }
            }.onSuccess { Snack.show("已导出 CA 证书") }
                .onFailure { error = friendlyError(it, "导出失败") }
        }
    }
    val exportModule = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")) { uri: Uri? ->
        if (uri != null) scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val cert = MitmCertificate(context)
                    val revision = cert.snapshot()["revision"] as String
                    val ca = cert.publicCertificate(revision)
                    context.contentResolver.openOutputStream(uri, "wt")?.use {
                        MitmCertificateModule.write(context, it, ca)
                    } ?: error("无法写入")
                }
            }.onSuccess { Snack.show("已导出系统证书模块") }
                .onFailure { error = friendlyError(it, "导出失败") }
        }
    }

    val snap = snapshot
    val exists = snap?.get("exists") == true
    GroupTitle("CA 证书")
    StashCard {
        FormRow("状态", when {
            snap == null -> "读取中…"
            !exists -> "未生成"
            snap["systemTrusted"] == true -> "已生成 · 系统信任"
            snap["userTrusted"] == true -> "已生成 · 用户信任"
            else -> "已生成 · 未安装信任"
        })
        if (exists) {
            Hairline()
            FormRow("指纹", (snap["fingerprint"] as? String)?.take(16)?.plus("…") ?: "")
            Hairline()
            FormRow("到期", (snap["expiresAt"] as? Long)?.let {
                SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(it))
            } ?: "")
        }
        Hairline()
        FormRow(if (busy) "生成中…" else if (exists) "重新生成 CA" else "生成 CA", "",
            labelColor = StashColors.blue) {
            if (!busy) {
                busy = true; error = ""
                scope.launch {
                    runCatching {
                        withContext(Dispatchers.IO) {
                            val cert = MitmCertificate(context)
                            val revision = cert.snapshot()["revision"] as String
                            cert.generate(revision)
                        }
                    }.onSuccess {
                        Snack.show("CA 已生成，请导出并安装信任")
                        refresh()
                    }.onFailure { error = friendlyError(it, "生成失败") }
                    busy = false
                }
            }
        }
        if (exists) {
            Hairline()
            FormRow("导出证书（.crt）", "", labelColor = StashColors.blue) {
                exportCrt.launch("SBR-MITM-CA.crt")
            }
            Hairline()
            FormRow("导出系统证书模块（Root/Magisk）", "", labelColor = StashColors.blue) {
                exportModule.launch("SBR-MITM-CA-module.zip")
            }
            RootCaRows(exists, rootManager, rootBusy,
                onInstall = {
                    rootBusy = true; error = ""; rootMessage = ""
                    scope.launch {
                        runCatching {
                            withContext(Dispatchers.IO) {
                                val cert = MitmCertificate(context)
                                val revision = cert.snapshot()["revision"] as String
                                RootCaInstaller.install(context, cert.publicCertificate(revision))
                            }
                        }.onSuccess { result ->
                            if (result.ok) {
                                Snack.show("已安装到系统证书库")
                                rootMessage = result.message
                                refresh()
                            } else error = result.message
                        }.onFailure { error = friendlyError(it, "Root 安装失败") }
                        rootBusy = false
                    }
                },
                onUninstall = {
                    rootBusy = true; error = ""; rootMessage = ""
                    scope.launch {
                        runCatching {
                            withContext(Dispatchers.IO) {
                                val cert = MitmCertificate(context)
                                val ca = runCatching {
                                    cert.publicCertificate(cert.snapshot()["revision"] as String)
                                }.getOrNull()
                                RootCaInstaller.uninstall(context, ca)
                            }
                        }.onSuccess { result ->
                            if (result.ok) {
                                Snack.show("已卸载系统 CA")
                                rootMessage = result.message
                                refresh()
                            } else error = result.message
                        }.onFailure { error = friendlyError(it, "Root 卸载失败") }
                        rootBusy = false
                    }
                })
            Hairline()
            FormRow("打开系统安全设置安装", "", labelColor = StashColors.blue) {
                scope.launch {
                    runCatching {
                        val intent = if (Build.VERSION.SDK_INT >= 30) {
                            Intent(AndroidSettings.ACTION_SECURITY_SETTINGS)
                        } else {
                            val cert = withContext(Dispatchers.IO) {
                                val c = MitmCertificate(context)
                                c.publicCertificate(c.snapshot()["revision"] as String)
                            }
                            KeyChain.createInstallIntent()
                                .putExtra(KeyChain.EXTRA_CERTIFICATE, cert.encoded)
                                .putExtra(KeyChain.EXTRA_NAME, cert.subjectX500Principal.name)
                        }
                        context.startActivity(intent)
                    }.onFailure { error = friendlyError(it, "无法打开系统设置") }
                }
            }
        } else {
            RootCaRows(false, rootManager, rootBusy, onInstall = {}, onUninstall = {
                rootBusy = true; error = ""; rootMessage = ""
                scope.launch {
                    runCatching {
                        withContext(Dispatchers.IO) { RootCaInstaller.uninstall(context, null) }
                    }.onSuccess { result ->
                        if (result.ok) {
                            Snack.show("已卸载系统 CA")
                            rootMessage = result.message
                            refresh()
                        } else error = result.message
                    }.onFailure { error = friendlyError(it, "Root 卸载失败") }
                    rootBusy = false
                }
            })
        }
    }
    if (rootMessage.isNotEmpty()) {
        Text(rootMessage, color = StashColors.green, fontSize = 13.sp,
            modifier = Modifier.padding(start = 4.dp, top = 6.dp))
    }
    if (error.isNotEmpty()) {
        Text(error, color = StashColors.red, fontSize = 13.sp,
            modifier = Modifier.padding(start = 4.dp, top = 6.dp))
    }
    GroupNote(
        "有 Root（Magisk/KernelSU/APatch）：点「一键安装」才会请求 su，把 CA 公钥装入系统/APEX 证书库并生成开机重挂载模块；" +
            "私钥只留在本机密钥库，不出私有目录。点「一键卸载」恢复原证书库。" +
            "无 Root 手动引导：导出 .crt 到系统设置「加密与凭据 → 安装证书 → CA 证书」安装（用户证书，部分应用不信任用户 CA）。" +
            "重新生成后旧 CA 失效，需重新安装。生成/更换 CA 前请先停止服务。"
    )
}
