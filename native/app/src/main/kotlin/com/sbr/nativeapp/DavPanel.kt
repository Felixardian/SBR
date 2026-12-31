package com.sbr.nativeapp

import android.view.WindowManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.*
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.*
import androidx.compose.foundation.border
import kotlinx.coroutines.*

private enum class DavAction { UPLOAD, RESTORE, FORGET }

@Composable internal fun DavPanel(a: MainActivity) {
    val scope = rememberCoroutineScope()
    val vault = remember { DavVault(a.applicationContext) }
    var address by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf<DavAction?>(null) }
    // Keep sensitive fields out of saved state, recents and screenshots.
    DisposableEffect(a) {
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        val ours = a.window.attributes.flags and flag == 0
        if (ours) a.window.addFlags(flag)
        onDispose { if (ours) a.window.clearFlags(flag) }
    }
    fun runTask(task: suspend () -> String) {
        busy = true
        status = ""
        scope.launch {
            try { status = task() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { status = davError(e) }
            finally { busy = false }
        }
    }
    LaunchedEffect(vault) {
        try {
            withContext(Dispatchers.IO) { vault.read() }?.let {
                address = it.address
                user = it.user
                secret = it.password
                status = "已读取本机账号"
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { status = "本机凭据不可用，请清除后重新保存" }
        finally { busy = false }
    }
    fun account(): DavAccount? = runCatching { DavAccount(address.trim(), user.trim(), secret) }
        .onFailure { status = "请填写 HTTPS 文件地址、用户名和密码，地址不能带账号、查询参数或片段。" }
        .getOrNull()
    Caption("WebDAV")
    Group {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Label("远端配置文件", 17, weight = FontWeight.Medium)
            Hint("填写已存在目录中的完整文件地址，例如 https://example.org/dav/RsBox.json")
            Gap(12)
            Field(address, "HTTPS 文件地址") {
                if (!busy && it != address) { address = it.take(8192); secret = ""; status = "" }
            }
            Gap(12)
            Field(user, "用户名") {
                if (!busy && it != user) { user = it.take(256); secret = ""; status = "" }
            }
            Gap(12)
            BasicTextField(secret, { if (!busy) { secret = it.take(2048); status = "" } },
                Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .border(1.dp, palette.dim.copy(.55f), RoundedCornerShape(12.dp)).padding(14.dp)
                    .semantics { contentDescription = "密码或应用专用密码"; password() },
                singleLine = true, enabled = !busy,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                textStyle = TextStyle(color = palette.ink, fontSize = 16.sp),
                cursorBrush = SolidColor(palette.primary),
                decorationBox = { input -> Box { if (secret.isEmpty()) Label("密码或应用专用密码", 15, palette.dim); input() } })
            Hint("点保存后，账号与地址由 Android Keystore 加密保存在本机。修改地址或用户名需重新输入密码。")
            Row {
                TextAction("保存到本机") {
                    if (!busy) account()?.let { value ->
                        runTask {
                            withContext(Dispatchers.IO) { vault.save(value) }
                            "已加密保存"
                        }
                    }
                }
                TextAction("清除凭据") { if (!busy) confirm = DavAction.FORGET }
            }
        }
        Rule(16)
        FormRow("上传当前配置", a.profile?.name ?: "未选择", Glyph.CLOUD) {
            if (!busy) when {
                a.profile == null -> a.open(Page.PROFILES)
                account() != null -> confirm = DavAction.UPLOAD
            }
        }
        Rule()
        FormRow("下载并恢复", "新建副本", Glyph.DOWNLOAD, Tint.teal) {
            if (!busy && account() != null) confirm = DavAction.RESTORE
        }
    }
    if (busy || status.isNotEmpty()) Hint(if (busy) "正在处理…" else status)
    Gap(22)
    Caption("本地文件")
    confirm?.let { action ->
        val prompt = when (action) {
            DavAction.FORGET -> "清除本机凭据" to "清除账号、密码和文件地址，不影响配置或远端文件。"
            DavAction.UPLOAD -> "覆盖远端文件" to "将当前配置上传到 ${account()?.url?.authority}。远端保存原始 JSON，可能包含节点凭据。只使用可信服务器。"
            DavAction.RESTORE -> "恢复配置" to "从 ${account()?.url?.authority} 下载并校验，作为新配置选中，保留本机原件。"
        }
        Confirm(prompt.first, prompt.second, { confirm = null }) {
            confirm = null
            when (action) {
                DavAction.FORGET -> runTask {
                    withContext(Dispatchers.IO) { vault.clear() }
                    address = ""
                    user = ""
                    secret = ""
                    "已清除本机凭据"
                }
                DavAction.UPLOAD -> {
                    val current = a.profile
                    val value = account()
                    if (current != null && value != null) runTask {
                        val json = a.profileJson(current.id)
                        withContext(Dispatchers.IO) { value.upload(json) }
                        "上传成功"
                    }
                }
                DavAction.RESTORE -> account()?.let { value ->
                    if (a.locked || a.running) status = "请先断开 VPN 并等待服务就绪"
                    else runTask {
                        val json = withContext(Dispatchers.IO) { value.download() }
                        a.restoreBackup(json)
                    }
                }
            }
        }
    }
}
