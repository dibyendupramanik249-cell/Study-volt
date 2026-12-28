package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalMusicPlayerHelperTest {

    @Test
    fun isLocalMusicUriRecognizesContentAndFileUrisOnly() {
        assertTrue(LocalMusicPlayerHelper.isLocalMusicUri("content://media/external/audio/media/42"))
        assertTrue(LocalMusicPlayerHelper.isLocalMusicUri("FILE:///storage/emulated/0/Music/song.mp3"))
        assertFalse(LocalMusicPlayerHelper.isLocalMusicUri("https://example.com/song.mp3"))
        assertFalse(LocalMusicPlayerHelper.isLocalMusicUri("http://example.com/stream"))
        assertFalse(LocalMusicPlayerHelper.isLocalMusicUri("mse://1"))
        assertFalse(LocalMusicPlayerHelper.isLocalMusicUri(""))
        assertFalse(LocalMusicPlayerHelper.isLocalMusicUri(null))
    }

    @Test
    fun isLocalPlayerActiveExcludesAutoTakeoverAndRemoteStreams() {
        assertTrue(
            LocalMusicPlayerHelper.isLocalPlayerActive(
                musicDecoding = true,
                autoTakeoverActive = false,
                activeLocalUri = "content://com.android.providers.media.documents/document/audio%3A12"
            )
        )
        assertFalse(
            LocalMusicPlayerHelper.isLocalPlayerActive(
                musicDecoding = true,
                autoTakeoverActive = true,
                activeLocalUri = "file:///data/user/0/com.example/cache/ram_blob.mp3"
            )
        )
        assertFalse(
            LocalMusicPlayerHelper.isLocalPlayerActive(
                musicDecoding = false,
                autoTakeoverActive = false,
                activeLocalUri = "content://media/external/audio/media/42"
            )
        )
        assertFalse(
            LocalMusicPlayerHelper.isLocalPlayerActive(
                musicDecoding = true,
                autoTakeoverActive = false,
                activeLocalUri = "https://cdn.example.com/track.mp3"
            )
        )
    }

    @Test
    fun formatTrackDisplayNamePrioritizesMetadataThenFileNameThenUri() {
        assertEquals(
            "Midnight City — M83",
            LocalMusicPlayerHelper.formatTrackDisplayName(
                metadataTitle = "Midnight City",
                metadataArtist = "M83",
                fileName = "track01.mp3",
                uriString = "content://media/external/audio/media/1"
            )
        )
        assertEquals(
            "Lo-Fi Beats",
            LocalMusicPlayerHelper.formatTrackDisplayName(
                metadataTitle = null,
                metadataArtist = null,
                fileName = "Lo-Fi Beats.flac",
                uriString = "content://media/external/audio/media/2"
            )
        )
        assertEquals(
            "Summer Vibe",
            LocalMusicPlayerHelper.formatTrackDisplayName(
                metadataTitle = "",
                metadataArtist = "",
                fileName = null,
                uriString = "content://com.android.externalstorage.documents/document/primary%3AMusic%2FSummer%20Vibe.m4a"
            )
        )
        assertEquals(
            "Local Audio",
            LocalMusicPlayerHelper.formatTrackDisplayName(null, null, null, null)
        )
    }

    @Test
    fun clampSeekTargetAndBuildStateJsonStayWithinBounds() {
        assertEquals(0L, LocalMusicPlayerHelper.clampSeekTargetMs(-5000L, 120_000L))
        assertEquals(120_000L, LocalMusicPlayerHelper.clampSeekTargetMs(150_000L, 120_000L))
        assertEquals(45_000L, LocalMusicPlayerHelper.clampSeekTargetMs(45_000L, 0L))

        val json = LocalMusicPlayerHelper.buildStateJson(
            active = true,
            playing = true,
            title = "Track \"Alpha\" <Live>",
            posMs = 200_000L,
            durMs = 180_000L,
            speed = 1.25f
        )
        assertTrue(json.contains("\"active\":true"))
        assertTrue(json.contains("\"playing\":true"))
        assertTrue(json.contains("\"posMs\":180000"))
        assertTrue(json.contains("\"durMs\":180000"))
        assertTrue(json.contains("\"speed\":\"1.25x\""))
        assertTrue(json.contains("Track \\\"Alpha\\\" \\u003CLive\\u003E"))
    }
}
