package com.toshgate.filebrowser.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Palavras-passe dos servidores, para login automático.
 *
 * Cada palavra-passe é cifrada com AES-256-GCM usando uma chave do Android Keystore: a chave
 * vive no hardware seguro do telemóvel, não pode ser exportada e não vai em backups (o
 * manifest tem allowBackup="false"). Nas SharedPreferences fica só o texto cifrado e o IV.
 *
 * A chave não exige impressão digital de propósito: o login automático tem de funcionar em
 * segundo plano (ex.: o token expira a meio de um upload de horas). A impressão digital
 * protege a app inteira, ver AppLock.
 */
class CredentialStore(context: Context) {
    private val prefs = context.getSharedPreferences("credentials", Context.MODE_PRIVATE)

    fun hasPassword(serverId: String): Boolean = prefs.contains(ctKey(serverId))

    fun save(serverId: String, password: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val ciphertext = cipher.doFinal(password.toByteArray(Charsets.UTF_8))
        prefs.edit()
            .putString(ivKey(serverId), Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString(ctKey(serverId), Base64.encodeToString(ciphertext, Base64.NO_WRAP))
            .apply()
    }

    /** null se não houver palavra-passe guardada ou se já não for possível decifrá-la. */
    fun load(serverId: String): String? {
        val iv = prefs.getString(ivKey(serverId), null) ?: return null
        val ciphertext = prefs.getString(ctKey(serverId), null) ?: return null
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            String(cipher.doFinal(Base64.decode(ciphertext, Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (e: Exception) {
            // Chave apagada ou invalidada (ex.: dados restaurados noutro telemóvel): esquecer.
            forget(serverId)
            null
        }
    }

    fun forget(serverId: String) {
        prefs.edit().remove(ivKey(serverId)).remove(ctKey(serverId)).apply()
    }

    // --- Migração da v1.0 (uma única palavra-passe sem servidor associado) ---

    fun legacyUsername(): String = prefs.getString("username", "") ?: ""

    fun migrateLegacy(serverId: String) {
        val iv = prefs.getString("iv", null)
        val ciphertext = prefs.getString("password", null)
        val edit = prefs.edit().remove("username").remove("iv").remove("password")
        // A mesma chave do Keystore cifra tudo: basta mudar o texto cifrado de sítio.
        if (iv != null && ciphertext != null) {
            edit.putString(ivKey(serverId), iv).putString(ctKey(serverId), ciphertext)
        }
        edit.apply()
    }

    private fun ivKey(serverId: String) = "iv_$serverId"
    private fun ctKey(serverId: String) = "pw_$serverId"

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "filebrowser_credentials"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
