package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackHandoffPolicyTest {

    @Test
    fun resolveTargetSwitchesDynamicallyBetweenForegroundAndBackground() {
        assertEquals(
            PlaybackHandoffPolicy.PlaybackTarget.FOREGROUND_ACTIVITY,
            PlaybackHandoffPolicy.resolveTarget(
                isFinishing = false,
                isAppInForeground = true,
                bgMusicEnabled = true,
                hasActiveMedia = true
            )
        )

        assertEquals(
            PlaybackHandoffPolicy.PlaybackTarget.BACKGROUND_SERVICE,
            PlaybackHandoffPolicy.resolveTarget(
                isFinishing = false,
                isAppInForeground = false,
                bgMusicEnabled = true,
                hasActiveMedia = true
            )
        )

        assertEquals(
            PlaybackHandoffPolicy.PlaybackTarget.NONE,
            PlaybackHandoffPolicy.resolveTarget(
                isFinishing = false,
                isAppInForeground = false,
                bgMusicEnabled = false,
                hasActiveMedia = true
            )
        )

        assertEquals(
            PlaybackHandoffPolicy.PlaybackTarget.NONE,
            PlaybackHandoffPolicy.resolveTarget(
                isFinishing = false,
                isAppInForeground = true,
                bgMusicEnabled = true,
                hasActiveMedia = false
            )
        )

        assertEquals(
            PlaybackHandoffPolicy.PlaybackTarget.NONE,
            PlaybackHandoffPolicy.resolveTarget(
                isFinishing = true,
                isAppInForeground = false,
                bgMusicEnabled = true,
                hasActiveMedia = true
            )
        )
    }

    @Test
    fun deduplicatesSteadyStateForegroundNotificationPostsWhileAllowingForcedAndChangedPosts() {
        // First post in foreground should never be skipped
        assertFalse(
            PlaybackHandoffPolicy.shouldSkipForegroundNotificationPost(
                force = false,
                alreadyPosted = false,
                lastPlaying = null,
                lastTitle = "",
                currentPlaying = true,
                currentTitle = "Track A"
            )
        )

        // Steady-state 1s poll with identical playing state & title should skip notify()
        assertTrue(
            PlaybackHandoffPolicy.shouldSkipForegroundNotificationPost(
                force = false,
                alreadyPosted = true,
                lastPlaying = true,
                lastTitle = "Track A",
                currentPlaying = true,
                currentTitle = "Track A"
            )
        )

        // Force=true (e.g. bg -> fg takeover) must ALWAYS post
        assertFalse(
            PlaybackHandoffPolicy.shouldSkipForegroundNotificationPost(
                force = true,
                alreadyPosted = true,
                lastPlaying = true,
                lastTitle = "Track A",
                currentPlaying = true,
                currentTitle = "Track A"
            )
        )

        // State change (play -> pause) or title change must post
        assertFalse(
            PlaybackHandoffPolicy.shouldSkipForegroundNotificationPost(
                force = false,
                alreadyPosted = true,
                lastPlaying = true,
                lastTitle = "Track A",
                currentPlaying = false,
                currentTitle = "Track A"
            )
        )
        assertFalse(
            PlaybackHandoffPolicy.shouldSkipForegroundNotificationPost(
                force = false,
                alreadyPosted = true,
                lastPlaying = true,
                lastTitle = "Track A",
                currentPlaying = true,
                currentTitle = "Track B"
            )
        )
    }

    @Test
    fun destroyPolicyAvoidsDoubleDetachAndRecoversBackgroundServiceIfKilledDuringRace() {
        // If already detached synchronously during bg -> fg handoff, onDestroy must not detach again
        assertFalse(
            PlaybackHandoffPolicy.shouldDetachOnDestroy(
                isForegroundActive = false,
                detachedForForeground = true
            )
        )
        assertTrue(
            PlaybackHandoffPolicy.shouldDetachOnDestroy(
                isForegroundActive = true,
                detachedForForeground = false
            )
        )

        // Only cancel notification 4711 when neither foreground nor active media remains
        assertFalse(PlaybackHandoffPolicy.shouldCancelNotificationOnDestroy(keepNotification = true))
        assertTrue(PlaybackHandoffPolicy.shouldCancelNotificationOnDestroy(keepNotification = false))

        // If service is destroyed while app already switched back to BG with active music & stopRequested=false, restart it
        assertTrue(
            PlaybackHandoffPolicy.shouldRestartBackgroundServiceOnDestroy(
                isFinishing = false,
                isAppInForeground = false,
                bgMusicEnabled = true,
                hasActiveMedia = true,
                stopRequested = false
            )
        )
        assertFalse(
            PlaybackHandoffPolicy.shouldRestartBackgroundServiceOnDestroy(
                isFinishing = false,
                isAppInForeground = true,
                bgMusicEnabled = true,
                hasActiveMedia = true,
                stopRequested = false
            )
        )
        assertFalse(
            PlaybackHandoffPolicy.shouldRestartBackgroundServiceOnDestroy(
                isFinishing = false,
                isAppInForeground = false,
                bgMusicEnabled = true,
                hasActiveMedia = true,
                stopRequested = true
            )
        )
    }
}
