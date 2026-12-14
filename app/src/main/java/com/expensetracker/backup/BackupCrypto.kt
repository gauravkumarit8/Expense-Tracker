package com.autoexpensetracker.backup

import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password protection for the backup file. Layout: "ETBK1", iteration count (4 bytes), salt (16),
 * IV (12), then AES-256-GCM ciphertext. Everything before the ciphertext is authenticated too.
 * The password is never stored, so a forgotten password cannot be recovered.
 */
object BackupCrypto {
    const val MIN_PASSWORD = 8
    const val ITERATIONS = 600000
    private const val MAX_ITERATIONS = 2000000
    private val MAGIC = "ETBK1".toByteArray(Charsets.US_ASCII)
    private const val SALT = 16
    private const val IV = 12
    private val HEADER = MAGIC.size + 4 + SALT + IV

    fun isEncrypted(bytes: ByteArray): Boolean =
        bytes.size >= MAGIC.size && MAGIC.indices.all { bytes[it] == MAGIC[it] }

    /** What is wrong with a new password, or null. An empty one means "no encryption". */
    fun passwordProblem(password: String, repeat: String): String? = when {
        password.isEmpty() && repeat.isEmpty() -> null
        password.length < MIN_PASSWORD -> "Use at least $MIN_PASSWORD characters"
        password != repeat -> "The passwords do not match"
        else -> null
    }

    fun encrypt(plain: ByteArray, password: String, iterations: Int = ITERATIONS): ByteArray {
        val random = SecureRandom()
        val salt = ByteArray(SALT)
        val iv = ByteArray(IV)
        random.nextBytes(salt)
        random.nextBytes(iv)
        val header = ByteBuffer.allocate(HEADER).put(MAGIC).putInt(iterations).put(salt).put(iv).array()
        val cipher = cipher(Cipher.ENCRYPT_MODE, deriveKey(password, salt, iterations), iv, header)
        return header + cipher.doFinal(plain)
    }

    /** @throws GeneralSecurityException for a wrong password or a damaged file. */
    fun decrypt(bytes: ByteArray, password: String): ByteArray {
        if (!isEncrypted(bytes) || bytes.size <= HEADER) throw GeneralSecurityException("Not a protected backup")
        val header = bytes.copyOfRange(0, HEADER)
        val buffer = ByteBuffer.wrap(header, MAGIC.size, HEADER - MAGIC.size)
        val iterations = buffer.int
        // A damaged count must not freeze the phone.
        if (iterations < 1 || iterations > MAX_ITERATIONS) throw GeneralSecurityException("Damaged backup")
        val salt = ByteArray(SALT)
        val iv = ByteArray(IV)
        buffer.get(salt)
        buffer.get(iv)
        val cipher = cipher(Cipher.DECRYPT_MODE, deriveKey(password, salt, iterations), iv, header)
        return cipher.doFinal(bytes, HEADER, bytes.size - HEADER)
    }

    private fun cipher(mode: Int, key: ByteArray, iv: ByteArray, header: ByteArray): Cipher {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(header)
        return cipher
    }

    private fun deriveKey(password: String, salt: ByteArray, iterations: Int): ByteArray = try {
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(password.toCharArray(), salt, iterations, 256)).encoded
    } catch (e: java.security.NoSuchAlgorithmException) {
        pbkdf2(password, salt, iterations) // Android 7 has no built-in SHA-256 version
    }

    /** PBKDF2-HMAC-SHA256 for a 32-byte key (one block). */
    internal fun pbkdf2(password: String, salt: ByteArray, iterations: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(password.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        var u = mac.doFinal(salt + byteArrayOf(0, 0, 0, 1))
        val out = u.copyOf()
        for (i in 1 until iterations) {
            u = mac.doFinal(u)
            for (j in out.indices) out[j] = (out[j].toInt() xor u[j].toInt()).toByte()
        }
        return out
    }
}
