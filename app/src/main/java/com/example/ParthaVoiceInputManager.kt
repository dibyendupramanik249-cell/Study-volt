package com.example

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.sqrt

private const val TAG = "ParthaVoiceInput"
private const val SAMPLE_RATE_HZ = 16_000
private const val MAX_FALLBACK_RECORDING_MS = 30_000L
private const val MAX_FALLBACK_AUDIO_BYTES = SAMPLE_RATE_HZ * 2 * 30 // 30s of 16kHz 16-bit mono

object ParthaVoiceWaveUtil {
    fun pcm16ToWav(
        pcmBytes: ByteArray,
        sampleRate: Int = SAMPLE_RATE_HZ,
        channels: Int = 1,
        bitsPerSample: Int = 16
    ): ByteArray {
        val byteRate = sampleRate * channels * (bitsPerSample / 8)
        val blockAlign = channels * (bitsPerSample / 8)
        val dataSize = pcmBytes.size
        val totalSize = 36 + dataSize

        val out = ByteArray(44 + dataSize)
        val header = ByteBuffer.wrap(out, 0, 44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(totalSize)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16) // PCM subchunk1 size
        header.putShort(1.toShort()) // AudioFormat = PCM (1)
        header.putShort(channels.toShort())
        header.putInt(sampleRate)
        header.putInt(byteRate)
        header.putShort(blockAlign.toShort())
        header.putShort(bitsPerSample.toShort())
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataSize)
        System.arraycopy(pcmBytes, 0, out, 44, dataSize)
        return out
    }

    fun calculateNormalizedRms(buffer: ShortArray, readCount: Int): Float {
        if (readCount <= 0) return 0f
        var sumSquares = 0.0
        for (i in 0 until readCount) {
            val s = buffer[i].toDouble()
            sumSquares += s * s
        }
        val rms = sqrt(sumSquares / readCount)
        // Speech typically ranges from ~300 to ~8000 on 16-bit PCM
        return ((rms - 180.0) / 5500.0).toFloat().coerceIn(0f, 1f)
    }
}

/**
 * Voice-to-text manager powered by the Android Microphone API:
 * - Tier 1: Native Android SpeechRecognizer (live partial streaming + RMS meter).
 * - Tier 2: Direct Android AudioRecord PCM->WAV capture + Gemini transcription fallback
 *   when a device/emulator lacks a RecognitionService implementation.
 */
class ParthaVoiceInputManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onRequestPermission: ((Boolean) -> Unit) -> Unit,
    private val onTranscribeAudioFallback: suspend (ByteArray) -> Result<String>,
    private val onStateChanged: (state: String, detail: String) -> Unit,
    private val onTranscript: (text: String, isFinal: Boolean) -> Unit,
    private val onLevelChanged: (normalizedLevel: Float) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening = false
    private var usingAudioRecordFallback = false
    private var activeLanguageTag: String? = null
    private var lastLevelEmitMs = 0L

    private var audioRecordJob: Job? = null
    @Volatile
    private var stopFallbackRecordingRequested = false

    fun isSupported(): Boolean = true

    fun start(languageTag: String? = null) {
        activeLanguageTag = languageTag?.trim()?.takeIf { it.isNotEmpty() }
        mainHandler.post {
            if (isListening) {
                stop()
                return@post
            }
            if (hasRecordAudioPermission()) {
                beginCapture()
            } else {
                onStateChanged("requesting_permission", "Requesting microphone permission...")
                onRequestPermission { granted ->
                    mainHandler.post {
                        if (granted) {
                            beginCapture()
                        } else {
                            isListening = false
                            onStateChanged(
                                "denied",
                                "Microphone permission is required for voice input."
                            )
                        }
                    }
                }
            }
        }
    }

    fun stop() {
        mainHandler.post {
            if (!isListening && speechRecognizer == null && audioRecordJob == null) {
                onStateChanged("idle", "")
                return@post
            }
            if (usingAudioRecordFallback) {
                stopFallbackRecordingRequested = true
            } else {
                try {
                    speechRecognizer?.stopListening()
                } catch (_: Exception) {
                    cleanupSpeechRecognizer()
                    isListening = false
                    onStateChanged("idle", "")
                }
            }
        }
    }

    fun destroy() {
        stopFallbackRecordingRequested = true
        try {
            audioRecordJob?.cancel()
        } catch (_: Exception) {}
        audioRecordJob = null
        mainHandler.post {
            cleanupSpeechRecognizer()
            isListening = false
            usingAudioRecordFallback = false
        }
    }

    private fun hasRecordAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun beginCapture() {
        val recognizerAvailable = try {
            SpeechRecognizer.isRecognitionAvailable(context)
        } catch (_: Exception) {
            false
        }

        if (recognizerAvailable) {
            startSpeechRecognizer()
        } else {
            Log.i(TAG, "System SpeechRecognizer unavailable; using AudioRecord microphone fallback.")
            startAudioRecordFallback()
        }
    }

    private fun startSpeechRecognizer() {
        cleanupSpeechRecognizer()
        usingAudioRecordFallback = false
        isListening = true

        val recognizer = try {
            SpeechRecognizer.createSpeechRecognizer(context)
        } catch (e: Exception) {
            Log.w(TAG, "createSpeechRecognizer failed; falling back to AudioRecord", e)
            isListening = false
            startAudioRecordFallback()
            return
        }
        speechRecognizer = recognizer

        val lang = activeLanguageTag ?: Locale.getDefault().toLanguageTag()
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            if (lang.isNotBlank()) {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
            }
        }

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                onStateChanged("listening", "Listening... Speak now")
            }

            override fun onBeginningOfSpeech() {
                onStateChanged("speech_detected", "Listening...")
            }

            override fun onRmsChanged(rmsdB: Float) {
                val now = System.currentTimeMillis()
                if (now - lastLevelEmitMs < 90L) return
                lastLevelEmitMs = now
                // SpeechRecognizer rmsdB typically ranges from -2f to 10f
                val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                onLevelChanged(normalized)
            }

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                onLevelChanged(0f)
                onStateChanged("processing", "Finalizing transcript...")
            }

            override fun onError(error: Int) {
                onLevelChanged(0f)
                cleanupSpeechRecognizer()
                isListening = false

                // If the recognizer service isn't actually usable on this device/ROM,
                // seamlessly fall back to direct Android AudioRecord + AI transcription.
                if (error == SpeechRecognizer.ERROR_CLIENT ||
                    error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                    error == SpeechRecognizer.ERROR_SERVER ||
                    error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
                ) {
                    Log.w(TAG, "SpeechRecognizer error=$error; switching to AudioRecord microphone fallback.")
                    startAudioRecordFallback()
                    return
                }

                val message = when (error) {
                    SpeechRecognizer.ERROR_AUDIO -> "Microphone audio error. Please try again."
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is required."
                    SpeechRecognizer.ERROR_NETWORK,
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech service network issue. Check connection or try again."
                    SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that. Tap mic and speak clearly."
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected. Tap mic to try again."
                    else -> "Voice input stopped. Please try again."
                }
                val nextState = if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) "denied" else "error"
                onStateChanged(nextState, message)
            }

            override fun onResults(results: Bundle?) {
                onLevelChanged(0f)
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val text = matches?.firstOrNull()?.trim().orEmpty()
                cleanupSpeechRecognizer()
                isListening = false
                if (text.isNotEmpty()) {
                    onTranscript(text, true)
                    onStateChanged("idle", "")
                } else {
                    onStateChanged("error", "No speech recognized. Please try again.")
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val partial = matches?.firstOrNull()?.trim().orEmpty()
                if (partial.isNotEmpty()) {
                    onTranscript(partial, false)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        try {
            onStateChanged("listening", "Preparing microphone...")
            recognizer.startListening(intent)
        } catch (e: Exception) {
            Log.w(TAG, "SpeechRecognizer.startListening failed; falling back to AudioRecord", e)
            cleanupSpeechRecognizer()
            isListening = false
            startAudioRecordFallback()
        }
    }

    private fun startAudioRecordFallback() {
        if (!hasRecordAudioPermission()) {
            isListening = false
            onStateChanged("denied", "Microphone permission is required for voice input.")
            return
        }

        usingAudioRecordFallback = true
        stopFallbackRecordingRequested = false
        isListening = true
        onStateChanged("listening", "Recording voice (tap mic when done)...")

        audioRecordJob?.cancel()
        audioRecordJob = scope.launch(Dispatchers.IO) {
            var recorder: AudioRecord? = null
            try {
                val minBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE_HZ,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                if (minBuf <= 0) {
                    throw IllegalStateException("Microphone hardware buffer unavailable.")
                }
                val bufferSize = maxOf(minBuf * 2, 4096)
                recorder = AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    SAMPLE_RATE_HZ,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize
                )
                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    throw IllegalStateException("Could not initialize Android Microphone.")
                }

                recorder.startRecording()
                val shortBuf = ShortArray(1024)
                val pcmOut = ByteArrayOutputStream()
                val startedAt = System.currentTimeMillis()
                var lastUiLevelAt = 0L

                while (!stopFallbackRecordingRequested &&
                    System.currentTimeMillis() - startedAt < MAX_FALLBACK_RECORDING_MS &&
                    pcmOut.size() < MAX_FALLBACK_AUDIO_BYTES
                ) {
                    val read = recorder.read(shortBuf, 0, shortBuf.size)
                    if (read > 0) {
                        val byteChunk = ByteArray(read * 2)
                        ByteBuffer.wrap(byteChunk)
                            .order(ByteOrder.LITTLE_ENDIAN)
                            .asShortBuffer()
                            .put(shortBuf, 0, read)
                        pcmOut.write(byteChunk)

                        val now = System.currentTimeMillis()
                        if (now - lastUiLevelAt >= 90L) {
                            lastUiLevelAt = now
                            onLevelChanged(ParthaVoiceWaveUtil.calculateNormalizedRms(shortBuf, read))
                        }
                    } else if (read < 0) {
                        break
                    }
                }

                try { recorder.stop() } catch (_: Exception) {}
                onLevelChanged(0f)

                val pcmBytes = pcmOut.toByteArray()
                if (pcmBytes.size < 3200) {
                    mainHandler.post {
                        isListening = false
                        usingAudioRecordFallback = false
                        onStateChanged("error", "Recording too short. Speak and tap mic to stop.")
                    }
                    return@launch
                }

                mainHandler.post {
                    onStateChanged("transcribing", "Transcribing voice...")
                }

                val wavBytes = ParthaVoiceWaveUtil.pcm16ToWav(pcmBytes)
                val result = onTranscribeAudioFallback(wavBytes)

                mainHandler.post {
                    isListening = false
                    usingAudioRecordFallback = false
                    result.onSuccess { text ->
                        val clean = text.trim()
                        if (clean.isNotEmpty()) {
                            onTranscript(clean, true)
                            onStateChanged("idle", "")
                        } else {
                            onStateChanged("error", "No speech detected in audio.")
                        }
                    }.onFailure { err ->
                        onStateChanged(
                            "error",
                            err.message ?: "Could not transcribe voice recording. Please try again."
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SecurityException) {
                Log.w(TAG, "Microphone permission denied during AudioRecord", e)
                mainHandler.post {
                    isListening = false
                    usingAudioRecordFallback = false
                    onLevelChanged(0f)
                    onStateChanged("denied", "Microphone permission is required for voice input.")
                }
            } catch (e: Exception) {
                Log.e(TAG, "AudioRecord fallback failed", e)
                mainHandler.post {
                    isListening = false
                    usingAudioRecordFallback = false
                    onLevelChanged(0f)
                    onStateChanged("error", "Microphone capture failed. Please try again.")
                }
            } finally {
                try { recorder?.release() } catch (_: Exception) {}
            }
        }
    }

    private fun cleanupSpeechRecognizer() {
        try {
            speechRecognizer?.cancel()
        } catch (_: Exception) {}
        try {
            speechRecognizer?.destroy()
        } catch (_: Exception) {}
        speechRecognizer = null
    }
}
