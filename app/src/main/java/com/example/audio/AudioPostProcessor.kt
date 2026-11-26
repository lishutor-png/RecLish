package com.example.audio

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

data class AudioEnhancementOptions(
    val boostVolumeAntiClip: Boolean = true,
    val reduceElectricalNoise: Boolean = true
)

data class AudioPostProcessStats(
    val inputPeak: Float,
    val outputPeak: Float,
    val inputActiveRms: Float,
    val outputActiveRms: Float,
    val appliedMakeupGain: Float,
    val estimatedNoiseFloor: Float
)

/**
 * Offline two-pass 16-bit PCM DSP processor:
 * 1. Electrical hum & leakage noise reduction:
 *    - 45 Hz 2nd-order Butterworth high-pass filter (removes DC drift & electrical rumble)
 *    - Narrow high-Q notch bank at 50/100/150 Hz and 60/120/180 Hz (removes AC mains hum & switching buzz)
 *    - Smooth stereo-linked adaptive gap expander (attenuates quiet-pause buzz/hiss without chopping voice/music)
 * 2. Anti-clipping loudness optimization:
 *    - Active-frame RMS loudness leveling up to a safe maximum gain
 *    - 5 ms lookahead brickwall peak limiter + soft-knee ceiling (<= -0.45 dBFS) so audio never clips/distorts
 */
object AudioPostProcessor {

    private const val TARGET_ACTIVE_RMS = 0.24f
    private const val LIMITER_THRESHOLD = 0.89f
    private const val HARD_CEILING = 0.94f

    private class Biquad(
        private val b0: Double,
        private val b1: Double,
        private val b2: Double,
        private val a1: Double,
        private val a2: Double
    ) {
        private var z1 = 0.0
        private var z2 = 0.0

        fun process(x: Double): Double {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }

        companion object {
            fun highPass(sampleRate: Int, cutoffHz: Double, q: Double = 0.70710678): Biquad? {
                if (cutoffHz <= 0.0 || cutoffHz >= sampleRate * 0.45) return null
                val omega = 2.0 * PI * cutoffHz / sampleRate
                val sinW = sin(omega)
                val cosW = cos(omega)
                val alpha = sinW / (2.0 * q)
                val a0 = 1.0 + alpha
                val b0 = ((1.0 + cosW) * 0.5) / a0
                val b1 = -(1.0 + cosW) / a0
                val b2 = b0
                val a1 = (-2.0 * cosW) / a0
                val a2 = (1.0 - alpha) / a0
                return Biquad(b0, b1, b2, a1, a2)
            }

            fun notch(sampleRate: Int, centerHz: Double, q: Double): Biquad? {
                if (centerHz <= 0.0 || centerHz >= sampleRate * 0.45) return null
                val omega = 2.0 * PI * centerHz / sampleRate
                val sinW = sin(omega)
                val cosW = cos(omega)
                val alpha = sinW / (2.0 * q)
                val a0 = 1.0 + alpha
                val b0 = 1.0 / a0
                val b1 = (-2.0 * cosW) / a0
                val b2 = 1.0 / a0
                val a1 = b1
                val a2 = (1.0 - alpha) / a0
                return Biquad(b0, b1, b2, a1, a2)
            }
        }
    }

    private fun createElectricalFilterChain(sampleRate: Int): List<Biquad> {
        return listOfNotNull(
            Biquad.highPass(sampleRate, 45.0, 0.70710678),
            // 50 Hz AC mains hum & harmonics (common in Indonesia / 220V grids)
            Biquad.notch(sampleRate, 50.0, 10.0),
            Biquad.notch(sampleRate, 100.0, 10.0),
            Biquad.notch(sampleRate, 150.0, 10.0),
            // 60 Hz & switching power-supply hum harmonics
            Biquad.notch(sampleRate, 60.0, 12.0),
            Biquad.notch(sampleRate, 120.0, 12.0),
            Biquad.notch(sampleRate, 180.0, 12.0)
        )
    }

    private fun applyFilterChain(sample: Double, filters: List<Biquad>): Double {
        var v = sample
        for (i in filters.indices) {
            v = filters[i].process(v)
        }
        return v
    }

    private data class AnalysisSummary(
        val inputPeak: Float,
        val activeRms: Float,
        val noiseFloor: Float,
        val makeupGain: Float,
        val hasQuietGaps: Boolean
    )

    private fun analyzePcm(
        rawPcmFile: File,
        sampleRate: Int,
        channels: Int,
        options: AudioEnhancementOptions
    ): AnalysisSummary {
        val chCount = channels.coerceIn(1, 2)
        val filterChains = if (options.reduceElectricalNoise) {
            Array(chCount) { createElectricalFilterChain(sampleRate) }
        } else {
            emptyArray()
        }

        val frameSamples = (sampleRate / 50).coerceAtLeast(160) // ~20ms analysis frames
        val bytesPerSampleFrame = chCount * 2
        val readBuf = ByteArray(4096 * bytesPerSampleFrame)
        val frameRmsList = ArrayList<Float>(1024)

        var accumSq = 0.0
        var accumCount = 0
        var maxPeak = 0f

        BufferedInputStream(FileInputStream(rawPcmFile)).use { inp ->
            while (true) {
                val bytesRead = inp.read(readBuf)
                if (bytesRead <= 0) break
                val totalFrames = bytesRead / bytesPerSampleFrame
                for (f in 0 until totalFrames) {
                    val base = f * bytesPerSampleFrame
                    var frameEnergy = 0.0
                    for (c in 0 until chCount) {
                        val off = base + c * 2
                        val rawSample = (((readBuf[off + 1].toInt()) shl 8) or (readBuf[off].toInt() and 0xFF)).toShort().toDouble() / 32768.0
                        val filtered = if (options.reduceElectricalNoise) {
                            applyFilterChain(rawSample, filterChains[c])
                        } else {
                            rawSample
                        }
                        val absVal = abs(filtered).toFloat()
                        if (absVal > maxPeak) maxPeak = absVal
                        frameEnergy += filtered * filtered
                    }
                    accumSq += frameEnergy / chCount
                    accumCount++
                    if (accumCount >= frameSamples) {
                        frameRmsList.add(sqrt(accumSq / accumCount).toFloat())
                        accumSq = 0.0
                        accumCount = 0
                    }
                }
            }
        }
        if (accumCount > 0) {
            frameRmsList.add(sqrt(accumSq / accumCount).toFloat())
        }

        if (frameRmsList.isEmpty()) {
            return AnalysisSummary(0f, 0f, 0f, 1f, false)
        }

        val nonZeroSorted = frameRmsList.filter { it > 1e-6f }.sorted()
        val hasQuietGaps: Boolean
        val noiseFloor: Float
        if (nonZeroSorted.size >= 8) {
            val p10 = nonZeroSorted[((nonZeroSorted.size - 1) * 0.10f).toInt()]
            val p85 = nonZeroSorted[((nonZeroSorted.size - 1) * 0.85f).toInt()]
            // A recording has genuine quiet gaps only if its 10th percentile is clearly lower than active peaks and below -30 dBFS
            hasQuietGaps = p10 < min(p85 * 0.45f, 0.03f)
            noiseFloor = if (hasQuietGaps) {
                p10.coerceIn(0.0002f, 0.028f)
            } else {
                min(p10 * 0.25f, 0.005f).coerceAtLeast(0.0002f)
            }
        } else {
            hasQuietGaps = false
            noiseFloor = 0.001f
        }

        val gateThresh = max(noiseFloor * 2.2f, 0.003f)
        var activeSqSum = 0.0
        var activeFrames = 0
        var overallSqSum = 0.0
        for (rms in frameRmsList) {
            overallSqSum += rms * rms
            if (rms >= gateThresh) {
                activeSqSum += rms * rms
                activeFrames++
            }
        }

        val activeRms = if (activeFrames > 0) {
            sqrt(activeSqSum / activeFrames).toFloat()
        } else {
            sqrt(overallSqSum / frameRmsList.size).toFloat()
        }

        val makeupGain = if (options.boostVolumeAntiClip && activeRms > 0.0005f) {
            val maxAllowedGain = if (options.reduceElectricalNoise) 5.5f else 4.0f
            (TARGET_ACTIVE_RMS / activeRms).coerceIn(1.0f, maxAllowedGain)
        } else {
            1.0f
        }

        return AnalysisSummary(
            inputPeak = maxPeak,
            activeRms = activeRms,
            noiseFloor = noiseFloor,
            makeupGain = makeupGain,
            hasQuietGaps = hasQuietGaps
        )
    }

    /**
     * Processes [rawPcmFile] (16-bit little-endian PCM) and writes the enhanced PCM to [targetPcmFile].
     * Both files must be different files.
     */
    fun processPcm(
        rawPcmFile: File,
        targetPcmFile: File,
        sampleRate: Int = 44100,
        channels: Int = 2,
        options: AudioEnhancementOptions = AudioEnhancementOptions()
    ): AudioPostProcessStats {
        if (!options.boostVolumeAntiClip && !options.reduceElectricalNoise) {
            rawPcmFile.inputStream().use { inp ->
                targetPcmFile.outputStream().use { out ->
                    inp.copyTo(out)
                }
            }
            return AudioPostProcessStats(0f, 0f, 0f, 0f, 1f, 0f)
        }

        val chCount = channels.coerceIn(1, 2)
        val analysis = analyzePcm(rawPcmFile, sampleRate, chCount, options)
        val filterChains = if (options.reduceElectricalNoise) {
            Array(chCount) { createElectricalFilterChain(sampleRate) }
        } else {
            emptyArray()
        }

        // Noise gate / downward expander parameters (active only on quiet gaps)
        val openThresh = (analysis.noiseFloor * 2.3f).coerceIn(0.002f, 0.042f)
        val closeThresh = (analysis.noiseFloor * 1.45f).coerceIn(0.001f, 0.028f)
        val minGapGain = if (analysis.hasQuietGaps) 0.06f else 0.18f
        val envAttackCoeff = (1.0 - exp(-1.0 / (0.002 * sampleRate))).toFloat()
        val envReleaseCoeff = (1.0 - exp(-1.0 / (0.075 * sampleRate))).toFloat()
        val gateOpenCoeff = (1.0 - exp(-1.0 / (0.004 * sampleRate))).toFloat()
        val gateCloseCoeff = (1.0 - exp(-1.0 / (0.180 * sampleRate))).toFloat()
        val holdSamples = (sampleRate * 0.14).toInt().coerceAtLeast(1)

        var signalEnv = 0f
        var gateGain = 1f
        var holdCounter = 0

        // 5 ms lookahead limiter ring buffer + monotonic deque for O(1) window peak lookup
        val lookaheadFrames = ((sampleRate * 0.005).toInt()).coerceIn(32, 1024)
        val ringL = FloatArray(lookaheadFrames)
        val ringR = FloatArray(lookaheadFrames)
        val ringPeak = FloatArray(lookaheadFrames)
        val dequeIdx = LongArray(lookaheadFrames + 1)
        var dqHead = 0
        var dqTail = 0
        val dqCap = dequeIdx.size

        val limAttackCoeff = (1.0 - exp(-1.0 / (0.0015 * sampleRate))).toFloat()
        val limReleaseCoeff = (1.0 - exp(-1.0 / (0.090 * sampleRate))).toFloat()
        var limGain = 1f

        val bytesPerFrame = chCount * 2
        val inBuf = ByteArray(4096 * bytesPerFrame)
        val outBuf = ByteArray(4096 * bytesPerFrame)
        var outPos = 0

        var frameIndex = 0L
        var outputPeak = 0f
        var outSqSum = 0.0
        var outFrameCount = 0L

        fun softKneeSafetyLimit(x: Float): Float {
            val ax = abs(x)
            if (ax <= 0.88f) return x
            val sign = if (x >= 0f) 1f else -1f
            // Smooth tanh compression inside the [0.88 .. 0.94] headroom zone
            val excess = (ax - 0.88f) / 0.06f
            val compressed = 0.88f + 0.06f * tanh(excess.toDouble()).toFloat()
            return sign * min(compressed, HARD_CEILING)
        }

        fun emitFrame(lSample: Float, rSample: Float, futureWindowPeak: Float, out: BufferedOutputStream) {
            val scaledFuture = futureWindowPeak * analysis.makeupGain
            val targetLimGain = if (options.boostVolumeAntiClip && scaledFuture > LIMITER_THRESHOLD) {
                (LIMITER_THRESHOLD / scaledFuture).coerceIn(0.05f, 1.0f)
            } else {
                1.0f
            }

            limGain += if (targetLimGain < limGain) {
                limAttackCoeff * (targetLimGain - limGain)
            } else {
                limReleaseCoeff * (targetLimGain - limGain)
            }

            // Instant safety guard if a steep wavefront rises within < 1.5 ms
            val currPeak = max(abs(lSample), abs(rSample)) * analysis.makeupGain
            val effectiveGain = if (options.boostVolumeAntiClip && currPeak * limGain > HARD_CEILING) {
                (HARD_CEILING / currPeak).coerceAtMost(limGain)
            } else {
                limGain
            } * analysis.makeupGain

            val finalL = softKneeSafetyLimit(lSample * effectiveGain)
            val finalR = softKneeSafetyLimit(rSample * effectiveGain)

            if (chCount == 1) {
                val absOut = abs(finalL)
                if (absOut > outputPeak) outputPeak = absOut
                outSqSum += finalL * finalL
                val s = (finalL * 32767.0f).roundToInt().coerceIn(-32767, 32767)
                outBuf[outPos++] = (s and 0xFF).toByte()
                outBuf[outPos++] = ((s shr 8) and 0xFF).toByte()
            } else {
                val absOut = max(abs(finalL), abs(finalR))
                if (absOut > outputPeak) outputPeak = absOut
                outSqSum += 0.5 * (finalL * finalL + finalR * finalR)
                val sl = (finalL * 32767.0f).roundToInt().coerceIn(-32767, 32767)
                val sr = (finalR * 32767.0f).roundToInt().coerceIn(-32767, 32767)
                outBuf[outPos++] = (sl and 0xFF).toByte()
                outBuf[outPos++] = ((sl shr 8) and 0xFF).toByte()
                outBuf[outPos++] = (sr and 0xFF).toByte()
                outBuf[outPos++] = ((sr shr 8) and 0xFF).toByte()
            }
            outFrameCount++

            if (outPos >= outBuf.size - bytesPerFrame) {
                out.write(outBuf, 0, outPos)
                outPos = 0
            }
        }

        BufferedInputStream(FileInputStream(rawPcmFile)).use { inp ->
            BufferedOutputStream(FileOutputStream(targetPcmFile)).use { out ->
                while (true) {
                    val bytesRead = inp.read(inBuf)
                    if (bytesRead <= 0) break
                    val totalFrames = bytesRead / bytesPerFrame
                    for (f in 0 until totalFrames) {
                        val base = f * bytesPerSampleFrame(chCount)
                        val rawL = (((inBuf[base + 1].toInt()) shl 8) or (inBuf[base].toInt() and 0xFF)).toShort().toDouble() / 32768.0
                        val rawR = if (chCount == 2) {
                            (((inBuf[base + 3].toInt()) shl 8) or (inBuf[base + 2].toInt() and 0xFF)).toShort().toDouble() / 32768.0
                        } else {
                            rawL
                        }

                        var procL = if (options.reduceElectricalNoise) {
                            applyFilterChain(rawL, filterChains[0]).toFloat()
                        } else {
                            rawL.toFloat()
                        }
                        var procR = if (options.reduceElectricalNoise) {
                            if (chCount == 2) applyFilterChain(rawR, filterChains[1]).toFloat() else procL
                        } else {
                            rawR.toFloat()
                        }

                        if (options.reduceElectricalNoise) {
                            val absStereo = max(abs(procL), abs(procR))
                            signalEnv += if (absStereo > signalEnv) {
                                envAttackCoeff * (absStereo - signalEnv)
                            } else {
                                envReleaseCoeff * (absStereo - signalEnv)
                            }

                            val targetGate = when {
                                signalEnv >= openThresh -> {
                                    holdCounter = holdSamples
                                    1.0f
                                }
                                holdCounter > 0 -> {
                                    holdCounter--
                                    1.0f
                                }
                                signalEnv <= closeThresh -> minGapGain
                                else -> {
                                    val ratio = (signalEnv - closeThresh) / max(openThresh - closeThresh, 1e-6f)
                                    minGapGain + ratio * (1.0f - minGapGain)
                                }
                            }

                            gateGain += if (targetGate > gateGain) {
                                gateOpenCoeff * (targetGate - gateGain)
                            } else {
                                gateCloseCoeff * (targetGate - gateGain)
                            }

                            procL *= gateGain
                            procR *= gateGain
                        }

                        val curPeak = max(abs(procL), abs(procR))

                        // Push new frame into lookahead ring + monotonic deque
                        if (frameIndex >= lookaheadFrames) {
                            val emitSlot = (frameIndex % lookaheadFrames).toInt()
                            // Evict expired head if outside [frameIndex - lookaheadFrames + 1 .. frameIndex]
                            val oldestValid = frameIndex - lookaheadFrames
                            while (dqHead != dqTail && dequeIdx[dqHead] < oldestValid) {
                                dqHead = (dqHead + 1) % dqCap
                            }
                            val windowMax = if (dqHead != dqTail) {
                                val maxSlot = (dequeIdx[dqHead] % lookaheadFrames).toInt()
                                ringPeak[maxSlot]
                            } else {
                                curPeak
                            }
                            emitFrame(ringL[emitSlot], ringR[emitSlot], windowMax, out)
                        }

                        val writeSlot = (frameIndex % lookaheadFrames).toInt()
                        ringL[writeSlot] = procL
                        ringR[writeSlot] = procR
                        ringPeak[writeSlot] = curPeak

                        while (dqHead != dqTail) {
                            val lastSlot = (dequeIdx[(dqTail - 1 + dqCap) % dqCap] % lookaheadFrames).toInt()
                            if (ringPeak[lastSlot] <= curPeak) {
                                dqTail = (dqTail - 1 + dqCap) % dqCap
                            } else {
                                break
                            }
                        }
                        dequeIdx[dqTail] = frameIndex
                        dqTail = (dqTail + 1) % dqCap
                        frameIndex++
                    }
                }

                // Drain remaining frames in lookahead ring
                val remaining = min(frameIndex, lookaheadFrames.toLong()).toInt()
                val startEmitIdx = frameIndex - remaining
                for (i in 0 until remaining) {
                    val idx = startEmitIdx + i
                    val slot = (idx % lookaheadFrames).toInt()
                    while (dqHead != dqTail && dequeIdx[dqHead] < idx) {
                        dqHead = (dqHead + 1) % dqCap
                    }
                    val windowMax = if (dqHead != dqTail) {
                        val maxSlot = (dequeIdx[dqHead] % lookaheadFrames).toInt()
                        ringPeak[maxSlot]
                    } else {
                        ringPeak[slot]
                    }
                    emitFrame(ringL[slot], ringR[slot], windowMax, out)
                }

                if (outPos > 0) {
                    out.write(outBuf, 0, outPos)
                }
                out.flush()
            }
        }

        val outputRms = if (outFrameCount > 0) sqrt(outSqSum / outFrameCount).toFloat() else 0f
        return AudioPostProcessStats(
            inputPeak = analysis.inputPeak,
            outputPeak = outputPeak,
            inputActiveRms = analysis.activeRms,
            outputActiveRms = outputRms,
            appliedMakeupGain = analysis.makeupGain,
            estimatedNoiseFloor = analysis.noiseFloor
        )
    }

    private fun bytesPerSampleFrame(chCount: Int): Int = chCount * 2
}
