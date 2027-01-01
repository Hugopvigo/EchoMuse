package io.echomuse.app.service

import android.content.Context
import android.os.SystemClock
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Local owner PIN store using salted PBKDF2WithHmacSHA256 (120,000 iterations, 16-byte salt),
 * constant-time comparison, and monotonic exponential backoff capped at 15 minutes.
 */
object OwnerPin {
    private const val PREFS_NAME = "owner_pin"
    private const val KEY_HASH = "pin_hash"
    private const val KEY_SALT = "pin_salt"
    private const val KEY_FAIL_COUNT = "fail_count"
    private const val KEY_LOCK_UNTIL_ELAPSED = "lock_until_elapsed"

    private const val PBKDF2_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val ITERATIONS = 120_000
    private const val SALT_BYTES = 16
    private const val KEY_BITS = 256

    internal const val INITIAL_BACKOFF_SEC = 30
    internal const val MAX_BACKOFF_SEC = 15 * 60
    internal const val MAX_BACKOFF_MS = MAX_BACKOFF_SEC * 1000L

    private val PIN_REGEX = Regex("^[0-9]{6,8}$")
    private val random = SecureRandom()

    sealed class VerifyResult {
        object OK : VerifyResult()
        data class WRONG(val waitSec: Int) : VerifyResult()
        data class LOCKED(val remainingSec: Int) : VerifyResult()
    }

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isSet(ctx: Context): Boolean {
        val p = prefs(ctx)
        return !p.getString(KEY_HASH, null).isNullOrEmpty() &&
            !p.getString(KEY_SALT, null).isNullOrEmpty()
    }

    fun setPin(ctx: Context, pin: String) {
        if (!PIN_REGEX.matches(pin)) {
            throw IllegalArgumentException("PIN must be 6 to 8 digits")
        }
        val salt = ByteArray(SALT_BYTES)
        random.nextBytes(salt)
        val hash = deriveHash(pin, salt)
        val encoder = Base64.getEncoder()
        prefs(ctx).edit()
            .putString(KEY_SALT, encoder.encodeToString(salt))
            .putString(KEY_HASH, encoder.encodeToString(hash))
            .putInt(KEY_FAIL_COUNT, 0)
            .putLong(KEY_LOCK_UNTIL_ELAPSED, 0L)
            .apply()
    }

    fun clearPin(ctx: Context) {
        prefs(ctx).edit()
            .remove(KEY_HASH)
            .remove(KEY_SALT)
            .putInt(KEY_FAIL_COUNT, 0)
            .putLong(KEY_LOCK_UNTIL_ELAPSED, 0L)
            .apply()
    }

    fun verify(
        ctx: Context,
        pin: String,
        nowElapsedMs: Long = SystemClock.elapsedRealtime(),
    ): VerifyResult {
        val p = prefs(ctx)
        val storedHashB64 = p.getString(KEY_HASH, null)
        val storedSaltB64 = p.getString(KEY_SALT, null)
        if (storedHashB64.isNullOrEmpty() && storedSaltB64.isNullOrEmpty()) {
            return VerifyResult.OK
        }
        if (storedHashB64.isNullOrEmpty() || storedSaltB64.isNullOrEmpty()) {
            return VerifyResult.WRONG(INITIAL_BACKOFF_SEC)
        }

        val lockUntil = p.getLong(KEY_LOCK_UNTIL_ELAPSED, 0L)
        if (lockUntil > nowElapsedMs) {
            val rawRemaining = lockUntil - nowElapsedMs
            val clampedRemaining = if (rawRemaining > MAX_BACKOFF_MS) {
                p.edit().putLong(KEY_LOCK_UNTIL_ELAPSED, nowElapsedMs + MAX_BACKOFF_MS).apply()
                MAX_BACKOFF_MS
            } else {
                rawRemaining
            }
            val remainingSec = ((clampedRemaining + 999L) / 1000L).toInt().coerceAtLeast(1)
            return VerifyResult.LOCKED(remainingSec)
        }

        val decoder = Base64.getDecoder()
        val storedHash = runCatching { decoder.decode(storedHashB64) }.getOrNull()
            ?: return VerifyResult.WRONG(INITIAL_BACKOFF_SEC)
        val storedSalt = runCatching { decoder.decode(storedSaltB64) }.getOrNull()
            ?: return VerifyResult.WRONG(INITIAL_BACKOFF_SEC)

        val candidate = deriveHash(pin, storedSalt)
        if (MessageDigest.isEqual(candidate, storedHash)) {
            p.edit()
                .putInt(KEY_FAIL_COUNT, 0)
                .putLong(KEY_LOCK_UNTIL_ELAPSED, 0L)
                .apply()
            return VerifyResult.OK
        }

        val fails = p.getInt(KEY_FAIL_COUNT, 0) + 1
        val shift = (fails - 1).coerceIn(0, 10)
        val waitSec = (INITIAL_BACKOFF_SEC.toLong() shl shift)
            .coerceAtMost(MAX_BACKOFF_SEC.toLong())
            .toInt()
        val nextLockUntil = nowElapsedMs + waitSec * 1000L
        p.edit()
            .putInt(KEY_FAIL_COUNT, fails)
            .putLong(KEY_LOCK_UNTIL_ELAPSED, nextLockUntil)
            .apply()
        return VerifyResult.WRONG(waitSec)
    }

    private fun deriveHash(pin: String, salt: ByteArray): ByteArray {
        val chars = pin.toCharArray()
        val spec = PBEKeySpec(chars, salt, ITERATIONS, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance(PBKDF2_ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }
}
