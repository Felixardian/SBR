package com.sbr.nativeapp

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// Deliberately no data-class toString() containing the credentials.
internal class DavAccount(val address: String, val user: String, val password: String) {
    val url = httpsUrl(address)
    init {
        require(url.query == null && url.ref == null && url.path.isNotEmpty() && !url.path.endsWith('/'))
        require(user.isNotBlank() && user.length <= 256 && ':' !in user && user.none(Char::isISOControl))
        require(password.isNotEmpty() && password.length <= 2048 && password.none(Char::isISOControl))
    }
    fun authorization(): String {
        val plain = "$user:$password".toByteArray()
        return try { "Basic " + Base64.getEncoder().encodeToString(plain) }
        finally { plain.fill(0) }
    }
    fun upload(json: String) {
        strictObject(json)
        transfer(url, authorization(), json.toByteArray())
    }
    fun download(): String = transfer(url, authorization(), null)
}

internal class DavVault(context: Context, private val alias: String = "rsbox.dav.v1") {
    private val vault = LocalVault(context, alias)
    fun save(account: DavAccount) {
        vault.save(JSONObject().put("address", account.address).put("user", account.user).put("password", account.password))
    }
    fun read(): DavAccount? = vault.read()?.let { data ->
        DavAccount(data.getString("address"), data.getString("user"), data.getString("password"))
    }
    fun clear() = vault.clear()
}

internal class LocalVault(context: Context, private val alias: String) {
    private val file = AtomicFile(File(context.noBackupFilesDir, alias))
    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private fun generate(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(spec)
            generateKey()
        }
    }
    fun save(data: JSONObject) {
        val key = store().getKey(alias, null) as? SecretKey ?: generate()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val plain = data.toString().toByteArray()
        val encrypted = try { cipher.doFinal(plain) } finally { plain.fill(0) }
        val iv = cipher.iv
        check(iv.size == 12)
        val stream = file.startWrite()
        try {
            stream.write(iv)
            stream.write(encrypted)
            file.finishWrite(stream)
        } catch (error: Throwable) {
            file.failWrite(stream)
            throw error
        }
    }
    fun read(): JSONObject? {
        if (!file.baseFile.exists()) return null
        val key = requireNotNull(store().getKey(alias, null))
        val bytes = file.readFully()
        require(bytes.size > 28)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
        val plain = cipher.doFinal(bytes, 12, bytes.size - 12)
        try {
            return JSONObject(plain.decodeToString())
        } finally { plain.fill(0) }
    }
    fun clear() {
        file.delete()
        store().deleteEntry(alias)
        check(!file.baseFile.exists())
    }
}

internal fun davError(e: Exception): String = when (e) {
    is HttpFailure -> when (e.code) {
        401, 403 -> "认证失败或权限不足"
        404, 409 -> "文件或上级目录不存在"
        in 300..399 -> "已拒绝重定向，请填写最终文件地址"
        507 -> "远端存储空间不足"
        else -> "服务器未接受请求（HTTP ${e.code}）"
    }
    is javax.net.ssl.SSLException -> "无法验证服务器的安全连接"
    is java.net.SocketTimeoutException -> "连接超时，请稍后重试"
    is java.io.IOException -> "传输失败，请检查网络和文件地址"
    else -> "操作失败，请检查配置格式、大小和内核兼容性"
}
