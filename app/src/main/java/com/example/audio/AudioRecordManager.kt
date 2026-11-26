package com.example.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.NoiseSuppressor
import android.media.projection.MediaProjection
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.sqrt

enum class RecordingStatus {
    IDLE, RECORDING, PAUSED, PROCESSING, FINISHED, ERROR
}

enum class AudioCaptureSource {
    BROWSER_INTERNAL, MICROPHONE
}

data class RecorderState(
    val status: RecordingStatus = RecordingStatus.IDLE,
    val durationMs: Long = 0L,
    val amplitude: Float = 0f, // 0.0 to 1.0
    val activeSource: AudioCaptureSource = AudioCaptureSource.BROWSER_INTERNAL,
    val format: String = "MP3",
    val currentFile: File? = null,
    val errorMessage: String? = null
)

class AudioRecordManager(private val context: Context) {
    private val scope = CoroutineScope(Dispatchers.Default + Job())

    private val _recorderState = MutableStateFlow(RecorderState())
    val recorderState: StateFlow<RecorderState> = _recorderState.asStateFlow()

    private var audioRecord: AudioRecord? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var captureThread: Thread? = null
    @Volatile private var isCapturing = false
    @Volatile private var isCapturePaused = false
    private var captureChannels = 2

    private var startTimeMs = 0L
    private var accumulatedDurationMs = 0L
    private var timerJob: Job? = null
    private var targetOutputFile: File? = null
    private var tempPcmFile: File? = null

    companion object {
        const val SAMPLE_RATE = 44100
        const val MP3_BITRATE_KBPS = 192
        var mediaProjection: MediaProjection? = null
    }

    /**
     * Starts audio recording.
     * - [AudioCaptureSource.BROWSER_INTERNAL] uses [AudioPlaybackCaptureConfiguration] + [AudioRecord]
     *   at natural 1:1 unity gain (no amplification, limiter, or aggressive DSP on music).
     * - [AudioCaptureSource.MICROPHONE] uses [AudioRecord] with optional lightweight platform
     *   [NoiseSuppressor] when available, also at natural 1:1 level without amplification/clipping.
     */
    @SuppressLint("MissingPermission")
    suspend fun startRecording(
        outputFile: File,
        format: String = "MP3",
        source: AudioCaptureSource = AudioCaptureSource.BROWSER_INTERNAL
    ): Boolean = withContext(Dispatchers.IO) {
        stopRecording() // ensure any previous session is cleaned up

        targetOutputFile = outputFile

        if (source == AudioCaptureSource.BROWSER_INTERNAL) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                _recorderState.value = RecorderState(
                    status = RecordingStatus.ERROR,
                    errorMessage = "Perekaman audio internal memerlukan Android 10 (API 29) atau lebih baru."
                )
                return@withContext false
            }
            if (mediaProjection == null) {
                _recorderState.value = RecorderState(
                    status = RecordingStatus.ERROR,
                    errorMessage = "Izin tangkap audio sistem belum aktif. Aktifkan izin terlebih dahulu."
                )
                return@withContext false
            }

            _recorderState.value = RecorderState(
                status = RecordingStatus.RECORDING,
                durationMs = 0L,
                amplitude = 0f,
                activeSource = AudioCaptureSource.BROWSER_INTERNAL,
                format = format,
                currentFile = outputFile
            )

            startTimeMs = SystemClock.elapsedRealtime()
            accumulatedDurationMs = 0L
            startTimer()

            return@withContext startInternalCapture()
        } else {
            _recorderState.value = RecorderState(
                status = RecordingStatus.RECORDING,
                durationMs = 0L,
                amplitude = 0f,
                activeSource = AudioCaptureSource.MICROPHONE,
                format = format,
                currentFile = outputFile
            )

            startTimeMs = SystemClock.elapsedRealtime()
            accumulatedDurationMs = 0L
            startTimer()

            return@withContext startMicrophoneCapture()
        }
    }

    @SuppressLint("MissingPermission")
    private fun startInternalCapture(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val projection = mediaProjection ?: run {
            _recorderState.value = _recorderState.value.copy(
                status = RecordingStatus.ERROR,
                errorMessage = "MediaProjection belum siap untuk merekam audio internal."
            )
            return false
        }

        try {
            val channelConfig = AudioFormat.CHANNEL_IN_STEREO
            val audioFormat = AudioFormat.ENCODING_PCM_16BIT
            val minBufferSize = AudioRecord.getMinBufferSize(SAMPLE_RATE, channelConfig, audioFormat)
            val bufferSize = minBufferSize.coerceAtLeast(16384)

            val playbackCaptureConfig = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()

            val record = AudioRecord.Builder()
                .setAudioPlaybackCaptureConfig(playbackCaptureConfig)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(audioFormat)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(channelConfig)
                        .build()
                )
                .setBufferSizeInBytes(bufferSize)
                .build()

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                _recorderState.value = _recorderState.value.copy(
                    status = RecordingStatus.ERROR,
                    errorMessage = "Gagal menginisialisasi perekam audio internal (STATE_UNINITIALIZED)."
                )
                return false
            }

            captureChannels = 2
            audioRecord = record
            noiseSuppressor = null
            startPcmCaptureThread(record, bufferSize, "InternalAudioCaptureThread")
            return true
        } catch (e: Exception) {
            e.printStackTrace()
            _recorderState.value = _recorderState.value.copy(
                status = RecordingStatus.ERROR,
                errorMessage = "Gagal merekam audio internal: ${e.message}"
            )
            return false
        }
    }

    @SuppressLint("MissingPermission")
    private fun startMicrophoneCapture(): Boolean {
        try {
            val channelConfig = AudioFormat.CHANNEL_IN_MONO
            val audioFormat = AudioFormat.ENCODING_PCM_16BIT
            val minBufferSize = AudioRecord.getMinBufferSize(SAMPLE_RATE, channelConfig, audioFormat)
            val bufferSize = minBufferSize.coerceAtLeast(8192)

            val record = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                channelConfig,
                audioFormat,
                bufferSize
            )

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                _recorderState.value = _recorderState.value.copy(
                    status = RecordingStatus.ERROR,
                    errorMessage = "Gagal menginisialisasi mikrofon (STATE_UNINITIALIZED)."
                )
                return false
            }

            // Attach lightweight platform NoiseSuppressor if available and enabled
            noiseSuppressor = if (AudioPreferences.isMicNoiseSuppressorEnabled(context) && NoiseSuppressor.isAvailable()) {
                try {
                    NoiseSuppressor.create(record.audioSessionId)?.apply {
                        enabled = true
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                    null
                }
            } else {
                null
            }

            captureChannels = 1
            audioRecord = record
            startPcmCaptureThread(record, bufferSize, "MicrophoneAudioCaptureThread")
            return true
        } catch (e: Exception) {
            e.printStackTrace()
            _recorderState.value = _recorderState.value.copy(
                status = RecordingStatus.ERROR,
                errorMessage = "Gagal memulai mikrofon: ${e.message}"
            )
            return false
        }
    }

    private fun startPcmCaptureThread(record: AudioRecord, bufferSize: Int, threadName: String) {
        tempPcmFile = File(context.cacheDir, "temp_rec_${System.currentTimeMillis()}.pcm")
        record.startRecording()
        isCapturing = true
        isCapturePaused = false

        captureThread = Thread({
            val buffer = ByteArray(bufferSize)
            val out = FileOutputStream(tempPcmFile)
            try {
                while (isCapturing) {
                    if (isCapturePaused) {
                        Thread.sleep(50)
                        continue
                    }
                    val read = audioRecord?.read(buffer, 0, buffer.size) ?: 0
                    if (read > 0) {
                        // Write unmodified natural 16-bit PCM directly (no gain boost or limiter)
                        out.write(buffer, 0, read)
                        computePcmAmplitude(buffer, read)
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                try { out.close() } catch (_: Exception) {}
            }
        }, threadName).apply { start() }
    }

    private fun computePcmAmplitude(buffer: ByteArray, length: Int) {
        var sum = 0.0
        val numShorts = length / 2
        if (numShorts <= 0) return
        for (i in 0 until length - 1 step 2) {
            val sample = ((buffer[i + 1].toInt() shl 8) or (buffer[i].toInt() and 0xFF)).toShort()
            sum += (sample * sample).toDouble()
        }
        val rms = sqrt(sum / numShorts)
        val normalized = (rms / 32768.0).toFloat().coerceIn(0f, 1f)
        _recorderState.value = _recorderState.value.copy(amplitude = normalized)
    }

    fun pauseRecording() {
        if (_recorderState.value.status != RecordingStatus.RECORDING) return
        accumulatedDurationMs += SystemClock.elapsedRealtime() - startTimeMs
        isCapturePaused = true
        _recorderState.value = _recorderState.value.copy(
            status = RecordingStatus.PAUSED,
            amplitude = 0f
        )
    }

    fun resumeRecording() {
        if (_recorderState.value.status != RecordingStatus.PAUSED) return
        startTimeMs = SystemClock.elapsedRealtime()
        isCapturePaused = false
        _recorderState.value = _recorderState.value.copy(
            status = RecordingStatus.RECORDING
        )
    }

    suspend fun stopRecording(): File? = withContext(Dispatchers.IO) {
        if (_recorderState.value.status == RecordingStatus.IDLE) return@withContext null

        timerJob?.cancel()
        timerJob = null

        val finalDurationMs = if (_recorderState.value.status == RecordingStatus.RECORDING) {
            accumulatedDurationMs + (SystemClock.elapsedRealtime() - startTimeMs)
        } else {
            accumulatedDurationMs
        }

        val targetFormat = _recorderState.value.format.uppercase()
        val channels = captureChannels

        if (isCapturing) {
            isCapturing = false
            try {
                captureThread?.join(500)
            } catch (_: Exception) {}
            releaseAudioResources()

            val pcm = tempPcmFile
            val target = targetOutputFile
            if (pcm != null && pcm.exists() && target != null) {
                var processedPcm: File? = null
                try {
                    val options = AudioEnhancementOptions(
                        boostVolumeAntiClip = AudioPreferences.isPostVolumeOptimizeEnabled(context),
                        reduceElectricalNoise = AudioPreferences.isPostNoiseReductionEnabled(context)
                    )
                    _recorderState.value = _recorderState.value.copy(
                        status = RecordingStatus.PROCESSING,
                        durationMs = finalDurationMs,
                        amplitude = 0f
                    )

                    val pcmForEncoding = if ((options.boostVolumeAntiClip || options.reduceElectricalNoise) && pcm.length() > 0L) {
                        File(context.cacheDir, "temp_proc_${System.currentTimeMillis()}.pcm").also { outPcm ->
                            processedPcm = outPcm
                            AudioPostProcessor.processPcm(
                                rawPcmFile = pcm,
                                targetPcmFile = outPcm,
                                sampleRate = SAMPLE_RATE,
                                channels = channels,
                                options = options
                            )
                        }
                    } else {
                        pcm
                    }

                    when (targetFormat) {
                        "WAV" -> AudioFormatHelper.writeWavHeader(pcmForEncoding, target, SAMPLE_RATE, channels, 16)
                        "M4A" -> AudioFormatHelper.encodePcmToM4a(pcmForEncoding, target, SAMPLE_RATE, channels)
                        else -> {
                            AudioFormatHelper.encodePcmToMp3(pcmForEncoding, target, SAMPLE_RATE, channels, MP3_BITRATE_KBPS)
                            AudioFormatHelper.attachMp3Metadata(target, target.nameWithoutExtension)
                        }
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                    if (target.exists()) target.delete()
                    _recorderState.value = _recorderState.value.copy(
                        status = RecordingStatus.ERROR,
                        errorMessage = "Gagal mengenkode audio ke $targetFormat: ${e.message}"
                    )
                } finally {
                    pcm.delete()
                    processedPcm?.let { if (it.exists()) it.delete() }
                    tempPcmFile = null
                }
            }
        } else {
            releaseAudioResources()
        }

        val completedFile = targetOutputFile?.takeIf { it.exists() && it.length() > 0L }
        if (_recorderState.value.status != RecordingStatus.ERROR) {
            _recorderState.value = _recorderState.value.copy(
                status = RecordingStatus.FINISHED,
                durationMs = finalDurationMs,
                amplitude = 0f
            )
        }

        completedFile
    }

    suspend fun cancelRecording() = withContext(Dispatchers.IO) {
        if (_recorderState.value.status == RecordingStatus.IDLE) return@withContext

        timerJob?.cancel()
        timerJob = null

        if (isCapturing) {
            isCapturing = false
            try {
                captureThread?.join(500)
            } catch (_: Exception) {}
        }
        releaseAudioResources()

        tempPcmFile?.let { if (it.exists()) it.delete() }
        targetOutputFile?.let { if (it.exists()) it.delete() }

        reset()
    }

    private fun releaseAudioResources() {
        try {
            noiseSuppressor?.release()
        } catch (_: Exception) {}
        noiseSuppressor = null

        try {
            audioRecord?.stop()
        } catch (_: Exception) {}
        try {
            audioRecord?.release()
        } catch (_: Exception) {}
        audioRecord = null
    }

    private fun startTimer() {
        timerJob?.cancel()
        timerJob = scope.launch {
            while (isActive) {
                if (_recorderState.value.status == RecordingStatus.RECORDING) {
                    val currentDur = accumulatedDurationMs + (SystemClock.elapsedRealtime() - startTimeMs)
                    _recorderState.value = _recorderState.value.copy(durationMs = currentDur)
                }
                delay(80)
            }
        }
    }

    fun reset() {
        _recorderState.value = RecorderState()
        targetOutputFile = null
        tempPcmFile = null
    }
}
