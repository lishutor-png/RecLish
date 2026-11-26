package com.example.audio

import android.content.Context

object AudioPreferences {
    private const val PREFS_NAME = "reclish_audio_prefs"
    private const val KEY_FORMAT = "selected_format"
    private const val KEY_SOURCE = "selected_source"
    private const val KEY_MIC_NOISE_SUPPRESSOR = "mic_noise_suppressor"
    private const val KEY_POST_VOLUME_OPTIMIZE = "post_volume_optimize"
    private const val KEY_POST_NOISE_REDUCTION = "post_noise_reduction"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getFormat(context: Context): String =
        prefs(context).getString(KEY_FORMAT, "MP3") ?: "MP3"

    fun setFormat(context: Context, format: String) {
        prefs(context).edit().putString(KEY_FORMAT, format).apply()
    }

    fun getSource(context: Context): AudioCaptureSource {
        val raw = prefs(context).getString(KEY_SOURCE, AudioCaptureSource.BROWSER_INTERNAL.name)
        return try {
            AudioCaptureSource.valueOf(raw ?: AudioCaptureSource.BROWSER_INTERNAL.name)
        } catch (_: Exception) {
            AudioCaptureSource.BROWSER_INTERNAL
        }
    }

    fun setSource(context: Context, source: AudioCaptureSource) {
        prefs(context).edit().putString(KEY_SOURCE, source.name).apply()
    }

    fun isMicNoiseSuppressorEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_MIC_NOISE_SUPPRESSOR, true)

    fun setMicNoiseSuppressorEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_MIC_NOISE_SUPPRESSOR, enabled).apply()
    }

    fun isPostVolumeOptimizeEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_POST_VOLUME_OPTIMIZE, true)

    fun setPostVolumeOptimizeEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_POST_VOLUME_OPTIMIZE, enabled).apply()
    }

    fun isPostNoiseReductionEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_POST_NOISE_REDUCTION, true)

    fun setPostNoiseReductionEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_POST_NOISE_REDUCTION, enabled).apply()
    }
}
