package io.nekohasekai.sfa.flutter

import android.content.Context
import java.io.File
import java.security.cert.X509Certificate

/**
 * One-click root installation of the SBR MitM CA into the system trust
 * store, including the Android 14+/17 APEX Conscrypt store
 * (/apex/com.android.conscrypt/cacerts).
 *
 * Safety contract:
 *  - Detection never runs su; it only looks for the manager app / known
 *    paths. su is requested exclusively from [install]/[uninstall], which
 *    the UI calls only after an explicit button tap.
 *  - Only the public certificate is staged, in the app private directory.
 *    The private key stays in AndroidKeyStore and never leaves it.
 *  - install.sh copies the original CA set into a tmpfs, adds the SBR CA,
 *    verifies the staged and mounted counts are original+1 (rolling back
 *    the store, and the whole install, on mismatch), bind-mounts over the
 *    APEX/system stores, and nsenter-injects init, zygote/zygote64 and
 *    every already-started app mount namespace. The generated
 *    Magisk/KernelSU/APatch module remounts at boot.
 *  - uninstall removes the boot module and unmounts those tmpfs stores,
 *    restoring the stock certificate stores without a reboot in the
 *    common case.
 */
internal object RootCaInstaller {

    enum class Manager(val label: String, val packages: List<String>, val paths: List<String>) {
        MAGISK(
            "Magisk",
            listOf("com.topjohnwu.magisk"),
            listOf("/data/adb/magisk", "/sbin/.magisk"),
        ),
        KERNELSU(
            "KernelSU",
            listOf("me.weishu.kernelsu"),
            listOf("/data/adb/ksu"),
        ),
        APATCH(
            "APatch",
            listOf("me.bmax.apatch"),
            listOf("/data/adb/ap"),
        ),
    }

    data class Result(
        val ok: Boolean,
        val message: String,
        val manager: String? = null,
        val pending: Boolean = false,
        val output: String = "",
    )

    private val stageAssets = listOf(
        "inject.sh", "post-fs-data.sh", "service.sh", "install.sh", "remove.sh",
        "NOTICE", "LICENSE",
    )

    /** Manager detection without su: installed manager app or known path. */
    fun detectManager(
        context: Context,
        packageInstalled: (String) -> Boolean = { name ->
            runCatching {
                context.packageManager.getPackageInfo(name, 0)
                true
            }.getOrDefault(false)
        },
        pathExists: (String) -> Boolean = { File(it).exists() },
    ): Manager? = Manager.entries.firstOrNull { manager ->
        manager.packages.any(packageInstalled) || manager.paths.any(pathExists)
    }

    fun install(context: Context, certificate: X509Certificate): Result {
        certificate.checkValidity()
        require(certificate.basicConstraints >= 0 && certificate.keyUsage?.getOrNull(5) == true) {
            "Expected a CA certificate"
        }
        val stage = stage(context, certificate)
        return try {
            runSu("sh ${shellQuote(File(stage, "install.sh").absolutePath)}")
        } finally {
            stage.deleteRecursively()
        }
    }

    fun uninstall(context: Context, certificate: X509Certificate?): Result {
        // Stage the public certificate too so mounts can be identified and
        // removed even if the boot module directory is already gone.
        val stage = certificate?.let { stage(context, it) }
            ?: stageScriptsOnly(context)
        return try {
            val certArg = certificate?.let {
                " ${shellQuote(File(stage, "cacert/${MitmCertificate.systemName(it)}").absolutePath)}"
            } ?: ""
            runSu(
                "sh ${shellQuote(File(stage, "remove.sh").absolutePath)}" +
                    " /data/adb/modules/bbox_mitm_ca$certArg",
            )
        } finally {
            stage.deleteRecursively()
        }
    }

    private fun stage(context: Context, certificate: X509Certificate): File {
        val stage = stageScriptsOnly(context)
        File(stage, "module.prop").writeText(
            MitmCertificateModule.moduleProp(certificate), Charsets.UTF_8,
        )
        File(stage, "skip_mount").writeText("")
        val cacert = File(stage, "cacert").apply { mkdirs() }
        val pem = MitmCertificate.pem(certificate)
        require(!pem.contains("PRIVATE KEY")) { "Refusing to stage a private key" }
        File(cacert, MitmCertificate.systemName(certificate))
            .writeText(pem, Charsets.US_ASCII)
        restrict(stage)
        return stage
    }

    private fun stageScriptsOnly(context: Context): File {
        val stage = File(context.noBackupFilesDir, "root-ca-stage")
        stage.deleteRecursively()
        stage.mkdirs()
        for (name in stageAssets) {
            context.assets.open("mitm-ca/$name").use { input ->
                File(stage, name).outputStream().use { input.copyTo(it) }
            }
        }
        restrict(stage)
        return stage
    }

    /** Private staging: only this app (and root, after the tap) can read it. */
    private fun restrict(stage: File) {
        stage.walkTopDown().forEach { file ->
            file.setReadable(false, false)
            file.setWritable(false, false)
            file.setExecutable(false, false)
            file.setReadable(true, true)
            file.setWritable(true, true)
            if (file.isDirectory) file.setExecutable(true, true)
        }
    }

    internal fun shellQuote(value: String): String =
        "'" + value.replace("'", "'\\''") + "'"

    internal fun parseResult(exitCode: Int, output: String): Result {
        val manager = output.lineSequence()
            .firstOrNull { it.startsWith("SBR_ROOT_MANAGER=") }
            ?.removePrefix("SBR_ROOT_MANAGER=")?.trim()
        val pending = output.lineSequence()
            .firstOrNull { it.startsWith("SBR_ROOT_PENDING=") }
            ?.removePrefix("SBR_ROOT_PENDING=")?.trim()
        val ok = output.lineSequence()
            .firstOrNull { it.startsWith("SBR_ROOT_OK=") }
            ?.removePrefix("SBR_ROOT_OK=")?.trim()
        val error = output.lineSequence()
            .firstOrNull { it.startsWith("SBR_ROOT_ERROR=") }
            ?.removePrefix("SBR_ROOT_ERROR=")?.trim()
        return when {
            exitCode == 0 && ok != null -> Result(
                ok = true,
                message = if (pending != null) "$ok；$pending" else ok,
                manager = manager,
                pending = pending != null,
                output = output,
            )
            error != null -> Result(false, error, manager, output = output)
            exitCode != 0 -> Result(
                false,
                "Root 操作失败（退出码 $exitCode）：可能未授予 su，或 Root 管理器拒绝。" +
                    "无 Root 请按手动引导安装用户 CA。",
                manager,
                output = output,
            )
            else -> Result(false, "Root 操作未返回确认结果，请查看系统证书状态后重试", manager, output = output)
        }
    }

    private fun runSu(command: String): Result {
        val process = try {
            ProcessBuilder("su", "-c", command)
                .redirectErrorStream(true)
                .start()
        } catch (error: Exception) {
            return Result(
                false,
                "无法请求 Root（su 不可用）：${error.message ?: "未知错误"}。" +
                    "无 Root 请按手动引导安装用户 CA。",
            )
        }
        val output = StringBuilder()
        val reader = Thread {
            runCatching {
                process.inputStream.bufferedReader().forEachLine { line ->
                    synchronized(output) {
                        if (output.length < 64 * 1024) output.appendLine(line)
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        // minSdk 24 has no Process.waitFor(timeout)/destroyForcibly (API 26).
        val deadline = System.currentTimeMillis() + 180_000
        var finished = false
        while (System.currentTimeMillis() < deadline) {
            finished = runCatching { process.exitValue(); true }.getOrDefault(false)
            if (finished) break
            Thread.sleep(200)
        }
        if (!finished) {
            process.destroy()
            return Result(false, "Root 操作超时，已停止；请确认 su 授权弹窗后重试")
        }
        reader.join(2_000)
        return parseResult(process.exitValue(), synchronized(output) { output.toString() })
    }
}
