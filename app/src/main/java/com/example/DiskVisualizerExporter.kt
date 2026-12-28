package com.example

import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.SweepGradient
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer

/**
 * Universal Off-screen Visualizer Exporter.
 * Encodes full-song visualizer animation into standard 720x720 MP4 video (H.264 + AAC).
 * Guaranteed compatibility across all Android devices (API 26+) with zero native dependencies.
 */
class DiskVisualizerExporter(private val context: Context) {

    class ExportSession {
        @Volatile var isCancelled = false
        fun cancel() {
            isCancelled = true
        }
    }

    fun export(
        audioUri: Uri,
        mode: DiskVisualizerView.Mode,
        template: VisualizerTemplate = VisualizerTemplate.NEON_VINYL,
        customColor: Int?,
        vibrationScale: Float,
        dynamicPalette: VisualizerColorPalette? = null,
        onProgress: (Int) -> Unit,
        onComplete: (File) -> Unit,
        onError: (String) -> Unit
    ): ExportSession {
        val session = ExportSession()
        Thread {
            var pfd: ParcelFileDescriptor? = null
            var tempPcmFile: File? = null
            var videoEncoder: MediaCodec? = null
            var audioEncoder: MediaCodec? = null
            var muxer: MediaMuxer? = null
            var outFile: File? = null

            try {
                // 1. Open audio source safely
                pfd = if (audioUri.scheme == "content" || audioUri.scheme == "file") {
                    try {
                        context.contentResolver.openFileDescriptor(audioUri, "r")
                    } catch (e: Exception) {
                        null
                    }
                } else null

                val audioExtractor = MediaExtractor()
                try {
                    if (pfd != null) {
                        audioExtractor.setDataSource(pfd.fileDescriptor)
                    } else {
                        audioExtractor.setDataSource(context, audioUri, null)
                    }
                } catch (e: Exception) {
                    throw IllegalStateException("Cannot read audio file: ${e.message}")
                }

                var audioTrackIdx = -1
                var inputAudioFormat: MediaFormat? = null
                for (i in 0 until audioExtractor.trackCount) {
                    val fmt = audioExtractor.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME) ?: ""
                    if (mime.startsWith("audio/")) {
                        audioTrackIdx = i
                        inputAudioFormat = fmt
                        break
                    }
                }

                if (audioTrackIdx < 0 || inputAudioFormat == null) {
                    audioExtractor.release()
                    throw IllegalStateException("No valid audio track found in file")
                }

                audioExtractor.selectTrack(audioTrackIdx)
                val durationUs = if (inputAudioFormat.containsKey(MediaFormat.KEY_DURATION)) {
                    inputAudioFormat.getLong(MediaFormat.KEY_DURATION)
                } else {
                    60_000_000L
                }

                val inputSampleRate = if (inputAudioFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    inputAudioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                } else 44100

                val inputChannels = if (inputAudioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                    inputAudioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                } else 2

                // Setup Beat Timeline for sample-accurate analysis
                val beatTimeline = BeatTimeline(inputSampleRate, inputChannels)

                // 2. PASS 1: Decode entire audio stream to PCM file & compute BeatTimeline
                postProgress(onProgress, 2)
                tempPcmFile = File.createTempFile("pulse_temp_pcm_", ".raw", context.cacheDir)
                val pcmOut = FileOutputStream(tempPcmFile)

                val audioDecoder = MediaCodec.createDecoderByType(
                    inputAudioFormat.getString(MediaFormat.KEY_MIME)!!
                )
                audioDecoder.configure(inputAudioFormat, null, null, 0)
                audioDecoder.start()

                val decoderInfo = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false
                var decodedPcmBytes = 0L

                while (!outputDone) {
                    if (session.isCancelled) {
                        try { pcmOut.close() } catch (_: Exception) {}
                        try { audioDecoder.stop() } catch (_: Exception) {}
                        try { audioDecoder.release() } catch (_: Exception) {}
                        try { audioExtractor.release() } catch (_: Exception) {}
                        tempPcmFile?.delete()
                        return@Thread
                    }
                    if (!inputDone) {
                        val inIx = audioDecoder.dequeueInputBuffer(10000)
                        if (inIx >= 0) {
                            val inBuf = audioDecoder.getInputBuffer(inIx)
                            val sz = if (inBuf != null) audioExtractor.readSampleData(inBuf, 0) else -1
                            if (sz < 0) {
                                audioDecoder.queueInputBuffer(inIx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                audioDecoder.queueInputBuffer(inIx, 0, sz, audioExtractor.sampleTime, 0)
                                audioExtractor.advance()
                            }
                        }
                    }

                    val outIx = audioDecoder.dequeueOutputBuffer(decoderInfo, 10000)
                    if (outIx >= 0) {
                        if (decoderInfo.size > 0) {
                            val outBuf = audioDecoder.getOutputBuffer(outIx)
                            if (outBuf != null) {
                                outBuf.position(decoderInfo.offset)
                                outBuf.limit(decoderInfo.offset + decoderInfo.size)
                                val pcmChunk = ByteArray(decoderInfo.size)
                                outBuf.get(pcmChunk)
                                pcmOut.write(pcmChunk)
                                decodedPcmBytes += pcmChunk.size
                                beatTimeline.feed(pcmChunk, 0, pcmChunk.size)
                            }
                        }
                        audioDecoder.releaseOutputBuffer(outIx, false)
                        if (decoderInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            outputDone = true
                        }
                    }
                }

                pcmOut.flush()
                pcmOut.close()
                audioDecoder.stop()
                audioDecoder.release()
                audioExtractor.release()

                postProgress(onProgress, 12)

                // 3. Setup Video & AAC Encoders + MediaMuxer
                val width = 720
                val height = 720
                val fps = 30
                val bitRate = 3_500_000

                // Total frames based on decoded audio or duration
                val bytesPerSec = inputSampleRate * inputChannels * 2
                val actualDurationSec = if (bytesPerSec > 0 && decodedPcmBytes > 0) {
                    decodedPcmBytes.toDouble() / bytesPerSec
                } else {
                    durationUs / 1_000_000.0
                }
                val totalFrames = maxOf(1, (actualDurationSec * fps).toInt())

                val outDir = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
                    ?: context.filesDir
                val file = File(outDir, "pulse_visualizer_${System.currentTimeMillis()}.mp4")
                outFile = file

                val mux = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                muxer = mux

                // Select video color format (NV12 or I420)
                val videoCodecList = MediaCodecList(MediaCodecList.REGULAR_CODECS)
                val videoCodecName = videoCodecList.findEncoderForFormat(
                    MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
                ) ?: "OMX.google.h264.encoder"

                val videoCodecInfo = videoCodecList.codecInfos.find { it.name == videoCodecName }
                val (colorFormat, isSemiPlanar) = if (videoCodecInfo != null) {
                    selectColorFormat(videoCodecInfo, MediaFormat.MIMETYPE_VIDEO_AVC)
                } else {
                    Pair(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar, true)
                }

                val videoFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, colorFormat)
                    setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
                    setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                }

                val vEnc = MediaCodec.createByCodecName(videoCodecName)
                videoEncoder = vEnc
                vEnc.configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                vEnc.start()

                // AAC Audio Encoder (44100/48000 Hz, stereo/mono, 128 kbps)
                val aacFormat = MediaFormat.createAudioFormat(
                    MediaFormat.MIMETYPE_AUDIO_AAC, inputSampleRate, inputChannels.coerceIn(1, 2)
                ).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                }
                val aEnc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
                audioEncoder = aEnc
                aEnc.configure(aacFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                aEnc.start()

                // 4. Wave Launcher for Frame-Accurate Dynamics
                val launcher = WaveLauncher(inputSampleRate)
                launcher.setTimeline(beatTimeline.all())

                val frameBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(frameBitmap)
                val pixels = IntArray(width * height)
                val yuvBuffer = ByteArray(width * height * 3 / 2)

                // Visualizer Drawing Elements
                val cx = width / 2f
                val cy = height / 2f
                val baseThickness = 12f * (width / 360f)

                val renderState = VisualizerTemplateRenderer.RenderState()
                val colors = VisualizerTemplateRenderer.buildSweepColors(customColor, dynamicPalette)
                val positions = floatArrayOf(
                    0.00f, 0.04f, 0.08f, 0.12f, 0.16f, 0.20f, 0.24f, 0.28f, 0.32f, 0.36f, 0.40f, 1.00f
                )
                val sweepShader = SweepGradient(cx, cy, colors, positions)
                renderState.applyShader(sweepShader)

                val matrix = Matrix()

                var travelAngle = 0f
                var wavePhase = 0f
                var tremorPhase = 0f
                var windLevel = 0f
                var lastBeat = 0f
                var gust = 0f
                var beatLevel = 0f
                val timeScale = 1.0f // 30 fps reference = 1.0f

                var muxerVideoTrack = -1
                var muxerAudioTrack = -1
                var muxerStarted = false

                val videoBufInfo = MediaCodec.BufferInfo()
                val audioBufInfo = MediaCodec.BufferInfo()

                fun drainEncoders(endOfStream: Boolean) {
                    // Drain Video
                    while (true) {
                        val status = vEnc.dequeueOutputBuffer(videoBufInfo, 2000)
                        if (status == MediaCodec.INFO_TRY_AGAIN_LATER) break
                        if (status == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            if (muxerVideoTrack < 0) {
                                muxerVideoTrack = mux.addTrack(vEnc.outputFormat)
                                if (muxerAudioTrack >= 0 && !muxerStarted) {
                                    mux.start()
                                    muxerStarted = true
                                }
                            }
                        } else if (status >= 0) {
                            val encoded = vEnc.getOutputBuffer(status)
                            if (encoded != null && videoBufInfo.size > 0 && muxerStarted) {
                                encoded.position(videoBufInfo.offset)
                                encoded.limit(videoBufInfo.offset + videoBufInfo.size)
                                mux.writeSampleData(muxerVideoTrack, encoded, videoBufInfo)
                            }
                            vEnc.releaseOutputBuffer(status, false)
                            if (videoBufInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                        }
                    }

                    // Drain Audio
                    while (true) {
                        val status = aEnc.dequeueOutputBuffer(audioBufInfo, 2000)
                        if (status == MediaCodec.INFO_TRY_AGAIN_LATER) break
                        if (status == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            if (muxerAudioTrack < 0) {
                                muxerAudioTrack = mux.addTrack(aEnc.outputFormat)
                                if (muxerVideoTrack >= 0 && !muxerStarted) {
                                    mux.start()
                                    muxerStarted = true
                                }
                            }
                        } else if (status >= 0) {
                            val encoded = aEnc.getOutputBuffer(status)
                            if (encoded != null && audioBufInfo.size > 0 && muxerStarted) {
                                encoded.position(audioBufInfo.offset)
                                encoded.limit(audioBufInfo.offset + audioBufInfo.size)
                                mux.writeSampleData(muxerAudioTrack, encoded, audioBufInfo)
                            }
                            aEnc.releaseOutputBuffer(status, false)
                            if (audioBufInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                        }
                    }
                }

                // 5. Stream PCM into AAC Encoder alongside Video Frames
                val pcmIn = FileInputStream(tempPcmFile)
                val pcmChunkBuf = ByteArray(4096)
                var pcmBytesFed = 0L
                var audioFedDone = false

                for (f in 0 until totalFrames) {
                    if (session.isCancelled) {
                        try { pcmIn.close() } catch (_: Exception) {}
                        try { vEnc.stop() } catch (_: Exception) {}
                        try { vEnc.release() } catch (_: Exception) {}
                        try { aEnc.stop() } catch (_: Exception) {}
                        try { aEnc.release() } catch (_: Exception) {}
                        try { mux.release() } catch (_: Exception) {}
                        frameBitmap.recycle()
                        tempPcmFile?.delete()
                        outFile?.delete()
                        return@Thread
                    }
                    val frameTimeSec = f.toDouble() / fps
                    val frameSamplePos = (frameTimeSec * inputSampleRate).toLong()

                    // Advance wave dynamics with true beat analysis
                    launcher.advance(frameSamplePos, 1.0f / fps)
                    val fromScore = launcher.level()
                    beatLevel = if (fromScore > beatLevel) fromScore
                                else beatLevel * 0.55f
                    val pulse = (0.30f + 0.70f * beatLevel).coerceIn(0.20f, 1f)

                    travelAngle = (travelAngle + 3.2f * timeScale) % 360f
                    matrix.setRotate(travelAngle, cx, cy)
                    sweepShader.setLocalMatrix(matrix)

                    wavePhase += (0.045f + 0.11f * beatLevel) * timeScale
                    tremorPhase = (tremorPhase + 2.073f * timeScale) % 6.2831855f

                    val riseDelta = (beatLevel - lastBeat) / timeScale
                    if (riseDelta > 0.06f) {
                        gust = (gust + riseDelta * 2.4f).coerceAtMost(1.3f)
                        if (tremorPhase > 1.0f) tremorPhase = 0f
                    }
                    lastBeat = beatLevel
                    gust *= 0.82f
                    windLevel = beatLevel

                    val thickness = baseThickness * (0.48f + 1.15f * beatLevel)
                    renderState.strokePaint.strokeWidth = thickness
                    renderState.glowPaint.strokeWidth = thickness * 1.8f
                    renderState.edgeStrokePaint.strokeWidth = thickness
                    renderState.edgeGlowPaint.strokeWidth = thickness * 1.8f

                    val alphaInt = (255 * pulse).toInt().coerceIn(0, 255)
                    renderState.strokePaint.alpha = alphaInt
                    renderState.glowPaint.alpha = (alphaInt * 0.45f).toInt()
                    renderState.wavePaint.alpha = (alphaInt * 0.85f).toInt()
                    renderState.edgeStrokePaint.alpha = alphaInt
                    renderState.edgeGlowPaint.alpha = (alphaInt * 0.45f).toInt()
                    renderState.edgeWavePaint.alpha = (alphaInt * 0.85f).toInt()

                    // Render Frame to Bitmap
                    VisualizerTemplateRenderer.drawFrame(
                        canvas = canvas,
                        width = width.toFloat(),
                        height = height.toFloat(),
                        template = template,
                        mode = mode,
                        customColor = customColor,
                        baseThickness = baseThickness,
                        windLevel = windLevel,
                        gust = gust,
                        pulse = pulse,
                        vibrationMultiplier = vibrationScale,
                        tremorPhase = tremorPhase,
                        wavePhase = wavePhase,
                        travelAngle = travelAngle,
                        state = renderState,
                        palette = dynamicPalette
                    )

                    // Convert frame to YUV and queue to Video Encoder
                    frameBitmap.getPixels(pixels, 0, width, 0, 0, width, height)
                    encodeYUV420(pixels, yuvBuffer, width, height, isSemiPlanar)

                    val vInIx = vEnc.dequeueInputBuffer(10000)
                    if (vInIx >= 0) {
                        val inBuf = vEnc.getInputBuffer(vInIx)
                        if (inBuf != null) {
                            inBuf.clear()
                            inBuf.put(yuvBuffer)
                            val ptsUs = (f * 1_000_000L) / fps
                            val flags = if (f == totalFrames - 1) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0
                            vEnc.queueInputBuffer(vInIx, 0, yuvBuffer.size, ptsUs, flags)
                        }
                    }

                    // Feed corresponding chunk of audio to AAC Encoder
                    val targetPcmBytes = ((f + 1).toDouble() / fps * bytesPerSec).toLong()
                    while (!audioFedDone && pcmBytesFed < targetPcmBytes) {
                        val toRead = minOf(pcmChunkBuf.size.toLong(), targetPcmBytes - pcmBytesFed).toInt()
                        val bytesRead = pcmIn.read(pcmChunkBuf, 0, toRead)
                        if (bytesRead <= 0) {
                            audioFedDone = true
                            val aInIx = aEnc.dequeueInputBuffer(10000)
                            if (aInIx >= 0) {
                                aEnc.queueInputBuffer(aInIx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            }
                            break
                        }
                        val aInIx = aEnc.dequeueInputBuffer(10000)
                        if (aInIx >= 0) {
                            val inBuf = aEnc.getInputBuffer(aInIx)
                            if (inBuf != null) {
                                inBuf.clear()
                                inBuf.put(pcmChunkBuf, 0, bytesRead)
                                val ptsUs = (pcmBytesFed * 1_000_000L) / bytesPerSec
                                aEnc.queueInputBuffer(aInIx, 0, bytesRead, ptsUs, 0)
                                pcmBytesFed += bytesRead
                            }
                        }
                    }

                    drainEncoders(false)

                    if (f % 15 == 0) {
                        val pct = 15 + ((f * 83) / totalFrames)
                        postProgress(onProgress, pct)
                    }
                }

                // Finish Audio Stream if needed
                if (!audioFedDone) {
                    val aInIx = aEnc.dequeueInputBuffer(10000)
                    if (aInIx >= 0) {
                        aEnc.queueInputBuffer(aInIx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    }
                }

                // Final flush of encoders
                var drainLoops = 0
                while (drainLoops++ < 100) {
                    drainEncoders(true)
                    Thread.sleep(10)
                }

                pcmIn.close()
                frameBitmap.recycle()

                try { vEnc.stop() } catch (_: Exception) {}
                try { vEnc.release() } catch (_: Exception) {}
                try { aEnc.stop() } catch (_: Exception) {}
                try { aEnc.release() } catch (_: Exception) {}
                try { mux.stop() } catch (_: Exception) {}
                try { mux.release() } catch (_: Exception) {}

                if (session.isCancelled) {
                    outFile?.delete()
                    return@Thread
                }

                // The muxer wrote into the app's PRIVATE folder (Android/data/..., hidden
                // on Android 11+ and deleted on uninstall). Copy it into the public
                // Movies/PulseHorizon folder so it shows in the Gallery / Files and survives
                // uninstalling the app.
                val published = publishToMovies(file)
                postProgress(onProgress, 100)
                if (published) {
                    file.delete()
                    Handler(Looper.getMainLooper()).post {
                        onComplete(file) // file.name is the name it was saved under
                    }
                } else {
                    Handler(Looper.getMainLooper()).post {
                        onError("Could not save to the Movies folder. The video is kept in the app's own storage: ${file.absolutePath}")
                    }
                }

            } catch (e: Exception) {
                Log.e("DiskExporter", "Visualizer export failed", e)
                try { videoEncoder?.stop() } catch (_: Exception) {}
                try { videoEncoder?.release() } catch (_: Exception) {}
                try { audioEncoder?.stop() } catch (_: Exception) {}
                try { audioEncoder?.release() } catch (_: Exception) {}
                try { muxer?.release() } catch (_: Exception) {}
                outFile?.delete()
                Handler(Looper.getMainLooper()).post {
                    onError(e.message ?: "Export failed")
                }
            } finally {
                try { pfd?.close() } catch (_: Exception) {}
                try { tempPcmFile?.delete() } catch (_: Exception) {}
            }
        }.start()
        return session
    }

    /** Copies [src] into the public Movies/PulseHorizon folder. Returns true on success. */
    private fun publishToMovies(src: File): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                // Android 10+: MediaStore, no storage permission needed.
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, src.name)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/PulseHorizon")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return false
                try {
                    val out = resolver.openOutputStream(uri)
                    if (out == null) {
                        resolver.delete(uri, null, null)
                        return false
                    }
                    out.use { o -> FileInputStream(src).use { it.copyTo(o, 256 * 1024) } }
                    values.clear()
                    values.put(MediaStore.Video.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    true
                } catch (e: Exception) {
                    Log.e("DiskExporter", "MediaStore copy failed", e)
                    try { resolver.delete(uri, null, null) } catch (_: Exception) {}
                    false
                }
            } else {
                // Android 8-9: needs the storage permission to already be granted.
                if (context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) return false
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                    "PulseHorizon"
                )
                if (!dir.exists() && !dir.mkdirs()) return false
                val dst = File(dir, src.name)
                FileInputStream(src).use { i -> FileOutputStream(dst).use { o -> i.copyTo(o, 256 * 1024) } }
                MediaScannerConnection.scanFile(
                    context, arrayOf(dst.absolutePath), arrayOf("video/mp4"), null
                )
                true
            }
        } catch (e: Exception) {
            Log.e("DiskExporter", "publishToMovies failed", e)
            false
        }
    }

    private fun postProgress(cb: (Int) -> Unit, pct: Int) {
        Handler(Looper.getMainLooper()).post { cb(pct.coerceIn(0, 100)) }
    }

    private fun selectColorFormat(codecInfo: MediaCodecInfo, mimeType: String): Pair<Int, Boolean> {
        val capabilities = codecInfo.getCapabilitiesForType(mimeType)
        for (f in capabilities.colorFormats) {
            if (f == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar) {
                return Pair(f, true)
            }
        }
        for (f in capabilities.colorFormats) {
            if (f == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar) {
                return Pair(f, false)
            }
        }
        return Pair(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar, true)
    }

    private fun encodeYUV420(
        argb: IntArray,
        yuv: ByteArray,
        width: Int,
        height: Int,
        isSemiPlanar: Boolean
    ) {
        val frameSize = width * height
        var yIndex = 0
        var uvIndex = frameSize
        var uIndex = frameSize
        var vIndex = frameSize + frameSize / 4

        var index = 0
        for (j in 0 until height) {
            for (i in 0 until width) {
                val c = argb[index++]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF

                val y = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
                yuv[yIndex++] = y.coerceIn(0, 255).toByte()

                if (j % 2 == 0 && i % 2 == 0) {
                    val u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                    val v = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                    val uByte = u.coerceIn(0, 255).toByte()
                    val vByte = v.coerceIn(0, 255).toByte()
                    if (isSemiPlanar) {
                        yuv[uvIndex++] = uByte
                        yuv[uvIndex++] = vByte
                    } else {
                        yuv[uIndex++] = uByte
                        yuv[vIndex++] = vByte
                    }
                }
            }
        }
    }
}
