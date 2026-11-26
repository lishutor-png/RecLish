package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.audio.AudioCaptureSource
import com.example.audio.AudioPreferences
import com.example.audio.AudioRecordManager
import com.example.audio.RecordingStatus
import com.example.data.RecordingRepository
import com.example.ui.viewmodel.MainViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("RecLish", appName)
  }

  @Test
  fun `recording file extension and mime type match format`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val repo = RecordingRepository(context)

    assertEquals("audio/mpeg", repo.mimeTypeForFormat("MP3"))
    assertEquals("audio/wav", repo.mimeTypeForFormat("WAV"))
    assertEquals("audio/mp4", repo.mimeTypeForFormat("M4A"))

    assertEquals("mp3", repo.createNewRecordingFile("MP3").extension)
    assertEquals("wav", repo.createNewRecordingFile("WAV").extension)
    assertEquals("m4a", repo.createNewRecordingFile("M4A").extension)
  }

  @Test
  fun `audio preferences default to MP3 internal source and mic noise suppressor enabled`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    assertEquals("MP3", AudioPreferences.getFormat(context))
    assertEquals(AudioCaptureSource.BROWSER_INTERNAL, AudioPreferences.getSource(context))
    assertTrue(AudioPreferences.isMicNoiseSuppressorEnabled(context))

    AudioPreferences.setMicNoiseSuppressorEnabled(context, false)
    assertFalse(AudioPreferences.isMicNoiseSuppressorEnabled(context))
    AudioPreferences.setMicNoiseSuppressorEnabled(context, true)
    assertTrue(AudioPreferences.isMicNoiseSuppressorEnabled(context))
  }

  @Test
  fun `internal recording path requires MediaProjection and preserves 44100Hz 192kbps constants`() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    AudioRecordManager.mediaProjection = null
    val manager = AudioRecordManager(context)
    val dummyOut = File(context.cacheDir, "dummy_internal.mp3")

    val started = manager.startRecording(
      outputFile = dummyOut,
      format = "MP3",
      source = AudioCaptureSource.BROWSER_INTERNAL
    )

    assertFalse("Internal capture must not silently fall back to mic without MediaProjection", started)
    assertEquals(RecordingStatus.ERROR, manager.recorderState.value.status)
    assertEquals(44100, AudioRecordManager.SAMPLE_RATE)
    assertEquals(192, AudioRecordManager.MP3_BITRATE_KBPS)
  }

  @Test
  fun `overlay permission state refreshes reactively and enables floating bubble toggle`() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    ShadowSettings.setCanDrawOverlays(false)
    val viewModel = MainViewModel(app)

    assertFalse(viewModel.hasOverlayPermission.value)
    assertFalse(viewModel.toggleFloatingOverlay())

    ShadowSettings.setCanDrawOverlays(true)
    assertTrue(viewModel.refreshOverlayPermission())
    assertTrue(viewModel.hasOverlayPermission.value)
    assertTrue(viewModel.toggleFloatingOverlay())
    assertTrue(viewModel.isOverlayActive.value)
  }

  @Test
  fun `post processing preferences default enabled and update ViewModel state`() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    assertTrue(AudioPreferences.isPostVolumeOptimizeEnabled(app))
    assertTrue(AudioPreferences.isPostNoiseReductionEnabled(app))

    val viewModel = MainViewModel(app)
    assertTrue(viewModel.postVolumeOptimizeEnabled.value)
    assertTrue(viewModel.postNoiseReductionEnabled.value)

    viewModel.setPostVolumeOptimizeEnabled(false)
    viewModel.setPostNoiseReductionEnabled(false)
    assertFalse(AudioPreferences.isPostVolumeOptimizeEnabled(app))
    assertFalse(AudioPreferences.isPostNoiseReductionEnabled(app))
    assertFalse(viewModel.postVolumeOptimizeEnabled.value)
    assertFalse(viewModel.postNoiseReductionEnabled.value)

    viewModel.setPostVolumeOptimizeEnabled(true)
    viewModel.setPostNoiseReductionEnabled(true)
  }
}
