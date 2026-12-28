package com.example

import org.junit.Assert.*
import org.junit.Test

/**
 * Example local unit test, which will execute on the development machine (host).
 *
 * See [testing documentation](http://d.android.com/tools/testing).
 */
class ExampleUnitTest {
  @Test
  fun addition_isCorrect() {
    assertEquals(4, 2 + 2)
  }

  @Test
  fun testWavePeaksOnBeat() {
    val launcher = WaveLauncher(44100)
    val beats = listOf(BeatTimeline.Beat(samplePosition = 1000L, strength = 0.8f, colour = 0.5f))
    launcher.setTimeline(beats)

    // Before beat reaches playback head
    launcher.advance(head = 500L, dt = 0.016f)
    assertEquals(0f, launcher.level(), 0.001f)

    // Beat reached playback head: wave launches right on the beat
    launcher.advance(head = 1000L, dt = 0.016f)
    val peakLevel = launcher.level()
    assertTrue("Wave must be at peak height on beat arrival, got $peakLevel", peakLevel > 0.5f)

    // Next frame: wave decays monotonically
    launcher.advance(head = 1000L + 705L, dt = 0.016f)
    val decayedLevel = launcher.level()
    assertTrue("Wave must decay after beat hit, got $decayedLevel vs $peakLevel", decayedLevel < peakLevel)
  }

  @Test
  fun testBeatTimelineDetectsBeatsFromPCM() {
    val sampleRate = 44100
    val channels = 1
    val timeline = BeatTimeline(sampleRate, channels)

    // Generate 3 seconds of PCM audio with distinct 120 BPM drum pulses (every 0.5s = 22050 frames)
    val durationSec = 3.5f
    val totalSamples = (durationSec * sampleRate).toInt()
    val pcmBytes = ByteArray(totalSamples * 2)

    val beatInterval = (sampleRate * 0.5).toInt()
    for (i in 0 until totalSamples) {
      val posInBeat = i % beatInterval
      val sampleVal: Short = if (posInBeat < 2000) {
        // Low-frequency sine burst representing kick (60 Hz)
        val t = posInBeat.toDouble() / sampleRate
        val env = 1.0 - (posInBeat.toDouble() / 2000.0)
        (Math.sin(2.0 * Math.PI * 60.0 * t) * 28000.0 * env).toInt().toShort()
      } else {
        0
      }
      val byteIdx = i * 2
      pcmBytes[byteIdx] = (sampleVal.toInt() and 0xFF).toByte()
      pcmBytes[byteIdx + 1] = ((sampleVal.toInt() shr 8) and 0xFF).toByte()
    }

    // Feed in realistic buffer chunks (e.g. 4096 bytes)
    val chunkSize = 4096
    var offset = 0
    while (offset < pcmBytes.size) {
      val len = minOf(chunkSize, pcmBytes.size - offset)
      timeline.feed(pcmBytes, offset, len)
      offset += len
    }

    val beats = timeline.all()
    assertTrue("Timeline should detect beats from decoded PCM, found ${beats.size}", beats.isNotEmpty())
    // Verify detected beats carry positive strength and realistic sample position
    for (b in beats) {
      assertTrue("Beat strength must be > 0, got ${b.strength}", b.strength > 0f)
      assertTrue("Beat position must be non-negative, got ${b.samplePosition}", b.samplePosition >= 0)
    }
  }

  @Test
  fun testTempoLocksToTrueBpmNotDouble() {
    // Test track simulation: 103.4 BPM (beat every 0.580s) with 8th-note off-beats (every 0.290s)
    // The previous bug locked onto 206.7 BPM (2x tempo) with on/off ratio around 1.10.
    // The fix must verify energy ratio and lock onto ~103.4 BPM with ratio > 1.50.
    val sampleRate = 44100
    val timeline = BeatTimeline(sampleRate, 1)

    val durationSec = 6.0f
    val totalSamples = (durationSec * sampleRate).toInt()
    val pcmBytes = ByteArray(totalSamples * 2)

    val beatInterval = (sampleRate * 0.58027).toInt() // 103.4 BPM
    val halfInterval = beatInterval / 2

    for (i in 0 until totalSamples) {
      val posInBeat = i % beatInterval
      val posInHalf = i % halfInterval

      var sampleVal = 0.0
      // Beat 1 & 2: Primary kick / snare hit with heavy low-end (65 Hz)
      if (posInBeat < 2500) {
        val t = posInBeat.toDouble() / sampleRate
        val env = 1.0 - (posInBeat.toDouble() / 2500.0)
        sampleVal += Math.sin(2.0 * Math.PI * 65.0 * t) * 28000.0 * env
      }
      // 8th-note off-beat: mid-high frequency syncopated accent (hi-hat/synth at 2200 Hz), lower energy
      if (posInHalf < 1200 && posInBeat >= 2500) {
        val t = posInHalf.toDouble() / sampleRate
        val env = 1.0 - (posInHalf.toDouble() / 1200.0)
        sampleVal += Math.sin(2.0 * Math.PI * 2200.0 * t) * 9000.0 * env
      }

      val s = sampleVal.coerceIn(-32767.0, 32767.0).toInt().toShort()
      val byteIdx = i * 2
      pcmBytes[byteIdx] = (s.toInt() and 0xFF).toByte()
      pcmBytes[byteIdx + 1] = ((s.toInt() shr 8) and 0xFF).toByte()
    }

    val chunkSize = 4096
    var offset = 0
    while (offset < pcmBytes.size) {
      val len = minOf(chunkSize, pcmBytes.size - offset)
      timeline.feed(pcmBytes, offset, len)
      offset += len
    }

    val bpm = timeline.currentBpm()
    val ratio = timeline.currentEnergyRatio()
    println("DIAGNOSTIC testTempoLocksToTrueBpmNotDouble: bpm=$bpm, ratio=$ratio")

    // Must lock to ~103 BPM, NOT ~207 BPM
    assertTrue("BPM must be around 103 BPM, got $bpm", bpm in 95f..115f)
    assertTrue("On/off energy ratio must be well above 1.10 (aiming > 1.50), got $ratio", ratio >= 1.50f)
  }

  @Test
  fun testAmbientTrackDoesNotInventBeat() {
    // Ambient music simulation: smooth slow-varying sine tones without percussive onsets
    val sampleRate = 44100
    val timeline = BeatTimeline(sampleRate, 1)

    val durationSec = 4.0f
    val totalSamples = (durationSec * sampleRate).toInt()
    val pcmBytes = ByteArray(totalSamples * 2)

    for (i in 0 until totalSamples) {
      val t = i.toDouble() / sampleRate
      // Gentle 220 Hz + 440 Hz pad with slow 0.5 Hz swell
      val swell = 0.5 + 0.5 * Math.sin(2.0 * Math.PI * 0.5 * t)
      val sampleVal = (Math.sin(2.0 * Math.PI * 220.0 * t) + Math.sin(2.0 * Math.PI * 440.0 * t)) * 8000.0 * swell
      val s = sampleVal.coerceIn(-32767.0, 32767.0).toInt().toShort()
      val byteIdx = i * 2
      pcmBytes[byteIdx] = (s.toInt() and 0xFF).toByte()
      pcmBytes[byteIdx + 1] = ((s.toInt() shr 8) and 0xFF).toByte()
    }

    val chunkSize = 4096
    var offset = 0
    while (offset < pcmBytes.size) {
      val len = minOf(chunkSize, pcmBytes.size - offset)
      timeline.feed(pcmBytes, offset, len)
      offset += len
    }

    val bpm = timeline.currentBpm()
    val ratio = timeline.currentEnergyRatio()
    println("DIAGNOSTIC testAmbientTrackDoesNotInventBeat: bpm=$bpm, ratio=$ratio, locked=${timeline.tempoLocked()}")

    // Must NOT invent a phantom beat: tempoLocked must be false
    assertFalse("Ambient track should not lock onto a phantom beat (bpm=$bpm, ratio=$ratio)", timeline.tempoLocked())
  }

  @Test
  fun testDiskVisualizerViewModeEnum() {
    // Mode 1: Disk
    val mode1 = DiskVisualizerView.Mode.DISK
    assertEquals("DISK", mode1.name)

    // Mode 2: Disk + Edge
    val mode2 = DiskVisualizerView.Mode.DISK_AND_EDGE
    assertEquals("DISK_AND_EDGE", mode2.name)
  }

  @Test
  fun testPrivacyDisplayAmbientLightAdaptation() {
    // Math model for ambient light sensor logarithmic adaptation
    fun calcDynamics(lux: Float, strength: Float = 0.5f, blurStrength: Float = 0.7f): Pair<Float, Float> {
      val normalized = (Math.log10(maxOf(1f, lux).toDouble()) / 4.0).toFloat().coerceIn(0f, 1f)
      val dynamicBlur = (0.60f + 0.35f * normalized * blurStrength).coerceIn(0.45f, 0.98f)
      val dynamicVisibility = (0.95f - 0.15f * normalized).coerceIn(0.75f, 1.0f)
      return Pair(dynamicVisibility, dynamicBlur)
    }

    // Low light (dark room, 5 lux)
    val (visDark, blurDark) = calcDynamics(5f)
    assertTrue("Visibility in dark room must remain high for user, got $visDark", visDark >= 0.90f)
    assertTrue("Blur in dark room should be moderate to avoid extreme contrast, got $blurDark", blurDark in 0.55f..0.75f)

    // Normal office light (250 lux)
    val (visOffice, blurOffice) = calcDynamics(250f)
    assertTrue("Visibility in office should be crisp", visOffice in 0.80f..0.92f)
    assertTrue("Side blur in office should increase to shield peepers", blurOffice > blurDark)

    // Bright daylight (5000 lux)
    val (visBright, blurBright) = calcDynamics(5000f)
    assertTrue("Side blur in daylight must reach peak protection, got $blurBright", blurBright > blurOffice)
    assertTrue("Dynamic visibility must remain within legible corridor, got $visBright", visBright >= 0.75f)
  }


  @Test
  fun testSuperGlassThemeDetection() {
    assertTrue(GlassUiHelper.isSuperGlass(GlassUiHelper.THEME_SUPER_GLASS))
    assertTrue(GlassUiHelper.isSuperGlass("super_glass"))
    assertFalse(GlassUiHelper.isSuperGlass("glass"))
    assertFalse(GlassUiHelper.isSuperGlass("dark"))
    assertFalse(GlassUiHelper.isSuperGlass("light"))
    assertFalse(GlassUiHelper.isSuperGlass(null))
  }

  @Test
  fun testStackBlurPixelsSmoothsHighContrastStripes() {
    val w = 24
    val h = 24
    val pix = IntArray(w * h)
    for (y in 0 until h) {
      for (x in 0 until w) {
        // Left half pure cyan-white (255, 255, 255), right half pure black (0, 0, 0), alpha 255
        pix[y * w + x] = if (x < w / 2) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
      }
    }

    GlassUiHelper.stackBlurPixelsInPlace(pix, w, h, radiusInput = 4)

    // Seam pixels around x = 11 and x = 12 must have intermediate grayscale values (no longer 0 or 255)
    val leftSeam = pix[12 * w + 11]
    val rightSeam = pix[12 * w + 12]
    val leftRed = (leftSeam shr 16) and 0xFF
    val rightRed = (rightSeam shr 16) and 0xFF

    assertTrue("Left seam pixel must blend darker (<255), got $leftRed", leftRed in 90..220)
    assertTrue("Right seam pixel must blend brighter (>0), got $rightRed", rightRed in 35..170)
    assertTrue("Left seam should stay brighter than right seam ($leftRed vs $rightRed)", leftRed >= rightRed)
    // Alpha channel must remain intact (255)
    assertEquals(0xFF, (leftSeam ushr 24) and 0xFF)
    assertEquals(0xFF, (rightSeam ushr 24) and 0xFF)
  }

  @Test
  fun testStreamBeatProcessorKickVsSteadyAndAgcImmunity() {
    val proc = StreamBeatProcessor()
    val capSize = 1024
    val srMilliHz = 48_000_000

    fun makeFft(bassMag: Int, midMag: Int): ByteArray {
      val arr = ByteArray(capSize)
      // Sub-150 Hz bass bins 1..3 (~47..141 Hz at 1024 capSize / 48 kHz)
      for (k in 1..3) {
        arr[2 * k] = bassMag.coerceIn(-127, 127).toByte()
        arr[2 * k + 1] = 0
      }
      // Mid bins 8..30 (~375..1400 Hz)
      for (k in 8..30) {
        arr[2 * k] = midMag.coerceIn(-127, 127).toByte()
        arr[2 * k + 1] = 0
      }
      return arr
    }

    // 1. Steady vocal/synth frames (low bass, moderate mids, steady -10 dBFS)
    var nowMs = 1000L
    var steadyFrame = StreamBeatProcessor.BeatFrame(0f, 0f, 0f)
    repeat(8) {
      steadyFrame = proc.processVisualizerFft(
        fft = makeFft(bassMag = 8, midMag = 24),
        capSize = capSize,
        samplingRateMilliHz = srMilliHz,
        peakMb = -1000,
        rmsMb = -1400,
        hasPeakRms = true,
        nowMs = nowMs
      )
      nowMs += 40L
    }
    assertTrue("Steady vocal/pad must stay calm (<0.40), got ${steadyFrame.targetBeat}", steadyFrame.targetBeat < 0.40f)

    // 2. Uniform buffer scaling change (simulating AOSP SCALING_MODE_NORMALIZED 2x gain shift) must NOT invent a beat hit
    val scaledFrame = proc.processVisualizerFft(
      fft = makeFft(bassMag = 16, midMag = 48),
      capSize = capSize,
      samplingRateMilliHz = srMilliHz,
      peakMb = -1000,
      rmsMb = -1400,
      hasPeakRms = true,
      nowMs = nowMs
    )
    assertTrue("Uniform AGC scale shift should not spike beat >0.45, got ${scaledFrame.targetBeat}", scaledFrame.targetBeat < 0.45f)
    nowMs += 40L

    // 3. Kick drum + bass drop hits hard! Bass jumps & Peak jumps +7 dB
    val kickFrame = proc.processVisualizerFft(
      fft = makeFft(bassMag = 96, midMag = 28),
      capSize = capSize,
      samplingRateMilliHz = srMilliHz,
      peakMb = -300,
      rmsMb = -700,
      hasPeakRms = true,
      nowMs = nowMs
    )
    assertTrue("Kick drop must surge strongly (>0.65), got ${kickFrame.targetBeat}", kickFrame.targetBeat > 0.65f)
    assertTrue("Kick drop must emit haptic/flux onset (>0.30), got ${kickFrame.fluxStrength}", kickFrame.fluxStrength > 0.30f)

    // 4. Single-consume guarantee so UI decay works cleanly between FFT callbacks
    val firstConsume = proc.consumePendingVisFrame(nowMs + 10L)
    assertNotNull(firstConsume)
    assertEquals(kickFrame.targetBeat, firstConsume!!.targetBeat, 0.001f)
    val secondConsume = proc.consumePendingVisFrame(nowMs + 26L)
    assertNull("Second vsync consume before next FFT frame must be null", secondConsume)

    // 5. Return to vocals between kicks drops cleanly (<0.08, no fake sustain floor so EdgeGlowView gusts pop like local)
    nowMs += 40L
    val valleyFrame = proc.processVisualizerFft(
      fft = makeFft(bassMag = 8, midMag = 24),
      capSize = capSize,
      samplingRateMilliHz = srMilliHz,
      peakMb = -1000,
      rmsMb = -1400,
      hasPeakRms = true,
      nowMs = nowMs
    )
    assertTrue("Between-kick valley must drop cleanly (<0.08) matching BeatAnalyzer, got ${valleyFrame.targetBeat}", valleyFrame.targetBeat < 0.08f)

    // 6. Silence gate drops output to 0 without amplifying LSB noise
    val silenceFft = ByteArray(capSize)
    silenceFft[2] = 1
    silenceFft[4] = -1
    val silentFrame = proc.processVisualizerFft(
      fft = silenceFft,
      capSize = capSize,
      samplingRateMilliHz = srMilliHz,
      peakMb = -8200,
      rmsMb = -8600,
      hasPeakRms = true,
      nowMs = nowMs + 80L
    )
    assertEquals(0f, silentFrame.targetBeat, 0.001f)
    assertEquals(0f, silentFrame.sustain, 0.001f)
  }

  @Test
  fun testStreamBeatProcessorWebAudioBands() {
    val proc = StreamBeatProcessor()
    var t = 500L
    // Peak kick establishes dynamic headroom
    val kick = proc.processWebAudio(bassAvg = 0.72f, lowMidAvg = 0.30f, fullAvg = 0.28f, nowMs = t)
    assertTrue("WebAudio kick should surge (>0.70), got ${kick.targetBeat}", kick.targetBeat > 0.70f)
    assertNotNull(proc.consumePendingWebFrame(t + 5L))
    assertNull(proc.consumePendingWebFrame(t + 20L))

    // Subsequent steady quiet passage stays calm relative to track peak
    t += 32L
    var steady = StreamBeatProcessor.BeatFrame(0f, 0f, 0f)
    repeat(6) {
      steady = proc.processWebAudio(bassAvg = 0.08f, lowMidAvg = 0.14f, fullAvg = 0.16f, nowMs = t)
      t += 32L
    }
    assertTrue("Quiet WebAudio passage after peak should stay calm (<0.20), got ${steady.targetBeat}", steady.targetBeat < 0.20f)
  }

  @Test
  fun testStreamBeatProcessorWebPcmBassRmsParity() {
    val proc = StreamBeatProcessor()
    var t = 200L
    assertFalse(proc.hasRecentActiveWebPcmSignal(t))
    // Warm up then trigger 150 Hz low-pass bass kick
    proc.processWebPcmBassRms(bassRms = 0.03f, fullRms = 0.12f, nowMs = t)
    assertTrue(proc.hasRecentActiveWebPcmSignal(t + 50L))
    assertFalse(proc.hasRecentActiveWebPcmSignal(t + 500L))
    t += 20L
    val hit = proc.processWebPcmBassRms(bassRms = 0.32f, fullRms = 0.40f, nowMs = t)
    assertTrue("150 Hz PCM bass kick must surge (>0.75), got ${hit.targetBeat}", hit.targetBeat > 0.75f)
    assertTrue("Kick must trigger flux onset (>0.30), got ${hit.fluxStrength}", hit.fluxStrength > 0.30f)
    assertNotNull(proc.consumePendingWebFrame(t + 5L))

    // Decay into quiet verse
    t += 20L
    var calm = StreamBeatProcessor.BeatFrame(0f, 0f, 0f)
    repeat(4) {
      calm = proc.processWebPcmBassRms(bassRms = 0.03f, fullRms = 0.12f, nowMs = t)
      t += 20L
    }
    assertTrue("Low bass RMS after kick must stay calm (<0.10), got ${calm.targetBeat}", calm.targetBeat < 0.10f)
  }
}
