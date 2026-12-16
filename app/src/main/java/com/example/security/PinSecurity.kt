package com.example.security

import android.content.Context
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Cryptographic PIN hashing & verification (PBKDF2-HMAC-SHA256) with transparent
 * migration support for legacy plaintext numeric PINs.
 */
object PinSecurity {
    private const val PREFIX = "pbkdf2_sha256"
    private const val ITERATIONS = 100_000
    private const val SALT_BYTES = 16
    private const val KEY_BITS = 256
    private val secureRandom = SecureRandom()

    fun isValidPlainPin(raw: String): Boolean =
        raw.length in 4..8 && raw.all { it in '0'..'9' }

    fun isHashed(stored: String): Boolean {
        if (!stored.startsWith("$PREFIX$")) return false
        val parts = stored.split('$')
        return parts.size == 4 &&
            parts[1].toIntOrNull()?.let { it >= 10_000 } == true &&
            parts[2].length >= 16 &&
            parts[3].length >= 32
    }

    fun hashPin(plainPin: String): String {
        require(isValidPlainPin(plainPin)) { "PIN must be 4-8 ASCII digits" }
        val salt = ByteArray(SALT_BYTES)
        secureRandom.nextBytes(salt)
        val derived = deriveKey(plainPin, salt, ITERATIONS)
        return "$PREFIX$$ITERATIONS$${salt.toHex()}$${derived.toHex()}"
    }

    fun verifyPin(enteredPin: String, storedValue: String): Boolean {
        if (enteredPin.isEmpty() || storedValue.isEmpty()) return false
        return if (isHashed(storedValue)) {
            val parts = storedValue.split('$')
            val iterations = parts[1].toIntOrNull() ?: return false
            val salt = hexToBytes(parts[2]) ?: return false
            val expected = hexToBytes(parts[3]) ?: return false
            val actual = deriveKey(enteredPin, salt, iterations)
            MessageDigest.isEqual(actual, expected)
        } else {
            // Backward-compatible constant-time verification for legacy plaintext PINs
            MessageDigest.isEqual(
                enteredPin.toByteArray(Charsets.UTF_8),
                storedValue.toByteArray(Charsets.UTF_8)
            )
        }
    }

    fun upgradeIfLegacy(storedValue: String): String {
        if (storedValue.isEmpty() || isHashed(storedValue)) return storedValue
        val digits = storedValue.filter { it in '0'..'9' }.take(8)
        return if (isValidPlainPin(digits)) hashPin(digits) else ""
    }

    private fun deriveKey(pin: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, KEY_BITS)
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun ByteArray.toHex(): String =
        joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    private fun hexToBytes(hex: String): ByteArray? {
        if (hex.length % 2 != 0) return null
        return try {
            ByteArray(hex.length / 2) { idx ->
                hex.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
            }
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * Manages a dedicated subdirectory inside cacheDir for FileProvider sharing so
 * arbitrary cache files are never exposed, and prunes stale temporary exports.
 */
object SharedExportsCache {
    const val SUBDIR_NAME = "shared_exports"
    private const val DEFAULT_MAX_AGE_MS = 60L * 60L * 1000L // 1 hour

    fun getDir(context: Context): File {
        val dir = File(context.cacheDir, SUBDIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun cleanupStaleExports(context: Context, maxAgeMs: Long = DEFAULT_MAX_AGE_MS) {
        try {
            val now = System.currentTimeMillis()
            val dir = File(context.cacheDir, SUBDIR_NAME)
            if (dir.exists() && dir.isDirectory) {
                dir.listFiles()?.forEach { file ->
                    if (file.isFile && (now - file.lastModified() >= maxAgeMs)) {
                        file.delete()
                    }
                }
            }
            // Clean up any legacy sensitive exports previously placed directly in root cacheDir
            context.cacheDir.listFiles()?.forEach { file ->
                if (file.isFile) {
                    val lower = file.name.lowercase()
                    val isLegacyExport = lower.startsWith("naqdi-") &&
                        (lower.endsWith(".json") || lower.endsWith(".pdf") ||
                            lower.endsWith(".csv") || lower.endsWith(".xls") || lower.endsWith(".png"))
                    if (isLegacyExport) {
                        file.delete()
                    }
                }
            }
        } catch (_: Exception) {
        }
    }
}
