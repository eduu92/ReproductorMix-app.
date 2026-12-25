package com.example.player

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

data class WaveformAnalysis(
    val bars: List<Float>,
    val bpm: Float,
)

object WaveformExtractor {

    suspend fun extractWaveform(
        context: Context,
        uri: Uri,
        barCount: Int = 96,
        knownBpm: Float? = null,
    ): WaveformAnalysis = withContext(Dispatchers.IO) {
        val safeBarCount = barCount.coerceIn(24, 160)

        // Fast exact PCM reader for uncompressed WAV files (including bundled raw demos).
        val wavResult = tryExtractFromWav(context, uri, safeBarCount, knownBpm)
        if (wavResult != null) return@withContext wavResult

        // Full MediaExtractor + MediaCodec decoder for MP3, M4A, AAC, FLAC, OGG, etc.
        val codecResult = tryExtractWithMediaCodec(context, uri, safeBarCount, knownBpm)
        if (codecResult != null) return@withContext codecResult

        WaveformAnalysis(
            bars = List(safeBarCount) { 0.12f },
            bpm = knownBpm ?: 120f,
        )
    }

    private fun tryExtractFromWav(
        context: Context,
        uri: Uri,
        barCount: Int,
        knownBpm: Float?,
    ): WaveformAnalysis? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                parseWavStream(stream, barCount, knownBpm)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun parseWavStream(
        stream: InputStream,
        barCount: Int,
        knownBpm: Float?,
    ): WaveformAnalysis? {
        val header = ByteArray(12)
        if (readFully(stream, header) < 12) return null

        val riff = String(header, 0, 4, Charsets.US_ASCII)
        val wave = String(header, 8, 4, Charsets.US_ASCII)
        if (riff != "RIFF" || wave != "WAVE") return null

        var channels = 1
        var sampleRate = 22050
        var bitsPerSample = 16
        var audioFormat = 1
        var dataSize = -1L

        val chunkHeader = ByteArray(8)
        while (readFully(stream, chunkHeader) == 8) {
            val chunkId = String(chunkHeader, 0, 4, Charsets.US_ASCII)
            val chunkSize = ByteBuffer.wrap(chunkHeader, 4, 4)
                .order(ByteOrder.LITTLE_ENDIAN)
                .int
                .toLong() and 0xFFFFFFFFL

            when (chunkId) {
                "fmt " -> {
                    val fmtBytes = ByteArray(chunkSize.toInt().coerceAtLeast(16))
                    if (readFully(stream, fmtBytes) < 16) return null
                    val buf = ByteBuffer.wrap(fmtBytes).order(ByteOrder.LITTLE_ENDIAN)
                    audioFormat = buf.short.toInt() and 0xFFFF
                    channels = (buf.short.toInt() and 0xFFFF).coerceAtLeast(1)
                    sampleRate = buf.int.coerceAtLeast(8000)
                    buf.int // byteRate
                    buf.short // blockAlign
                    bitsPerSample = (buf.short.toInt() and 0xFFFF).coerceAtLeast(8)
                }

                "data" -> {
                    dataSize = chunkSize
                    break
                }

                else -> {
                    skipBytes(stream, chunkSize)
                }
            }
            if (chunkSize % 2L == 1L) skipBytes(stream, 1L)
        }

        if (dataSize <= 0L || (audioFormat != 1 && audioFormat != 3)) return null
        val bytesPerSample = (bitsPerSample / 8).coerceAtLeast(1)
        val frameSize = bytesPerSample * channels
        val totalFrames = dataSize / frameSize
        if (totalFrames <= 0L) return null

        val framesPerBin = max(1L, totalFrames / barCount)
        val peaks = FloatArray(barCount)
        val rmsSums = DoubleArray(barCount)
        val counts = IntArray(barCount)

        val envStepFrames = max(1, sampleRate / 50) // 50 Hz envelope for BPM estimation
        val maxEnvSamples = 1800
        val envelope = FloatArray(maxEnvSamples)
        var envIndex = 0
        var envAccum = 0f
        var envCount = 0

        val readBuffer = ByteArray(8192)
        var currentFrame = 0L
        var leftover = 0

        while (currentFrame < totalFrames) {
            val bytesRead = stream.read(readBuffer, leftover, readBuffer.size - leftover)
            if (bytesRead <= 0) break
            val available = leftover + bytesRead
            val framesInChunk = available / frameSize
            val consumedBytes = framesInChunk * frameSize

            var offset = 0
            for (f in 0 until framesInChunk) {
                val bin = ((currentFrame + f) / framesPerBin).toInt().coerceIn(0, barCount - 1)
                var sampleSum = 0.0
                for (c in 0 until channels) {
                    val sampleOffset = offset + c * bytesPerSample
                    val normalized = when {
                        audioFormat == 1 && bitsPerSample == 16 -> {
                            val lo = readBuffer[sampleOffset].toInt() and 0xFF
                            val hi = readBuffer[sampleOffset + 1].toInt()
                            ((hi shl 8) or lo).toShort().toDouble() / 32768.0
                        }

                        audioFormat == 1 && bitsPerSample == 8 -> {
                            ((readBuffer[sampleOffset].toInt() and 0xFF) - 128) / 128.0
                        }

                        audioFormat == 1 && bitsPerSample == 24 -> {
                            val b0 = readBuffer[sampleOffset].toInt() and 0xFF
                            val b1 = readBuffer[sampleOffset + 1].toInt() and 0xFF
                            val b2 = readBuffer[sampleOffset + 2].toInt()
                            ((b2 shl 16) or (b1 shl 8) or b0).toDouble() / 8388608.0
                        }

                        audioFormat == 3 && bitsPerSample == 32 -> {
                            ByteBuffer.wrap(readBuffer, sampleOffset, 4)
                                .order(ByteOrder.LITTLE_ENDIAN)
                                .float
                                .toDouble()
                                .coerceIn(-1.0, 1.0)
                        }

                        else -> 0.0
                    }
                    sampleSum += abs(normalized)
                }
                val amplitude = (sampleSum / channels).toFloat()
                if (amplitude > peaks[bin]) peaks[bin] = amplitude
                rmsSums[bin] += amplitude * amplitude
                counts[bin]++

                if (knownBpm == null && envIndex < maxEnvSamples) {
                    envAccum += amplitude
                    envCount++
                    if (envCount >= envStepFrames) {
                        envelope[envIndex++] = envAccum / envCount
                        envAccum = 0f
                        envCount = 0
                    }
                }
                offset += frameSize
            }

            currentFrame += framesInChunk
            leftover = available - consumedBytes
            if (leftover > 0) {
                System.arraycopy(readBuffer, consumedBytes, readBuffer, 0, leftover)
            }
        }

        val combined = FloatArray(barCount) { idx ->
            val rms = if (counts[idx] > 0) sqrt(rmsSums[idx] / counts[idx]).toFloat() else 0f
            (rms * 0.65f + peaks[idx] * 0.35f)
        }
        val bpm = knownBpm ?: estimateBpmFromEnvelope(envelope, envIndex, envRateHz = 50f)
        return WaveformAnalysis(
            bars = normalizeBars(combined),
            bpm = bpm,
        )
    }

    private fun tryExtractWithMediaCodec(
        context: Context,
        uri: Uri,
        barCount: Int,
        knownBpm: Float?,
    ): WaveformAnalysis? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
            extractor.setDataSource(context, uri, null)
            var audioTrackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val trackFormat = extractor.getTrackFormat(i)
                val mime = trackFormat.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    format = trackFormat
                    break
                }
            }
            if (audioTrackIndex < 0 || format == null) return null

            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION)
            } else {
                0L
            }
            if (durationUs <= 0L) return null

            extractor.selectTrack(audioTrackIndex)
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            val peaks = FloatArray(barCount)
            val rmsSums = DoubleArray(barCount)
            val counts = IntArray(barCount)

            val binDurationUs = max(1L, durationUs / barCount)
            val strideUs = if (durationUs > 90_000_000L) binDurationUs else 0L
            var nextSeekUs = 0L
            var sawInputEos = false
            var sawOutputEos = false
            var decodedFrames = 0
            val maxDecodedFrames = 900

            val bpmEnvSize = 512
            val bpmEnv = FloatArray(bpmEnvSize)
            val bpmEnvCount = IntArray(bpmEnvSize)
            val bpmWindowUs = max(1L, durationUs.coerceAtMost(30_000_000L))

            while (!sawOutputEos && decodedFrames < maxDecodedFrames) {
                if (!sawInputEos) {
                    val inputIndex = codec.dequeueInputBuffer(8_000L)
                    if (inputIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputIndex)
                        if (inputBuffer != null) {
                            val sampleSize = extractor.readSampleData(inputBuffer, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(
                                    inputIndex,
                                    0,
                                    0,
                                    0L,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                                )
                                sawInputEos = true
                            } else {
                                val sampleTimeUs = extractor.sampleTime
                                codec.queueInputBuffer(inputIndex, 0, sampleSize, sampleTimeUs, 0)
                                if (strideUs > 0L) {
                                    nextSeekUs += strideUs
                                    if (nextSeekUs >= durationUs) {
                                        sawInputEos = true
                                    } else {
                                        extractor.seekTo(nextSeekUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                                    }
                                } else {
                                    extractor.advance()
                                }
                            }
                        }
                    }
                }

                val outputIndex = codec.dequeueOutputBuffer(bufferInfo, 8_000L)
                if (outputIndex >= 0) {
                    val outputBuffer = codec.getOutputBuffer(outputIndex)
                    if (outputBuffer != null && bufferInfo.size > 0) {
                        val ptsUs = bufferInfo.presentationTimeUs
                        val bin = (ptsUs / binDurationUs).toInt().coerceIn(0, barCount - 1)
                        val shortBuffer = outputBuffer.duplicate()
                        shortBuffer.position(bufferInfo.offset)
                        shortBuffer.limit(bufferInfo.offset + bufferInfo.size)
                        shortBuffer.order(ByteOrder.LITTLE_ENDIAN)
                        val shorts = shortBuffer.asShortBuffer()
                        val step = max(1, shorts.remaining() / 48)
                        var localSum = 0f
                        var localCount = 0
                        var i = 0
                        while (i < shorts.remaining()) {
                            val amp = abs(shorts.get(i).toFloat() / 32768f)
                            if (amp > peaks[bin]) peaks[bin] = amp
                            rmsSums[bin] += (amp * amp).toDouble()
                            counts[bin]++
                            localSum += amp
                            localCount++
                            i += step
                        }
                        if (knownBpm == null && localCount > 0 && ptsUs in 0L..bpmWindowUs) {
                            val eBin = ((ptsUs.toFloat() / bpmWindowUs) * (bpmEnvSize - 1))
                                .toInt()
                                .coerceIn(0, bpmEnvSize - 1)
                            bpmEnv[eBin] += localSum / localCount
                            bpmEnvCount[eBin]++
                        }
                        decodedFrames++
                    }
                    codec.releaseOutputBuffer(outputIndex, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        sawOutputEos = true
                    }
                }
            }

            if (counts.all { it == 0 }) return null

            val rawBars = FloatArray(barCount) { idx ->
                if (counts[idx] > 0) {
                    val rms = sqrt(rmsSums[idx] / counts[idx]).toFloat()
                    rms * 0.65f + peaks[idx] * 0.35f
                } else {
                    0f
                }
            }
            interpolateEmptyBins(rawBars)

            val bpm = if (knownBpm != null) {
                knownBpm
            } else {
                val avgEnv = FloatArray(bpmEnvSize) { idx ->
                    if (bpmEnvCount[idx] > 0) bpmEnv[idx] / bpmEnvCount[idx] else 0f
                }
                interpolateEmptyBins(avgEnv)
                val envRateHz = bpmEnvSize / (bpmWindowUs / 1_000_000f)
                estimateBpmFromEnvelope(avgEnv, bpmEnvSize, envRateHz)
            }

            WaveformAnalysis(
                bars = normalizeBars(rawBars),
                bpm = bpm,
            )
        } catch (_: Exception) {
            null
        } finally {
            try {
                codec?.stop()
            } catch (_: Exception) {
            }
            try {
                codec?.release()
            } catch (_: Exception) {
            }
            try {
                extractor.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun estimateBpmFromEnvelope(
        envelope: FloatArray,
        length: Int,
        envRateHz: Float,
    ): Float {
        if (length < 40 || envRateHz <= 2f) return 120f

        // Positive onset delta envelope emphasizes kick/snare pulses cleanly.
        val onset = FloatArray(length)
        for (i in 1 until length) {
            val diff = envelope[i] - envelope[i - 1]
            onset[i] = if (diff > 0f) diff else 0f
        }

        val minLag = (envRateHz * 60f / 160f).toInt().coerceAtLeast(2)
        val maxLag = (envRateHz * 60f / 72f).toInt().coerceAtMost(length / 2)
        if (maxLag <= minLag) return 120f

        var bestLag = -1
        var bestScore = 0.0
        for (lag in minLag..maxLag) {
            var corr = 0.0
            val count = length - lag
            for (i in 0 until count) {
                corr += onset[i] * onset[i + lag]
            }
            val score = corr / count
            if (score > bestScore) {
                bestScore = score
                bestLag = lag
            }
        }

        if (bestLag <= 0 || bestScore <= 1e-6) return 120f
        var estimated = (60f * envRateHz) / bestLag
        while (estimated < 75f) estimated *= 2f
        while (estimated > 165f) estimated /= 2f
        return estimated.coerceIn(75f, 165f)
    }

    private fun interpolateEmptyBins(bars: FloatArray) {
        var lastNonZero = -1
        for (i in bars.indices) {
            if (bars[i] > 0f) {
                if (lastNonZero in 0 until i - 1) {
                    val start = bars[lastNonZero]
                    val end = bars[i]
                    val gap = (i - lastNonZero).toFloat()
                    for (j in (lastNonZero + 1) until i) {
                        val frac = (j - lastNonZero) / gap
                        bars[j] = start + (end - start) * frac
                    }
                }
                lastNonZero = i
            }
        }
        val firstNonZero = bars.indexOfFirst { it > 0f }
        if (firstNonZero > 0) {
            for (i in 0 until firstNonZero) bars[i] = bars[firstNonZero]
        }
        if (lastNonZero in 0 until bars.lastIndex) {
            for (i in (lastNonZero + 1) until bars.size) bars[i] = bars[lastNonZero]
        }
    }

    private fun normalizeBars(raw: FloatArray): List<Float> {
        val maxVal = raw.maxOrNull()?.coerceAtLeast(0.001f) ?: 1f
        return raw.map { value ->
            val scaled = (value / maxVal).coerceIn(0f, 1f)
            (0.08f + scaled * 0.92f).coerceIn(0.08f, 1f)
        }
    }

    private fun readFully(stream: InputStream, buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val read = stream.read(buffer, total, buffer.size - total)
            if (read <= 0) break
            total += read
        }
        return total
    }

    private fun skipBytes(stream: InputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        while (remaining > 0L) {
            val skipped = stream.skip(remaining)
            if (skipped <= 0L) {
                if (stream.read() == -1) break
                remaining--
            } else {
                remaining -= skipped
            }
        }
    }
}
