package br.com.smellsliketech.desktopcontrolremote

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import br.com.smellsliketech.desktopcontrolremote.protocol.ConnectionTarget
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class BiometricCredentialStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun canAuthenticate(): Boolean = BiometricManager.from(appContext)
        .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS

    fun hasCredential(target: ConnectionTarget): Boolean =
        prefs.contains(ciphertextKey(target)) && prefs.contains(ivKey(target))

    fun encryptionCryptoObject(): BiometricPrompt.CryptoObject {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        return BiometricPrompt.CryptoObject(cipher)
    }

    fun decryptionCryptoObject(target: ConnectionTarget): BiometricPrompt.CryptoObject {
        val iv = Base64.decode(prefs.getString(ivKey(target), null), Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return BiometricPrompt.CryptoObject(cipher)
    }

    fun save(target: ConnectionTarget, cryptoObject: BiometricPrompt.CryptoObject, password: String) {
        val cipher = requireNotNull(cryptoObject.cipher)
        val passwordBytes = password.toByteArray(Charsets.UTF_8)
        val encrypted = cipher.doFinal(passwordBytes)
        passwordBytes.fill(0)
        prefs.edit()
            .putString(ciphertextKey(target), Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .putString(ivKey(target), Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .apply()
    }

    fun decrypt(target: ConnectionTarget, cryptoObject: BiometricPrompt.CryptoObject): String {
        val encrypted = Base64.decode(prefs.getString(ciphertextKey(target), null), Base64.NO_WRAP)
        val plainBytes = requireNotNull(cryptoObject.cipher).doFinal(encrypted)
        return String(plainBytes, Charsets.UTF_8).also { plainBytes.fill(0) }
    }

    fun remove(target: ConnectionTarget) {
        prefs.edit()
            .remove(ciphertextKey(target))
            .remove(ivKey(target))
            .apply()
    }

    fun removeAll() {
        prefs.edit().clear().apply()
        try {
            val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (store.containsAlias(KEY_ALIAS)) {
                store.deleteEntry(KEY_ALIAS)
            }
        } catch (_: Exception) {
            // Keystore entry already absent or inaccessible
        }
    }

    fun resetKeystore() {
        removeAll()
    }

    private fun getOrCreateKey(): SecretKey {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val builder = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        } else {
            @Suppress("DEPRECATION")
            builder.setUserAuthenticationValidityDurationSeconds(-1)
        }
        generator.init(builder.build())
        return generator.generateKey()
    }

    fun targetId(target: ConnectionTarget): String {
        val identity = target.expectedFingerprint?.lowercase()
            ?: "${target.hosts.firstOrNull().orEmpty()}:${target.port}"
        return identity.replace(Regex("[^a-zA-Z0-9._:-]"), "_")
    }

    private fun ciphertextKey(target: ConnectionTarget) = "credential_${targetId(target)}"
    private fun ivKey(target: ConnectionTarget) = "iv_${targetId(target)}"

    companion object {
        private const val PREFS_NAME = "slt_dcr_biometric"
        private const val KEY_ALIAS = "slt_dcr_biometric_login_v1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}
