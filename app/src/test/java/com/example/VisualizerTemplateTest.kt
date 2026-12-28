package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VisualizerTemplateTest {

    @Test
    fun templatesHaveValidMetadataAndRoundTrip() {
        val templates = VisualizerTemplate.values()
        assertEquals(5, templates.size)

        val uniqueNames = templates.map { it.name }.toSet()
        assertEquals(templates.size, uniqueNames.size)

        for (template in templates) {
            assertTrue(template.displayName.isNotBlank())
            assertTrue(template.badge.isNotBlank())
            assertEquals(template, VisualizerTemplate.fromNameOrDefault(template.name))
        }
    }

    @Test
    fun fromNameOrDefaultFallsBackToNeonVinyl() {
        assertEquals(VisualizerTemplate.NEON_VINYL, VisualizerTemplate.fromNameOrDefault(null))
        assertEquals(VisualizerTemplate.NEON_VINYL, VisualizerTemplate.fromNameOrDefault(""))
        assertEquals(VisualizerTemplate.NEON_VINYL, VisualizerTemplate.fromNameOrDefault("   "))
        assertEquals(VisualizerTemplate.NEON_VINYL, VisualizerTemplate.fromNameOrDefault("NON_EXISTENT_TEMPLATE"))
    }

    @Test
    fun extractFromPixelsExtractsArtworkPaletteColors() {
        // 60% vivid cyan-blue, 30% warm magenta-pink, 10% dark backdrop
        val pixels = IntArray(100) { i ->
            when {
                i < 60 -> 0xFF00D4FF.toInt()
                i < 90 -> 0xFFFF1E8A.toInt()
                else -> 0xFF08090E.toInt()
            }
        }
        val palette = TrackPaletteExtractor.extractFromPixels(pixels, "Midnight Drive")
        assertTrue(palette.isFromArtwork)
        assertEquals("Midnight Drive", palette.sourceLabel)
        assertNotEquals(palette.primary, palette.secondary)

        // Primary should lean blue/cyan (blue channel strong), secondary warm magenta (red strong)
        val pBlue = palette.primary and 0xFF
        val sRed = (palette.secondary ushr 16) and 0xFF
        assertTrue("Expected cyan/blue primary, got 0x${palette.primary.toString(16)}", pBlue > 150)
        assertTrue("Expected magenta/red secondary, got 0x${palette.secondary.toString(16)}", sRed > 150)
    }

    @Test
    fun metadataPaletteIsDeterministicAndUniquePerTrack() {
        val p1 = TrackPaletteExtractor.paletteFromMetadata("Blinding Lights", "The Weeknd", "After Hours", "Synthpop")
        val p1Repeat = TrackPaletteExtractor.paletteFromMetadata("Blinding Lights", "The Weeknd", "After Hours", "Synthpop")
        val p2 = TrackPaletteExtractor.paletteFromMetadata("Clair de Lune", "Debussy", "Suite bergamasque", "Classical")

        assertFalse(p1.isFromArtwork)
        assertEquals("The Weeknd • Blinding Lights", p1.sourceLabel)
        assertEquals(p1, p1Repeat)
        assertNotEquals(p1.primary, p2.primary)
    }

    @Test
    fun paletteLerpInterpolatesEndpointsAndMidpoint() {
        val a = VisualizerColorPalette(0xFFFF0000.toInt(), 0xFF00FF00.toInt(), 0xFF0000FF.toInt(), 0xFF880000.toInt(), true, "A")
        val b = VisualizerColorPalette(0xFF0000FF.toInt(), 0xFFFF00FF.toInt(), 0xFFFFFF00.toInt(), 0xFF000088.toInt(), false, "B")

        assertEquals(a, TrackPaletteExtractor.lerpPalette(a, b, 0f))
        assertEquals(b, TrackPaletteExtractor.lerpPalette(a, b, 1f))

        val mid = TrackPaletteExtractor.lerpPalette(a, b, 0.5f)
        val midRed = (mid.primary ushr 16) and 0xFF
        val midBlue = mid.primary and 0xFF
        assertTrue(midRed in 120..135)
        assertTrue(midBlue in 120..135)
    }
}
