package io.nekohasekai.libbox

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Host sealed storage for the Rust Tailscale identity.
 *
 * The kernel hands identity state to the host through the
 * PlatformCallbacks tailscaleSeal/tailscaleOpen callbacks;
 * here it is encrypted with a non-exportable AndroidKeyStore
 * AES-256/GCM key, so the on-disk state_directory only ever
 * holds ciphertext. The caller-supplied AAD is bound into
 * the GCM tag, so a sealed blob cannot be replayed under a
 * different identity/record.
 *
 * Wire format: iv (12 bytes) || ciphertext || GCM tag
 * (16 bytes, appended by the cipher).
 *
 * Every failure returns null and is logged without any key
 * material, AAD or plaintext. Null is a hard error for the
 * kernel: there is deliberately no plaintext fallback. If
 * the Keystore key is permanently invalidated (lock-screen
 * change, keystore reset), the sealed identity is
 * unrecoverable and the node must re-register.
 *
 * Calls arrive on kernel worker threads; all entry points
 * are synchronized so concurrent seal/open cannot race key
 * creation.
 */
internal object TailscaleKeystore {
    private const val TAG = "TailscaleKeystore"
    private const val KEY_ALIAS = "sbr_tailscale_identity_v1"
    private const val KEYSTORE = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    @Synchronized
    fun seal(aad: ByteArray, clear: ByteArray): ByteArray? = try {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        check(iv != null && iv.size == IV_BYTES) { "unexpected GCM IV length" }
        if (aad.isNotEmpty()) cipher.updateAAD(aad)
        iv + cipher.doFinal(clear)
    } catch (error: KeyPermanentlyInvalidatedException) {
        Log.w(
            TAG,
            "tailscaleSeal: Keystore key permanently invalidated; " +
                "sealed Tailscale identity is unrecoverable and must re-register",
        )
        null
    } catch (error: Throwable) {
        Log.w(TAG, "tailscaleSeal failed: ${error.javaClass.simpleName}")
        null
    }

    @Synchronized
    fun open(aad: ByteArray, sealed: ByteArray): ByteArray? = try {
        check(sealed.size > IV_BYTES + TAG_BITS / 8) { "sealed blob too short" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            key(),
            GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES),
        )
        if (aad.isNotEmpty()) cipher.updateAAD(aad)
        cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
    } catch (error: KeyPermanentlyInvalidatedException) {
        Log.w(
            TAG,
            "tailscaleOpen: Keystore key permanently invalidated; " +
                "sealed Tailscale identity is unrecoverable and must re-register",
        )
        null
    } catch (error: Throwable) {
        Log.w(TAG, "tailscaleOpen failed: ${error.javaClass.simpleName}")
        null
    }

    /**
     * Existing key under [KEY_ALIAS], or a freshly generated
     * one. Callers hold this object's monitor, so generation
     * cannot race. A key that exists but is unusable (e.g.
     * invalidated) is NOT silently replaced: replacing it
     * would orphan previously sealed state while looking
     * like success; the cipher init surfaces the failure.
     */
    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }
}
