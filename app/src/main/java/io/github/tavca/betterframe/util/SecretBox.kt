package io.github.tavca.betterframe.util

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.annotation.RequiresApi
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts small secrets (WebDAV passwords) with a key in the Android Keystore.
 * Android 5.x has no app-usable AES keystore; there the secret is only base64 encoded and
 * protected by the app sandbox alone.
 */
object SecretBox {
    private const val ALIAS = "betterframe-secrets"
    private const val PREFIX_GCM = "g1:"
    private const val PREFIX_PLAIN = "p1:"

    fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        if (Build.VERSION.SDK_INT < 23) return PREFIX_PLAIN + b64(plain.toByteArray())
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            PREFIX_GCM + b64(cipher.iv) + ":" + b64(cipher.doFinal(plain.toByteArray()))
        }.getOrElse { PREFIX_PLAIN + b64(plain.toByteArray()) }
    }

    fun decrypt(stored: String): String {
        if (stored.isEmpty()) return ""
        return runCatching {
            when {
                stored.startsWith(PREFIX_PLAIN) -> String(unb64(stored.removePrefix(PREFIX_PLAIN)))
                stored.startsWith(PREFIX_GCM) && Build.VERSION.SDK_INT >= 23 -> {
                    val (iv, data) = stored.removePrefix(PREFIX_GCM).split(":", limit = 2)
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, unb64(iv)))
                    String(cipher.doFinal(unb64(data)))
                }
                else -> ""
            }
        }.getOrDefault("")
    }

    @RequiresApi(23)
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    private fun unb64(s: String) = Base64.decode(s, Base64.NO_WRAP)
}
