package com.example

import com.example.audio.AudioEnhancementOptions
import com.example.audio.AudioFormatHelper
import com.example.audio.AudioPostProcessor
import com.example.audio.AudioRecordManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class ExampleUnitTest {

  private fun createStereoSinePcm(file: File, sampleRate: Int = 44100, durationSeconds: Double = 0.5) {
    val totalFrames = (sampleRate * durationSeconds).toInt()
    val bytes = ByteArray(totalFrames * 4)
    for (i in 0 until totalFrames) {
      val sample = (sin(2.0 * PI * 440.0 * i / sampleRate) * 16000.0).toInt().toShort()
      val lo = (sample.toInt() and 0xFF).toByte()
      val hi = ((sample.toInt() shr 8) and 0xFF).toByte()
      val offset = i * 4
      bytes[offset] = lo
      bytes[offset + 1] = hi
      bytes[offset + 2] = lo
      bytes[offset + 3] = hi
    }
    FileOutputStream(file).use { it.write(bytes) }
  }

  private fun createMonoSinePcm(file: File, sampleRate: Int = 44100, durationSeconds: Double = 0.5) {
    val totalFrames = (sampleRate * durationSeconds).toInt()
    val bytes = ByteArray(totalFrames * 2)
    for (i in 0 until totalFrames) {
      val sample = (sin(2.0 * PI * 300.0 * i / sampleRate) * 10000.0).toInt().toShort()
      bytes[i * 2] = (sample.toInt() and 0xFF).toByte()
      bytes[i * 2 + 1] = ((sample.toInt() shr 8) and 0xFF).toByte()
    }
    FileOutputStream(file).use { it.write(bytes) }
  }

  @Test
  fun encodePcmToMp3_internalStereo_producesValidMpegFrames_notWav() {
    val tempDir = Files.createTempDirectory("mp3_internal_test").toFile()
    try {
      val pcmFile = File(tempDir, "internal.pcm")
      val mp3File = File(tempDir, "internal.mp3")
      createStereoSinePcm(pcmFile, sampleRate = AudioRecordManager.SAMPLE_RATE, durationSeconds = 0.5)

      AudioFormatHelper.encodePcmToMp3(
        pcmFile,
        mp3File,
        sampleRate = AudioRecordManager.SAMPLE_RATE,
        channels = 2,
        bitrateKbps = AudioRecordManager.MP3_BITRATE_KBPS
      )
      AudioFormatHelper.attachMp3Metadata(mp3File, "InternalTest")

      assertTrue("MP3 file must exist and be non-empty", mp3File.exists() && mp3File.length() > 1000L)
      assertTrue("MP3 must be significantly smaller than raw PCM", mp3File.length() < pcmFile.length() / 4)

      val data = mp3File.readBytes()
      val headerText = String(data.copyOfRange(0, 4), Charsets.US_ASCII)
      assertFalse("MP3 file must NOT have RIFF WAV header", headerText == "RIFF")

      assertEquals("First byte must be MPEG frame sync 0xFF", 0xFF, data[0].toInt() and 0xFF)
      assertEquals("Second byte must have MPEG sync bits 0xE0", 0xE0, data[1].toInt() and 0xE0)

      val id3TagHeader = String(data.copyOfRange(data.size - 128, data.size - 125), Charsets.US_ASCII)
      assertEquals("TAG", id3TagHeader)
    } finally {
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun encodePcmToMp3_microphoneMono_producesValidMpegFrames() {
    val tempDir = Files.createTempDirectory("mp3_mic_test").toFile()
    try {
      val pcmFile = File(tempDir, "mic.pcm")
      val mp3File = File(tempDir, "mic.mp3")
      createMonoSinePcm(pcmFile, sampleRate = AudioRecordManager.SAMPLE_RATE, durationSeconds = 0.5)

      AudioFormatHelper.encodePcmToMp3(
        pcmFile,
        mp3File,
        sampleRate = AudioRecordManager.SAMPLE_RATE,
        channels = 1,
        bitrateKbps = AudioRecordManager.MP3_BITRATE_KBPS
      )
      AudioFormatHelper.attachMp3Metadata(mp3File, "MicTest")

      assertTrue("Mono MP3 must exist and be non-empty", mp3File.exists() && mp3File.length() > 1000L)
      val data = mp3File.readBytes()
      assertEquals(0xFF, data[0].toInt() and 0xFF)
      assertEquals(0xE0, data[1].toInt() and 0xE0)
      assertEquals("TAG", String(data.copyOfRange(data.size - 128, data.size - 125), Charsets.US_ASCII))
    } finally {
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun writeWavHeader_and_extractWavPcm_roundTrip() {
    val tempDir = Files.createTempDirectory("wavtest").toFile()
    try {
      val pcmFile = File(tempDir, "test.pcm")
      val wavFile = File(tempDir, "test.wav")
      val extractedPcm = File(tempDir, "extracted.pcm")
      createStereoSinePcm(pcmFile, sampleRate = 44100, durationSeconds = 0.25)

      AudioFormatHelper.writeWavHeader(pcmFile, wavFile, sampleRate = 44100, channels = 2, bitsPerSample = 16)

      assertEquals(pcmFile.length() + 44L, wavFile.length())
      val header = wavFile.inputStream().use { inp ->
        ByteArray(12).also { inp.read(it) }
      }
      assertEquals("RIFF", String(header.copyOfRange(0, 4), Charsets.US_ASCII))
      assertEquals("WAVE", String(header.copyOfRange(8, 12), Charsets.US_ASCII))

      val (rate, ch) = AudioFormatHelper.extractWavPcm(wavFile, extractedPcm)
      assertEquals(44100, rate)
      assertEquals(2, ch)
      assertEquals(pcmFile.length(), extractedPcm.length())
    } finally {
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun postProcessor_boostsQuietAudioWithLoudPeak_withoutClipping() {
    val tempDir = Files.createTempDirectory("dsp_boost_test").toFile()
    try {
      val rawPcm = File(tempDir, "raw.pcm")
      val outPcm = File(tempDir, "out.pcm")
      val sampleRate = 44100
      val totalFrames = sampleRate // 1 second mono
      val bytes = ByteArray(totalFrames * 2)

      // Mostly quiet 440 Hz speech-like signal (amplitude ~1800) with a loud transient peak (amplitude 26000)
      for (i in 0 until totalFrames) {
        val amp = if (i in (sampleRate / 2)..(sampleRate / 2 + 1200)) 26000.0 else 1800.0
        val sample = (sin(2.0 * PI * 440.0 * i / sampleRate) * amp).toInt().toShort()
        bytes[i * 2] = (sample.toInt() and 0xFF).toByte()
        bytes[i * 2 + 1] = ((sample.toInt() shr 8) and 0xFF).toByte()
      }
      rawPcm.writeBytes(bytes)

      val stats = AudioPostProcessor.processPcm(
        rawPcmFile = rawPcm,
        targetPcmFile = outPcm,
        sampleRate = sampleRate,
        channels = 1,
        options = AudioEnhancementOptions(boostVolumeAntiClip = true, reduceElectricalNoise = false)
      )

      assertTrue("Makeup gain should lift quiet audio (>2x)", stats.appliedMakeupGain > 2.0f)
      assertTrue("Overall output RMS should increase", stats.outputActiveRms > stats.inputActiveRms * 1.25f)
      assertTrue("Output peak must stay safely below clipping ceiling (<= 0.95)", stats.outputPeak <= 0.95f)

      // Verify quiet body (first 0.4s) was lifted > 2.0x cleanly
      val outBytes = outPcm.readBytes()
      val checkFrames = (sampleRate * 0.4).toInt()
      var rawQuietSq = 0.0
      var outQuietSq = 0.0
      for (i in 0 until checkFrames) {
        val rawS = (((bytes[i * 2 + 1].toInt()) shl 8) or (bytes[i * 2].toInt() and 0xFF)).toShort().toDouble()
        val outS = (((outBytes[i * 2 + 1].toInt()) shl 8) or (outBytes[i * 2].toInt() and 0xFF)).toShort().toDouble()
        rawQuietSq += rawS * rawS
        outQuietSq += outS * outS
      }
      val rawQuietRms = sqrt(rawQuietSq / checkFrames)
      val outQuietRms = sqrt(outQuietSq / checkFrames)
      assertTrue("Quiet speech section must be >2x louder", outQuietRms > rawQuietRms * 2.0)
    } finally {
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun postProcessor_reduces50HzElectricalLeakageHumInQuietGaps() {
    val tempDir = Files.createTempDirectory("dsp_hum_test").toFile()
    try {
      val rawPcm = File(tempDir, "hum_raw.pcm")
      val outPcm = File(tempDir, "hum_out.pcm")
      val sampleRate = 44100
      val totalFrames = (sampleRate * 1.2).toInt()
      val bytes = ByteArray(totalFrames * 2)

      // First 0.4s: active 440Hz tone + 50Hz hum; remaining 0.8s: quiet gap containing 50Hz + 100Hz electrical hum
      for (i in 0 until totalFrames) {
        val hum = sin(2.0 * PI * 50.0 * i / sampleRate) * 900.0 +
            sin(2.0 * PI * 100.0 * i / sampleRate) * 350.0
        val voice = if (i < (sampleRate * 0.4).toInt()) {
          sin(2.0 * PI * 440.0 * i / sampleRate) * 7000.0
        } else {
          0.0
        }
        val sample = (voice + hum).toInt().coerceIn(-32767, 32767).toShort()
        bytes[i * 2] = (sample.toInt() and 0xFF).toByte()
        bytes[i * 2 + 1] = ((sample.toInt() shr 8) and 0xFF).toByte()
      }
      rawPcm.writeBytes(bytes)

      AudioPostProcessor.processPcm(
        rawPcmFile = rawPcm,
        targetPcmFile = outPcm,
        sampleRate = sampleRate,
        channels = 1,
        options = AudioEnhancementOptions(boostVolumeAntiClip = false, reduceElectricalNoise = true)
      )

      val outBytes = outPcm.readBytes()
      // Measure RMS of the tail gap (0.8s .. 1.15s) after filter & expander settle
      val startIdx = (sampleRate * 0.8).toInt()
      val endIdx = (sampleRate * 1.15).toInt()
      var rawGapSq = 0.0
      var outGapSq = 0.0
      for (i in startIdx until endIdx) {
        val rawS = (((bytes[i * 2 + 1].toInt()) shl 8) or (bytes[i * 2].toInt() and 0xFF)).toShort().toDouble()
        val outS = (((outBytes[i * 2 + 1].toInt()) shl 8) or (outBytes[i * 2].toInt() and 0xFF)).toShort().toDouble()
        rawGapSq += rawS * rawS
        outGapSq += outS * outS
      }
      val rawGapRms = sqrt(rawGapSq / (endIdx - startIdx))
      val outGapRms = sqrt(outGapSq / (endIdx - startIdx))

      assertTrue("Electrical hum in pause must be dramatically reduced (>10x lower)", outGapRms < rawGapRms * 0.1)
    } finally {
      tempDir.deleteRecursively()
    }
  }
}
