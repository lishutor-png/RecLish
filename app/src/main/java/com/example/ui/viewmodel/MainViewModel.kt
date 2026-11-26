package com.example.ui.viewmodel

import android.app.Application
import android.content.Context
import android.content.Intent
import android.media.audiofx.NoiseSuppressor
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.audio.AudioCaptureSource
import com.example.audio.AudioEnhancementOptions
import com.example.audio.AudioPlayerManager
import com.example.audio.AudioPreferences
import com.example.audio.PlaybackState
import com.example.audio.RecorderState
import com.example.audio.RecordingStatus
import com.example.data.RecordingEntity
import com.example.data.RecordingRepository
import com.example.service.AudioRecorderService
import com.example.service.FloatingOverlayService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class AppScreen {
    RECORDER,
    RECORDINGS
}

enum class SortOption {
    DATE_DESC,
    DATE_ASC,
    TITLE_AZ,
    DURATION_DESC,
    SIZE_DESC
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val context: Context get() = getApplication()
    val repository = RecordingRepository(context)
    val playerManager = AudioPlayerManager(context)

    // Current navigation tab
    private val _currentScreen = MutableStateFlow(AppScreen.RECORDER)
    val currentScreen: StateFlow<AppScreen> = _currentScreen.asStateFlow()

    // Recorder configuration
    private val _selectedFormat = MutableStateFlow(AudioPreferences.getFormat(context)) // "MP3", "WAV", "M4A"
    val selectedFormat: StateFlow<String> = _selectedFormat.asStateFlow()

    private val _selectedSource = MutableStateFlow(AudioPreferences.getSource(context))
    val selectedSource: StateFlow<AudioCaptureSource> = _selectedSource.asStateFlow()

    val isNoiseSuppressorAvailable: Boolean = try {
        NoiseSuppressor.isAvailable()
    } catch (_: Exception) {
        false
    }

    private val _micNoiseSuppressorEnabled = MutableStateFlow(AudioPreferences.isMicNoiseSuppressorEnabled(context))
    val micNoiseSuppressorEnabled: StateFlow<Boolean> = _micNoiseSuppressorEnabled.asStateFlow()

    private val _postVolumeOptimizeEnabled = MutableStateFlow(AudioPreferences.isPostVolumeOptimizeEnabled(context))
    val postVolumeOptimizeEnabled: StateFlow<Boolean> = _postVolumeOptimizeEnabled.asStateFlow()

    private val _postNoiseReductionEnabled = MutableStateFlow(AudioPreferences.isPostNoiseReductionEnabled(context))
    val postNoiseReductionEnabled: StateFlow<Boolean> = _postNoiseReductionEnabled.asStateFlow()

    private val _processingRecordingId = MutableStateFlow<Long?>(null)
    val processingRecordingId: StateFlow<Long?> = _processingRecordingId.asStateFlow()

    // Recording status polling from service
    private val _recorderState = MutableStateFlow(RecorderState())
    val recorderState: StateFlow<RecorderState> = _recorderState.asStateFlow()

    // Search and sort for file manager
    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _sortOption = MutableStateFlow(SortOption.DATE_DESC)
    val sortOption: StateFlow<SortOption> = _sortOption.asStateFlow()

    // Overlay status & permission
    private val _isOverlayActive = MutableStateFlow(false)
    val isOverlayActive: StateFlow<Boolean> = _isOverlayActive.asStateFlow()

    private val _hasOverlayPermission = MutableStateFlow(Settings.canDrawOverlays(context))
    val hasOverlayPermission: StateFlow<Boolean> = _hasOverlayPermission.asStateFlow()

    // MediaProjection internal audio capture status
    private val _isMediaProjectionReady = MutableStateFlow(AudioRecorderService.isMediaProjectionReady)
    val isMediaProjectionReady: StateFlow<Boolean> = _isMediaProjectionReady.asStateFlow()

    private val _triggerMediaProjectionRequest = MutableStateFlow(0)
    val triggerMediaProjectionRequest: StateFlow<Int> = _triggerMediaProjectionRequest.asStateFlow()

    // Status snackbar message
    private val _snackMessage = MutableStateFlow<String?>(null)
    val snackMessage: StateFlow<String?> = _snackMessage.asStateFlow()

    // Playback state
    val playbackState: StateFlow<PlaybackState> = playerManager.playbackState

    // Recordings list from database
    val recordings: StateFlow<List<RecordingEntity>> = combine(
        repository.allRecordings,
        _searchQuery,
        _sortOption
    ) { all, query, sort ->
        val filtered = if (query.isBlank()) {
            all
        } else {
            all.filter {
                it.title.contains(query, ignoreCase = true) ||
                it.fileName.contains(query, ignoreCase = true)
            }
        }
        when (sort) {
            SortOption.DATE_DESC -> filtered.sortedByDescending { it.createdAt }
            SortOption.DATE_ASC -> filtered.sortedBy { it.createdAt }
            SortOption.TITLE_AZ -> filtered.sortedBy { it.title.lowercase() }
            SortOption.DURATION_DESC -> filtered.sortedByDescending { it.durationMs }
            SortOption.SIZE_DESC -> filtered.sortedByDescending { it.fileSizeBytes }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        // Poll recorder service state & overlay state
        viewModelScope.launch {
            while (isActive) {
                val service = AudioRecorderService.instance
                if (service != null) {
                    _recorderState.value = service.getRecorderState().value
                } else if (_recorderState.value.status != RecordingStatus.IDLE) {
                    _recorderState.value = RecorderState(status = RecordingStatus.IDLE)
                }
                _isOverlayActive.value = FloatingOverlayService.isOverlayRunning
                _isMediaProjectionReady.value = AudioRecorderService.isMediaProjectionReady
                _hasOverlayPermission.value = Settings.canDrawOverlays(context)
                delay(150)
            }
        }
    }

    fun setMediaProjectionData(resultCode: Int, data: Intent) {
        AudioRecorderService.mediaProjectionResultCode = resultCode
        AudioRecorderService.mediaProjectionResultData = data
        _isMediaProjectionReady.value = true
        showSnack("Izin audio internal aktif. Suara aplikasi lain siap direkam.")
    }

    fun requestMediaProjectionCapture() {
        _triggerMediaProjectionRequest.value += 1
    }

    fun onMediaProjectionRequested() {
        // acknowledged
    }

    fun setScreen(screen: AppScreen) {
        _currentScreen.value = screen
    }

    fun setFormat(format: String) {
        _selectedFormat.value = format
        AudioPreferences.setFormat(context, format)
    }

    fun setSource(source: AudioCaptureSource) {
        _selectedSource.value = source
        AudioPreferences.setSource(context, source)
    }

    fun setMicNoiseSuppressorEnabled(enabled: Boolean) {
        _micNoiseSuppressorEnabled.value = enabled
        AudioPreferences.setMicNoiseSuppressorEnabled(context, enabled)
    }

    fun setPostVolumeOptimizeEnabled(enabled: Boolean) {
        _postVolumeOptimizeEnabled.value = enabled
        AudioPreferences.setPostVolumeOptimizeEnabled(context, enabled)
    }

    fun setPostNoiseReductionEnabled(enabled: Boolean) {
        _postNoiseReductionEnabled.value = enabled
        AudioPreferences.setPostNoiseReductionEnabled(context, enabled)
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setSortOption(sort: SortOption) {
        _sortOption.value = sort
    }

    fun clearSnackMessage() {
        _snackMessage.value = null
    }

    fun showSnack(msg: String) {
        _snackMessage.value = msg
    }

    // --- Recording Actions ---

    fun startRecording(customTitle: String? = null) {
        val intent = Intent(context, AudioRecorderService::class.java).apply {
            action = AudioRecorderService.ACTION_START
            putExtra(AudioRecorderService.EXTRA_FORMAT, _selectedFormat.value)
            putExtra(AudioRecorderService.EXTRA_SOURCE, _selectedSource.value.name)
            if (!customTitle.isNullOrBlank()) {
                putExtra(AudioRecorderService.EXTRA_TITLE, customTitle)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }

    fun pauseRecording() {
        val intent = Intent(context, AudioRecorderService::class.java).apply {
            action = AudioRecorderService.ACTION_PAUSE
        }
        context.startService(intent)
    }

    fun resumeRecording() {
        val intent = Intent(context, AudioRecorderService::class.java).apply {
            action = AudioRecorderService.ACTION_RESUME
        }
        context.startService(intent)
    }

    fun stopRecording() {
        val intent = Intent(context, AudioRecorderService::class.java).apply {
            action = AudioRecorderService.ACTION_STOP
        }
        context.startService(intent)
        showSnack("Rekaman disimpan ke memori!")
    }

    fun cancelRecording() {
        val intent = Intent(context, AudioRecorderService::class.java).apply {
            action = AudioRecorderService.ACTION_CANCEL
        }
        context.startService(intent)
        showSnack("Rekaman dibatalkan (file dihapus)")
    }

    // --- Floating Overlay Controls ---

    fun refreshOverlayPermission(): Boolean {
        val granted = Settings.canDrawOverlays(context)
        _hasOverlayPermission.value = granted
        return granted
    }

    fun toggleFloatingOverlay(): Boolean {
        if (!refreshOverlayPermission()) {
            return false
        }
        if (_isOverlayActive.value) {
            val intent = Intent(context, FloatingOverlayService::class.java).apply {
                action = FloatingOverlayService.ACTION_HIDE
            }
            context.startService(intent)
            _isOverlayActive.value = false
            showSnack("Floating bubble ditutup")
        } else {
            val intent = Intent(context, FloatingOverlayService::class.java).apply {
                action = FloatingOverlayService.ACTION_SHOW
            }
            context.startService(intent)
            _isOverlayActive.value = true
            showSnack("Floating bubble aktif di atas aplikasi lain")
        }
        return true
    }

    fun openOverlayPermissionSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}")
        ).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        context.startActivity(intent)
    }

    // --- Player Actions ---

    fun playRecording(recording: RecordingEntity) {
        playerManager.playRecording(recording)
    }

    fun pausePlayback() {
        playerManager.pause()
    }

    fun resumePlayback() {
        playerManager.resume()
    }

    fun seekPlayback(fraction: Float) {
        val state = playerManager.playbackState.value
        val pos = (state.totalDurationMs * fraction).toLong()
        playerManager.seekTo(pos)
    }

    fun setPlaybackSpeed(speed: Float) {
        playerManager.setSpeed(speed)
    }

    fun stopPlayback() {
        playerManager.stop()
    }

    // --- File Management Actions ---

    fun renameRecording(recording: RecordingEntity, newTitle: String) {
        viewModelScope.launch {
            val success = repository.renameRecording(recording, newTitle)
            if (success) {
                showSnack("Nama file berhasil diubah!")
            } else {
                showSnack("Gagal mengubah nama file")
            }
        }
    }

    fun deleteRecording(recording: RecordingEntity) {
        viewModelScope.launch {
            if (playerManager.playbackState.value.currentRecording?.id == recording.id) {
                playerManager.stop()
            }
            val success = repository.deleteRecording(recording)
            if (success) {
                showSnack("File rekaman berhasil dihapus")
            } else {
                showSnack("Gagal menghapus file")
            }
        }
    }

    fun toggleFavorite(recording: RecordingEntity) {
        viewModelScope.launch {
            repository.toggleFavorite(recording)
        }
    }

    fun getShareIntent(recording: RecordingEntity): Intent? {
        return repository.getShareIntent(recording)
    }

    fun exportToDownloads(recording: RecordingEntity) {
        viewModelScope.launch {
            val uri = repository.exportToDownloads(recording)
            if (uri != null) {
                showSnack("Berhasil diekspor ke folder Download!")
            } else {
                showSnack("Gagal mengekspor file")
            }
        }
    }

    fun reprocessRecording(
        recording: RecordingEntity,
        options: AudioEnhancementOptions,
        overwriteOriginal: Boolean
    ) {
        if (_processingRecordingId.value != null) return
        viewModelScope.launch {
            _processingRecordingId.value = recording.id
            try {
                if (overwriteOriginal && playerManager.playbackState.value.currentRecording?.id == recording.id) {
                    playerManager.stop()
                }
                val result = repository.reprocessRecording(recording, options, overwriteOriginal)
                if (result != null) {
                    val modeText = if (overwriteOriginal) "diperbarui" else "disimpan sebagai '${result.title}'"
                    showSnack("Audio berhasil diolah dan $modeText!")
                } else {
                    showSnack("Gagal mengolah file audio")
                }
            } finally {
                _processingRecordingId.value = null
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        playerManager.release()
    }
}
