package io.nekohasekai.sfa.flutter

import android.content.Context
import java.io.OutputStream
import java.security.cert.X509Certificate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Creates a public-certificate-only module. It can be installed manually
 * through the root manager, or by the app's explicit one-click root flow
 * (RootCaInstaller), which stages these same files and runs install.sh
 * through su only after the user taps the install button.
 */
internal object MitmCertificateModule {
    private val assets = listOf("inject.sh", "post-fs-data.sh", "service.sh", "install.sh", "remove.sh", "NOTICE", "LICENSE",
        "META-INF/com/google/android/update-binary", "META-INF/com/google/android/updater-script")

    fun write(context: Context, output: OutputStream, certificate: X509Certificate) {
        certificate.checkValidity()
        require(certificate.basicConstraints >= 0 && certificate.keyUsage?.getOrNull(5) == true) { "Expected a CA certificate" }
        ZipOutputStream(output).use { zip ->
            fun add(name: String, body: () -> Unit) {
                zip.putNextEntry(ZipEntry(name))
                body()
                zip.closeEntry()
            }
            for (name in assets) add(name) { context.assets.open("mitm-ca/$name").use { it.copyTo(zip) } }
            add("module.prop") { zip.write(moduleProp(certificate).toByteArray(Charsets.UTF_8)) }
            add("skip_mount") { }
            add("cacert/${MitmCertificate.systemName(certificate)}") {
                zip.write(MitmCertificate.pem(certificate).toByteArray(Charsets.US_ASCII))
            }
        }
    }

    fun moduleProp(certificate: X509Certificate): String {
        val fingerprint = MitmCertificate.fingerprint(certificate)
        val shortFingerprint = fingerprint.take(12)
        val versionCode = 30000 + ((fingerprint.take(6).toIntOrNull(16) ?: 0) % 100000)
        return "id=bbox_mitm_ca\nname=SBR Root CA\nversion=3-$shortFingerprint\n" +
            "versionCode=$versionCode\nauthor=SBR\n" +
            "description=SBR MITM CA ($shortFingerprint). Public certificate only; " +
            "remounts the APEX/system CA stores at boot.\n"
    }
}
