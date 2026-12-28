package com.example

import org.junit.Assert.*
import org.junit.Test

class AppLockManagerTest {

    @Test
    fun validatesPinRules() {
        assertTrue(AppLockCrypto.isValidPin("1234"))
        assertTrue(AppLockCrypto.isValidPin("09876543"))
        assertFalse(AppLockCrypto.isValidPin("123"))
        assertFalse(AppLockCrypto.isValidPin("123456789"))
        assertFalse(AppLockCrypto.isValidPin("12a4"))
        assertFalse(AppLockCrypto.isValidPin(""))
    }

    @Test
    fun validatesPatternRules() {
        assertTrue(AppLockCrypto.isValidPattern(listOf(0, 1, 2, 5)))
        assertTrue(AppLockCrypto.isValidPattern(listOf(0, 4, 8, 7, 6, 3)))
        assertFalse(AppLockCrypto.isValidPattern(listOf(0, 1, 2)))
        assertFalse(AppLockCrypto.isValidPattern(listOf(0, 1, 2, 1)))
        assertFalse(AppLockCrypto.isValidPattern(listOf(0, 1, 2, 9)))
        assertFalse(AppLockCrypto.isValidPattern(emptyList()))
    }

    @Test
    fun hashesAndVerifiesSecretsWithUniqueSalts() {
        val salt1 = AppLockCrypto.generateSaltHex()
        val salt2 = AppLockCrypto.generateSaltHex()
        assertNotEquals(salt1, salt2)

        val hash1 = AppLockCrypto.hashSecret("2580", salt1)
        val hash2 = AppLockCrypto.hashSecret("2580", salt2)
        assertNotEquals(hash1, hash2)
        assertFalse(hash1.contains("2580"))

        assertTrue(AppLockCrypto.verifySecret("2580", salt1, hash1))
        assertFalse(AppLockCrypto.verifySecret("2581", salt1, hash1))
        assertFalse(AppLockCrypto.verifySecret("2580", "", hash1))

        val pattern = AppLockCrypto.serializePattern(listOf(0, 3, 6, 7, 8))
        val pSalt = AppLockCrypto.generateSaltHex()
        val pHash = AppLockCrypto.hashSecret(pattern, pSalt)
        assertTrue(AppLockCrypto.verifySecret(AppLockCrypto.serializePattern(listOf(0, 3, 6, 7, 8)), pSalt, pHash))
        assertFalse(AppLockCrypto.verifySecret(AppLockCrypto.serializePattern(listOf(0, 3, 6, 7)), pSalt, pHash))
    }

    @Test
    fun stateMachineEnforcesLockoutAndRelockPolicy() {
        val sm = AppLockStateMachine(
            maxAttemptsBeforeLockout = 5,
            lockoutDurationMs = 30_000L,
            relockGraceMs = 10_000L
        )
        var now = 100_000L
        repeat(4) {
            assertEquals(0L, sm.recordFailure(now))
            now += 1000L
        }
        val lockout = sm.recordFailure(now)
        assertEquals(30_000L, lockout)
        assertEquals(30_000L, sm.remainingLockoutMs(now))
        assertEquals(20_000L, sm.remainingLockoutMs(now + 10_000L))
        assertEquals(0L, sm.remainingLockoutMs(now + 35_000L))

        sm.recordSuccess()
        assertEquals(0, sm.failedAttempts)
        assertEquals(0L, sm.remainingLockoutMs(now))
        assertFalse(sm.isLocked)

        // Relock behavior
        assertFalse(sm.shouldRelockOnResume(lockEnabled = false, relockOnBackground = true, pickerOpen = false, backgroundDurationMs = 60_000L))
        assertFalse(sm.shouldRelockOnResume(lockEnabled = true, relockOnBackground = true, pickerOpen = true, backgroundDurationMs = 60_000L))
        assertFalse(sm.shouldRelockOnResume(lockEnabled = true, relockOnBackground = true, pickerOpen = false, backgroundDurationMs = 5_000L))
        assertTrue(sm.shouldRelockOnResume(lockEnabled = true, relockOnBackground = true, pickerOpen = false, backgroundDurationMs = 15_000L))

        sm.isLocked = true
        assertTrue(sm.shouldRelockOnResume(lockEnabled = true, relockOnBackground = false, pickerOpen = false, backgroundDurationMs = 0L))
    }

    @Test
    fun defaultStateMachineRelocksImmediatelyWithoutGracePeriod() {
        val sm = AppLockStateMachine()
        assertTrue(
            sm.shouldRelockOnResume(
                lockEnabled = true,
                relockOnBackground = true,
                pickerOpen = false,
                backgroundDurationMs = 0L
            )
        )
        assertTrue(
            sm.shouldRelockOnResume(
                lockEnabled = true,
                relockOnBackground = true,
                pickerOpen = false,
                backgroundDurationMs = 1L
            )
        )
        assertFalse(
            sm.shouldRelockOnResume(
                lockEnabled = true,
                relockOnBackground = true,
                pickerOpen = true,
                backgroundDurationMs = 1_000L
            )
        )
    }
}
