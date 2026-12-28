package com.example

import android.content.Context
import android.content.SharedPreferences
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

enum class LockType {
    NONE,
    BIOMETRIC,
    PIN,
    PATTERN
}

object AppLockCrypto {
    private const val SALT_BYTES = 16
    private const val PBKDF2_ITERATIONS = 65_536
    private const val KEY_BITS = 256
    private val secureRandom = SecureRandom()

    fun isValidPin(pin: String): Boolean {
        return pin.length in 4..8 && pin.all { it in '0'..'9' }
    }

    fun isValidPattern(dots: List<Int>): Boolean {
        if (dots.size < 4 || dots.size > 9) return false
        if (dots.any { it !in 0..8 }) return false
        return dots.distinct().size == dots.size
    }

    fun serializePattern(dots: List<Int>): String = dots.joinToString("-")

    fun generateSaltHex(): String {
        val bytes = ByteArray(SALT_BYTES)
        secureRandom.nextBytes(bytes)
        return bytesToHex(bytes)
    }

    fun hashSecret(secret: String, saltHex: String): String {
        val saltBytes = hexToBytes(saltHex) ?: ByteArray(0)
        val derived = try {
            val spec = PBEKeySpec(secret.toCharArray(), saltBytes, PBKDF2_ITERATIONS, KEY_BITS)
            try {
                SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec)
                    .encoded
            } finally {
                spec.clearPassword()
            }
        } catch (_: Exception) {
            val md = MessageDigest.getInstance("SHA-256")
            md.update(saltBytes)
            md.digest(secret.toByteArray(Charsets.UTF_8))
        }
        return bytesToHex(derived)
    }

    fun verifySecret(candidate: String, saltHex: String, expectedHashHex: String): Boolean {
        if (saltHex.isBlank() || expectedHashHex.isBlank()) return false
        val expectedBytes = hexToBytes(expectedHashHex) ?: return false
        val actualBytes = hexToBytes(hashSecret(candidate, saltHex)) ?: return false
        return MessageDigest.isEqual(actualBytes, expectedBytes)
    }

    private fun bytesToHex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(HEX_CHARS[v ushr 4])
            sb.append(HEX_CHARS[v and 0x0F])
        }
        return sb.toString()
    }

    private fun hexToBytes(hex: String): ByteArray? {
        if (hex.length % 2 != 0) return null
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(hex[i * 2], 16)
            val lo = Character.digit(hex[i * 2 + 1], 16)
            if (hi < 0 || lo < 0) return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    private const val HEX_CHARS = "0123456789abcdef"
}

class AppLockStateMachine(
    private val maxAttemptsBeforeLockout: Int = MAX_FAILED_ATTEMPTS,
    private val lockoutDurationMs: Long = DEFAULT_LOCKOUT_MS,
    private val relockGraceMs: Long = DEFAULT_RELOCK_GRACE_MS
) {
    companion object {
        const val MAX_FAILED_ATTEMPTS = 5
        const val DEFAULT_LOCKOUT_MS = 30_000L
        const val DEFAULT_RELOCK_GRACE_MS = 0L
    }

    var failedAttempts: Int = 0
        private set

    var lockoutUntilMs: Long = 0L
        private set

    var isLocked: Boolean = false

    fun remainingLockoutMs(nowMs: Long): Long {
        return (lockoutUntilMs - nowMs).coerceAtLeast(0L)
    }

    fun recordFailure(nowMs: Long): Long {
        failedAttempts++
        if (failedAttempts >= maxAttemptsBeforeLockout) {
            lockoutUntilMs = nowMs + lockoutDurationMs
            return lockoutDurationMs
        }
        return 0L
    }

    fun recordSuccess() {
        failedAttempts = 0
        lockoutUntilMs = 0L
        isLocked = false
    }

    fun shouldRelockOnResume(
        lockEnabled: Boolean,
        relockOnBackground: Boolean,
        pickerOpen: Boolean,
        backgroundDurationMs: Long
    ): Boolean {
        if (!lockEnabled) return false
        if (isLocked) return true
        if (!relockOnBackground || pickerOpen) return false
        return backgroundDurationMs >= relockGraceMs
    }
}

class AppLockManager(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    val stateMachine = AppLockStateMachine()

    fun getLockType(): LockType {
        val raw = prefs.getString(KEY_LOCK_TYPE, LockType.NONE.name) ?: LockType.NONE.name
        return try {
            LockType.valueOf(raw)
        } catch (_: Exception) {
            LockType.NONE
        }
    }

    fun isLockEnabled(): Boolean = getLockType() != LockType.NONE

    fun isBiometricEnabled(): Boolean {
        return when (getLockType()) {
            LockType.NONE -> false
            LockType.BIOMETRIC -> true
            LockType.PIN, LockType.PATTERN -> prefs.getBoolean(KEY_BIOMETRIC_COMPANION, false)
        }
    }

    fun isRelockOnBackgroundEnabled(): Boolean {
        return prefs.getBoolean(KEY_RELOCK_ON_BACKGROUND, true)
    }

    fun setRelockOnBackground(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_RELOCK_ON_BACKGROUND, enabled).commit()
    }

    fun setBiometricOnlyLock() {
        prefs.edit()
            .putString(KEY_LOCK_TYPE, LockType.BIOMETRIC.name)
            .putBoolean(KEY_BIOMETRIC_COMPANION, true)
            .remove(KEY_SECRET_SALT)
            .remove(KEY_SECRET_HASH)
            .commit()
    }

    fun setPinLock(pin: String, enableBiometric: Boolean): Boolean {
        if (!AppLockCrypto.isValidPin(pin)) return false
        val salt = AppLockCrypto.generateSaltHex()
        val hash = AppLockCrypto.hashSecret(pin, salt)
        prefs.edit()
            .putString(KEY_LOCK_TYPE, LockType.PIN.name)
            .putString(KEY_SECRET_SALT, salt)
            .putString(KEY_SECRET_HASH, hash)
            .putBoolean(KEY_BIOMETRIC_COMPANION, enableBiometric)
            .commit()
        return true
    }

    fun setPatternLock(dots: List<Int>, enableBiometric: Boolean): Boolean {
        if (!AppLockCrypto.isValidPattern(dots)) return false
        val salt = AppLockCrypto.generateSaltHex()
        val hash = AppLockCrypto.hashSecret(AppLockCrypto.serializePattern(dots), salt)
        prefs.edit()
            .putString(KEY_LOCK_TYPE, LockType.PATTERN.name)
            .putString(KEY_SECRET_SALT, salt)
            .putString(KEY_SECRET_HASH, hash)
            .putBoolean(KEY_BIOMETRIC_COMPANION, enableBiometric)
            .commit()
        return true
    }

    fun setBiometricCompanionEnabled(enabled: Boolean) {
        val type = getLockType()
        if (type == LockType.PIN || type == LockType.PATTERN) {
            prefs.edit().putBoolean(KEY_BIOMETRIC_COMPANION, enabled).commit()
        }
    }

    fun verifyPin(pin: String): Boolean {
        if (getLockType() != LockType.PIN) return false
        val salt = prefs.getString(KEY_SECRET_SALT, "").orEmpty()
        val hash = prefs.getString(KEY_SECRET_HASH, "").orEmpty()
        return AppLockCrypto.verifySecret(pin, salt, hash)
    }

    fun verifyPattern(dots: List<Int>): Boolean {
        if (getLockType() != LockType.PATTERN) return false
        val salt = prefs.getString(KEY_SECRET_SALT, "").orEmpty()
        val hash = prefs.getString(KEY_SECRET_HASH, "").orEmpty()
        return AppLockCrypto.verifySecret(AppLockCrypto.serializePattern(dots), salt, hash)
    }

    fun disableLock() {
        prefs.edit()
            .putString(KEY_LOCK_TYPE, LockType.NONE.name)
            .putBoolean(KEY_BIOMETRIC_COMPANION, false)
            .remove(KEY_SECRET_SALT)
            .remove(KEY_SECRET_HASH)
            .commit()
        stateMachine.recordSuccess()
    }

    fun describeLockStatus(): String {
        val type = getLockType()
        val bio = isBiometricEnabled()
        return when (type) {
            LockType.NONE -> "Off"
            LockType.BIOMETRIC -> "Fingerprint / Face"
            LockType.PIN -> if (bio) "PIN + Fingerprint / Face" else "PIN"
            LockType.PATTERN -> if (bio) "Pattern + Fingerprint / Face" else "Pattern"
        }
    }

    companion object {
        private const val PREFS_NAME = "pulse_horizon_lock"
        private const val KEY_LOCK_TYPE = "lock_type"
        private const val KEY_SECRET_SALT = "secret_salt"
        private const val KEY_SECRET_HASH = "secret_hash"
        private const val KEY_BIOMETRIC_COMPANION = "biometric_companion"
        private const val KEY_RELOCK_ON_BACKGROUND = "relock_on_background"
    }
}
