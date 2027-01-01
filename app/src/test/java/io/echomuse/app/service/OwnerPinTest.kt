package io.echomuse.app.service

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class OwnerPinTest {

    private lateinit var ctx: Context

    @Before
    fun setUp() {
        ctx = FakePrefsContext()
    }

    @Test
    fun setVerifyAndClearPin_worksWithPbkdf2() {
        assertFalse(OwnerPin.isSet(ctx))
        assertEquals(OwnerPin.VerifyResult.OK, OwnerPin.verify(ctx, "000000", nowElapsedMs = 1_000L))

        OwnerPin.setPin(ctx, "482913")
        assertTrue(OwnerPin.isSet(ctx))
        assertEquals(OwnerPin.VerifyResult.OK, OwnerPin.verify(ctx, "482913", nowElapsedMs = 2_000L))

        val wrong = OwnerPin.verify(ctx, "999999", nowElapsedMs = 3_000L)
        assertEquals(OwnerPin.VerifyResult.WRONG(30), wrong)

        OwnerPin.clearPin(ctx)
        assertFalse(OwnerPin.isSet(ctx))
        assertEquals(OwnerPin.VerifyResult.OK, OwnerPin.verify(ctx, "anything", nowElapsedMs = 4_000L))
    }

    @Test
    fun setPin_rejectsInvalidPinFormats() {
        val badPins = listOf("", "123", "1234", "12345", "123456789", "12a456", " 123456", "123456 ")
        for (pin in badPins) {
            try {
                OwnerPin.setPin(ctx, pin)
                fail("PIN should have been rejected: '$pin'")
            } catch (_: IllegalArgumentException) {
                // Expected
            }
        }
        OwnerPin.setPin(ctx, "12345678")
        assertTrue(OwnerPin.isSet(ctx))
        assertEquals(OwnerPin.VerifyResult.OK, OwnerPin.verify(ctx, "12345678", nowElapsedMs = 1_000L))
    }

    @Test
    fun verify_exponentialBackoffDoublesAndCapsAtFifteenMinutes() {
        OwnerPin.setPin(ctx, "135791")
        val expectedWaits = listOf(30, 60, 120, 240, 480, 900, 900)
        var nowMs = 10_000L

        for (expectedSec in expectedWaits) {
            val res = OwnerPin.verify(ctx, "000000", nowElapsedMs = nowMs)
            assertEquals(OwnerPin.VerifyResult.WRONG(expectedSec), res)

            // Attempting again mid-lockout returns LOCKED with remaining seconds
            val midRes = OwnerPin.verify(ctx, "135791", nowElapsedMs = nowMs + 10_000L)
            assertEquals(OwnerPin.VerifyResult.LOCKED(expectedSec - 10), midRes)

            nowMs += expectedSec * 1000L
        }

        // After lockout expires, correct PIN succeeds and resets backoff to 30s
        assertEquals(OwnerPin.VerifyResult.OK, OwnerPin.verify(ctx, "135791", nowElapsedMs = nowMs))
        assertEquals(OwnerPin.VerifyResult.WRONG(30), OwnerPin.verify(ctx, "999999", nowElapsedMs = nowMs + 1_000L))
    }

    @Test
    fun verify_capsRemainingLockoutAtFifteenMinutesIfElapsedClockResets() {
        OwnerPin.setPin(ctx, "246810")
        assertEquals(OwnerPin.VerifyResult.WRONG(30), OwnerPin.verify(ctx, "000000", nowElapsedMs = 50_000_000L))

        // Simulate device reboot where elapsedRealtime() resets to a small value
        val res = OwnerPin.verify(ctx, "246810", nowElapsedMs = 5_000L)
        assertEquals(OwnerPin.VerifyResult.LOCKED(900), res)
    }

    private class FakePrefsContext : ContextWrapper(null) {
        private val store = LinkedHashMap<String, InMemorySharedPreferences>()

        override fun getApplicationContext(): Context = this

        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            store.getOrPut(name) { InMemorySharedPreferences() }
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
        override fun getString(key: String?, defValue: String?): String? =
            if (key == null) defValue else data[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            if (key == null) defValues else @Suppress("UNCHECKED_CAST") (data[key] as? MutableSet<String>) ?: defValues
        override fun getInt(key: String?, defValue: Int): Int =
            if (key == null) defValue else data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long =
            if (key == null) defValue else data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float =
            if (key == null) defValue else data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            if (key == null) defValue else data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = key != null && data.containsKey(key)

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private val removals = LinkedHashSet<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) pending[key] = values }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) removals.add(key) }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) data.clear()
                removals.forEach { data.remove(it) }
                data.putAll(pending)
            }
        }

        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    }
}
