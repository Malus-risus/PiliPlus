package com.example.piliplus.core.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal data class WebDavCredentialRead(val setting: JsonObject, val error: String? = null)

/** A broken password must not hide unrelated preferences or reactivate a stale plaintext value. */
internal fun readWebDavPassword(setting: JsonObject, encrypted: String?, decrypt: (String) -> String): WebDavCredentialRead {
    if (encrypted == null) return WebDavCredentialRead(setting)
    val withoutPassword = JsonObject(setting - "webdavPassword")
    return try { WebDavCredentialRead(JsonObject(withoutPassword + ("webdavPassword" to JsonPrimitive(decrypt(encrypted))))) }
    catch (cancelled: CancellationException) { throw cancelled }
    catch (_: Exception) { WebDavCredentialRead(withoutPassword, "无法读取 WebDAV 密码，请重新保存配置") }
}

/** Only the WebDAV password is encrypted; the key never leaves Android Keystore. */
internal class WebDavCredentialEncryption {
    private val alias = "piliplus.webdav.aes.v1"

    @Synchronized
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
        }.generateKey()
    }

    fun encrypt(password: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        return Base64.encodeToString(cipher.iv + cipher.doFinal(password.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }

    fun decrypt(encrypted: String): String {
        val bytes = Base64.decode(encrypted, Base64.NO_WRAP)
        require(bytes.size >= 28) { "WebDAV 密码存储无效" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        return cipher.doFinal(bytes.copyOfRange(12, bytes.size)).toString(Charsets.UTF_8)
    }
}
