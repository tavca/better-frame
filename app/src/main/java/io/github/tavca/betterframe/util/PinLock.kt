package io.github.tavca.betterframe.util

import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Stores the PIN or password as a salted hash, as "salt:hash". */
object PinLock {
    /** The strongest that Android 5 has. */
    private const val ALGORITHM = "PBKDF2WithHmacSHA1"
    private const val ITERATIONS = 20_000

    fun hash(secret: String): String {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        return b64(salt) + ":" + b64(derive(secret, salt))
    }

    fun matches(secret: String, stored: String): Boolean = runCatching {
        val (salt, hash) = stored.split(":", limit = 2).map { Base64.decode(it, Base64.NO_WRAP) }
        MessageDigest.isEqual(hash, derive(secret, salt))
    }.getOrDefault(false)

    private fun derive(secret: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance(ALGORITHM).generateSecret(PBEKeySpec(secret.toCharArray(), salt, ITERATIONS, 160)).encoded

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
}
