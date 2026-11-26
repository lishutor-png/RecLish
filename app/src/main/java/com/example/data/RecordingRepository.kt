package com.example.data

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.example.audio.AudioEnhancementOptions
import com.example.audio.AudioFormatHelper
import com.example.audio.AudioPostProcessor
import com.example.audio.AudioRecordManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RecordingRepository(private val context: Context) {
    private val db = AppDatabase.getInstance(context)
    private val dao = db.recordingDao()

    val allRecordings: Flow<List<RecordingEntity>> = dao.getAllRecordings()

    fun searchRecordings(query: String): Flow<List<RecordingEntity>> = dao.searchRecordings(query)

    suspend fun getRecordingById(id: Long): RecordingEntity? = dao.getRecordingById(id)

    /**
     * Resolves the target directory on device storage for recordings.
     * Uses public Music/BrowserRecordings or standard external files dir.
     */
    fun getRecordingsDirectory(): File {
        val publicMusic = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
        val appFolder = File(publicMusic, "BrowserRecordings")
        if (!appFolder.exists()) {
            appFolder.mkdirs()
        }
        if (appFolder.canWrite()) {
            return appFolder
        }
        // Fallback to external files directory
        val extFiles = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir
        val fallback = File(extFiles, "BrowserRecordings")
        if (!fallback.exists()) {
            fallback.mkdirs()
        }
        return fallback
    }

    fun mimeTypeForFormat(format: String): String = when (format.uppercase()) {
        "WAV" -> "audio/wav"
        "M4A" -> "audio/mp4"
        else -> "audio/mpeg"
    }

    /**
     * Creates a new destination file for an upcoming recording.
     */
    fun createNewRecordingFile(format: String): File {
        val dir = getRecordingsDirectory()
        val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val extension = when (format.uppercase()) {
            "WAV" -> "wav"
            "M4A" -> "m4a"
            else -> "mp3"
        }
        return File(dir, "BrowserRec_$timeStamp.$extension")
    }

    /**
     * Registers a completed recording file to MediaStore so it appears in device's phone memory / music apps,
     * and persists the record into the Room database.
     */
    suspend fun saveCompletedRecording(
        file: File,
        title: String,
        durationMs: Long,
        format: String,
        audioSource: String
    ): RecordingEntity = withContext(Dispatchers.IO) {
        val sizeBytes = if (file.exists()) file.length() else 0L
        var contentUriString: String? = null

        // Add to Android MediaStore for system-wide accessibility in phone memory
        try {
            val contentValues = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, file.name)
                put(MediaStore.Audio.Media.TITLE, title)
                put(MediaStore.Audio.Media.DURATION, durationMs)
                put(MediaStore.Audio.Media.SIZE, sizeBytes)
                put(MediaStore.Audio.Media.MIME_TYPE, mimeTypeForFormat(format))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/BrowserRecordings")
                    put(MediaStore.Audio.Media.IS_PENDING, 0)
                }
            }
            val uri = context.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, contentValues)
            contentUriString = uri?.toString()
        } catch (e: Exception) {
            e.printStackTrace()
        }

        val entity = RecordingEntity(
            title = title,
            fileName = file.name,
            filePath = file.absolutePath,
            contentUri = contentUriString,
            durationMs = durationMs,
            fileSizeBytes = sizeBytes,
            format = format.uppercase(),
            audioSource = audioSource,
            createdAt = System.currentTimeMillis()
        )

        val id = dao.insert(entity)
        entity.copy(id = id)
    }

    suspend fun renameRecording(recording: RecordingEntity, newTitle: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val oldFile = File(recording.filePath)
            val ext = oldFile.extension
            val sanitized = newTitle.replace(Regex("[^a-zA-Z0-9._ -]"), "_").trim()
            val newFileName = if (sanitized.endsWith(".$ext", ignoreCase = true)) sanitized else "$sanitized.$ext"
            val newFile = File(oldFile.parentFile, newFileName)

            if (oldFile.exists() && oldFile.renameTo(newFile)) {
                dao.rename(
                    id = recording.id,
                    newTitle = newTitle,
                    newFileName = newFileName,
                    newPath = newFile.absolutePath
                )
                // Update media store if possible
                recording.contentUri?.let { uriStr ->
                    try {
                        val uri = Uri.parse(uriStr)
                        val cv = ContentValues().apply {
                            put(MediaStore.Audio.Media.TITLE, newTitle)
                            put(MediaStore.Audio.Media.DISPLAY_NAME, newFileName)
                        }
                        context.contentResolver.update(uri, cv, null, null)
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
                true
            } else {
                // If rename failed, still update title in DB
                dao.rename(
                    id = recording.id,
                    newTitle = newTitle,
                    newFileName = recording.fileName,
                    newPath = recording.filePath
                )
                true
            }
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    suspend fun deleteRecording(recording: RecordingEntity): Boolean = withContext(Dispatchers.IO) {
        try {
            val file = File(recording.filePath)
            if (file.exists()) {
                file.delete()
            }
            recording.contentUri?.let { uriStr ->
                try {
                    context.contentResolver.delete(Uri.parse(uriStr), null, null)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
            dao.deleteById(recording.id)
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    suspend fun toggleFavorite(recording: RecordingEntity) {
        dao.toggleFavorite(recording.id, !recording.isFavorite)
    }

    fun getShareIntent(recording: RecordingEntity): Intent? {
        val file = File(recording.filePath)
        if (!file.exists()) return null

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = mimeTypeForFormat(recording.format)
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, recording.title)
            putExtra(Intent.EXTRA_TEXT, "Rekaman audio: ${recording.title}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    suspend fun exportToDownloads(recording: RecordingEntity): Uri? = withContext(Dispatchers.IO) {
        try {
            val srcFile = File(recording.filePath)
            if (!srcFile.exists()) return@withContext null

            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, srcFile.name)
                put(MediaStore.Downloads.MIME_TYPE, mimeTypeForFormat(recording.format))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext null

            context.contentResolver.openOutputStream(uri)?.use { out ->
                FileInputStream(srcFile).use { input ->
                    input.copyTo(out)
                }
            }
            uri
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    /**
     * Decodes an existing recording (MP3, M4A, or WAV) to PCM, applies volume optimization
     * (anti-clipping) and/or electrical noise reduction, and encodes back to its format.
     */
    suspend fun reprocessRecording(
        recording: RecordingEntity,
        options: AudioEnhancementOptions,
        overwriteOriginal: Boolean = false
    ): RecordingEntity? = withContext(Dispatchers.IO) {
        val sourceFile = File(recording.filePath)
        if (!sourceFile.exists() || (!options.boostVolumeAntiClip && !options.reduceElectricalNoise)) {
            return@withContext null
        }

        val timestamp = System.currentTimeMillis()
        val tempRawPcm = File(context.cacheDir, "reproc_raw_$timestamp.pcm")
        val tempProcPcm = File(context.cacheDir, "reproc_out_$timestamp.pcm")
        val formatUpper = recording.format.uppercase()
        val stagingFile = if (overwriteOriginal) {
            File(context.cacheDir, "reproc_enc_$timestamp.${sourceFile.extension.ifBlank { "mp3" }}")
        } else {
            createNewRecordingFile(formatUpper)
        }

        try {
            val (sampleRate, channels) = if (formatUpper == "WAV") {
                AudioFormatHelper.extractWavPcm(sourceFile, tempRawPcm)
            } else {
                AudioFormatHelper.decodeAudioToPcm(sourceFile, tempRawPcm)
            }

            if (!tempRawPcm.exists() || tempRawPcm.length() == 0L) {
                return@withContext null
            }

            AudioPostProcessor.processPcm(
                rawPcmFile = tempRawPcm,
                targetPcmFile = tempProcPcm,
                sampleRate = sampleRate,
                channels = channels,
                options = options
            )

            val outputTitle = if (overwriteOriginal) {
                recording.title
            } else if (recording.title.endsWith("(Diolah)")) {
                recording.title
            } else {
                "${recording.title} (Diolah)"
            }

            when (formatUpper) {
                "WAV" -> AudioFormatHelper.writeWavHeader(tempProcPcm, stagingFile, sampleRate, channels, 16)
                "M4A" -> AudioFormatHelper.encodePcmToM4a(tempProcPcm, stagingFile, sampleRate, channels)
                else -> {
                    AudioFormatHelper.encodePcmToMp3(
                        tempProcPcm,
                        stagingFile,
                        sampleRate,
                        channels,
                        AudioRecordManager.MP3_BITRATE_KBPS
                    )
                    AudioFormatHelper.attachMp3Metadata(stagingFile, outputTitle)
                }
            }

            if (!stagingFile.exists() || stagingFile.length() == 0L) {
                return@withContext null
            }

            if (overwriteOriginal) {
                FileInputStream(stagingFile).use { inp ->
                    FileOutputStream(sourceFile).use { out ->
                        inp.copyTo(out)
                    }
                }
                val newSize = sourceFile.length()
                val updated = recording.copy(fileSizeBytes = newSize)
                dao.update(updated)
                recording.contentUri?.let { uriStr ->
                    try {
                        val cv = ContentValues().apply {
                            put(MediaStore.Audio.Media.SIZE, newSize)
                        }
                        context.contentResolver.update(Uri.parse(uriStr), cv, null, null)
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
                updated
            } else {
                saveCompletedRecording(
                    file = stagingFile,
                    title = outputTitle,
                    durationMs = recording.durationMs,
                    format = formatUpper,
                    audioSource = recording.audioSource
                )
            }
        } catch (e: Exception) {
            e.printStackTrace()
            if (!overwriteOriginal && stagingFile.exists()) {
                stagingFile.delete()
            }
            null
        } finally {
            if (tempRawPcm.exists()) tempRawPcm.delete()
            if (tempProcPcm.exists()) tempProcPcm.delete()
            if (overwriteOriginal && stagingFile.exists()) stagingFile.delete()
        }
    }
}
