package com.autoexpensetracker.backup

import com.autoexpensetracker.Checks
import org.junit.Test
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

class BackupCryptoTest {
    private val checks = Checks()

    private fun opens(bytes: ByteArray, password: String): Boolean =
        try { BackupCrypto.decrypt(bytes, password); true } catch (e: Exception) { false }

    @Test
    fun allChecks() {
        val plain = "{\"note\":\"chai ₹20\"}".toByteArray(Charsets.UTF_8)
        val locked = BackupCrypto.encrypt(plain, "correct horse", 1000)
        checks.check("marked", BackupCrypto.isEncrypted(locked))
        checks.check("plain json not marked", !BackupCrypto.isEncrypted(plain))
        checks.check("round trip", BackupCrypto.decrypt(locked, "correct horse").contentEquals(plain))
        checks.check("wrong password", !opens(locked, "correct horsf"))
        checks.check("salted", !locked.contentEquals(BackupCrypto.encrypt(plain, "correct horse", 1000)))
        val damaged = locked.copyOf()
        damaged[damaged.size - 1] = (damaged[damaged.size - 1].toInt() xor 1).toByte()
        checks.check("damaged data", !opens(damaged, "correct horse"))
        val huge = locked.copyOf()
        huge[5] = 127
        checks.check("absurd count refused", !opens(huge, "correct horse"))
        checks.check("truncated", !opens(locked.copyOfRange(0, 20), "correct horse"))

        val salt = "salt-salt".toByteArray()
        val jdk = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec("pässword".toCharArray(), salt, 500, 256)).encoded
        checks.check("own key derivation matches", BackupCrypto.pbkdf2("pässword", salt, 500).contentEquals(jdk))

        checks.check("no password allowed", BackupCrypto.passwordProblem("", "") == null)
        checks.check("short refused", BackupCrypto.passwordProblem("abc", "abc") != null)
        checks.check("mismatch refused", BackupCrypto.passwordProblem("abcdefgh", "abcdefgi") != null)
        checks.check("repeat only refused", BackupCrypto.passwordProblem("", "abcdefgh") != null)
        checks.check("good password", BackupCrypto.passwordProblem("abcdefgh", "abcdefgh") == null)
        checks.assertAll()
    }
}
