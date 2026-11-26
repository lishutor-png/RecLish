package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.audio.AudioCaptureSource
import com.example.audio.RecordingStatus
import com.example.ui.components.AudioWaveformVisualizer
import com.example.ui.theme.StudioDarkCard
import com.example.ui.theme.StudioDarkSurface
import com.example.ui.theme.StudioPrimary
import com.example.ui.theme.StudioRecordRed
import com.example.ui.theme.StudioSuccessGreen
import com.example.ui.theme.StudioTextMuted
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary
import com.example.ui.theme.StudioWarningAmber
import com.example.ui.viewmodel.MainViewModel
import java.util.Locale

@Composable
fun RecorderScreen(
    viewModel: MainViewModel,
    onRequestMediaProjection: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val recorderState by viewModel.recorderState.collectAsStateWithLifecycle()
    val selectedFormat by viewModel.selectedFormat.collectAsStateWithLifecycle()
    val selectedSource by viewModel.selectedSource.collectAsStateWithLifecycle()
    val isOverlayActive by viewModel.isOverlayActive.collectAsStateWithLifecycle()
    val isMediaProjectionReady by viewModel.isMediaProjectionReady.collectAsStateWithLifecycle()
    val micNoiseSuppressorEnabled by viewModel.micNoiseSuppressorEnabled.collectAsStateWithLifecycle()
    val postVolumeOptimizeEnabled by viewModel.postVolumeOptimizeEnabled.collectAsStateWithLifecycle()
    val postNoiseReductionEnabled by viewModel.postNoiseReductionEnabled.collectAsStateWithLifecycle()
    val hasOverlayPermission by viewModel.hasOverlayPermission.collectAsStateWithLifecycle()

    val overlayPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        if (viewModel.refreshOverlayPermission()) {
            if (!viewModel.isOverlayActive.value) {
                viewModel.toggleFloatingOverlay()
            } else {
                viewModel.showSnack("Izin floating bubble aktif!")
            }
        }
    }

    val openOverlaySettings: () -> Unit = {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}")
        )
        try {
            overlayPermissionLauncher.launch(intent)
        } catch (_: Exception) {
            viewModel.openOverlayPermissionSettings()
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshOverlayPermission()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. HEADER
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = CircleShape,
                        color = StudioRecordRed,
                        modifier = Modifier.size(10.dp)
                    ) {}
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "RecLish",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = StudioTextPrimary
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Perekam audio latar natural dengan floating bubble",
                    fontSize = 12.sp,
                    color = StudioTextSecondary
                )
            }

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (isOverlayActive) StudioSuccessGreen.copy(alpha = 0.16f) else StudioDarkSurface,
                border = BorderStroke(
                    1.dp,
                    if (isOverlayActive) StudioSuccessGreen.copy(alpha = 0.5f) else Color(0xFF26334D)
                )
            ) {
                Text(
                    text = if (isOverlayActive) "Bubble Aktif" else "Siaga",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isOverlayActive) StudioSuccessGreen else StudioPrimary,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }

        // 2. FLOATING BUBBLE CONTROLLER CARD
        Card(
            colors = CardDefaults.cardColors(containerColor = StudioDarkSurface),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.5.dp, StudioPrimary.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
                .testTag("card_floating_bubble_control")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = StudioPrimary.copy(alpha = 0.15f),
                        modifier = Modifier.size(44.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Default.Layers,
                                contentDescription = null,
                                tint = StudioPrimary,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Floating Bubble Perekam",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = StudioTextPrimary
                        )
                        Text(
                            text = "Muncul di atas aplikasi lain saat Anda memutar audio secara manual.",
                            fontSize = 11.5.sp,
                            color = StudioTextSecondary
                        )
                    }
                }

                // Permission readiness checklist
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(StudioDarkCard)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { if (!isMediaProjectionReady) onRequestMediaProjection() }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (isMediaProjectionReady) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                            contentDescription = null,
                            tint = if (isMediaProjectionReady) StudioSuccessGreen else StudioWarningAmber,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "1. Izin Audio Internal Sistem",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = StudioTextPrimary
                            )
                            Text(
                                text = if (isMediaProjectionReady) "Siap menangkap suara aplikasi lain" else "Ketuk untuk mengaktifkan izin audio sistem",
                                fontSize = 10.5.sp,
                                color = if (isMediaProjectionReady) StudioSuccessGreen else StudioWarningAmber
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (isMediaProjectionReady) StudioSuccessGreen.copy(alpha = 0.2f) else StudioWarningAmber.copy(alpha = 0.2f)
                        ) {
                            Text(
                                text = if (isMediaProjectionReady) "Siap" else "Aktifkan",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isMediaProjectionReady) StudioSuccessGreen else StudioWarningAmber,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                if (!viewModel.refreshOverlayPermission()) {
                                    openOverlaySettings()
                                } else {
                                    viewModel.toggleFloatingOverlay()
                                }
                            }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (hasOverlayPermission) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                            contentDescription = null,
                            tint = if (hasOverlayPermission) StudioSuccessGreen else StudioWarningAmber,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "2. Izin Tampil di Atas Aplikasi Lain",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = StudioTextPrimary
                            )
                            Text(
                                text = if (hasOverlayPermission) "Bubble dapat melayang di atas semua aplikasi" else "Ketuk untuk mengizinkan overlay di pengaturan HP",
                                fontSize = 10.5.sp,
                                color = if (hasOverlayPermission) StudioSuccessGreen else StudioWarningAmber
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (hasOverlayPermission) StudioSuccessGreen.copy(alpha = 0.2f) else StudioWarningAmber.copy(alpha = 0.2f)
                        ) {
                            Text(
                                text = if (hasOverlayPermission) "Siap" else "Izinkan",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (hasOverlayPermission) StudioSuccessGreen else StudioWarningAmber,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }

                // Primary Bubble Action Button (never launches any browser)
                Button(
                    onClick = {
                        if (!viewModel.refreshOverlayPermission()) {
                            openOverlaySettings()
                        } else {
                            viewModel.toggleFloatingOverlay()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isOverlayActive) Color(0xFF334155) else StudioPrimary
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("btn_toggle_floating_bubble")
                ) {
                    Icon(
                        imageVector = if (isOverlayActive) Icons.Default.Close else Icons.Default.Layers,
                        contentDescription = null,
                        tint = if (isOverlayActive) StudioTextPrimary else Color(0xFF0F172A),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = when {
                            !hasOverlayPermission -> "Izinkan Floating Bubble"
                            isOverlayActive -> "Tutup Floating Bubble"
                            else -> "Tampilkan Floating Bubble"
                        },
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isOverlayActive) StudioTextPrimary else Color(0xFF0F172A)
                    )
                }

                Text(
                    text = "Tips: Setelah bubble muncul, buka Chrome atau pemutar musik Anda secara manual, lalu tekan Mulai Rekam di bubble. Menutup bubble tidak menghentikan rekaman yang sedang berjalan.",
                    fontSize = 10.5.sp,
                    color = StudioTextSecondary,
                    lineHeight = 15.sp
                )
            }
        }

        // 3. DIRECT IN-APP RECORDING CONTROL & WAVEFORM CARD
        Card(
            colors = CardDefaults.cardColors(containerColor = StudioDarkSurface),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Color(0xFF26334D), RoundedCornerShape(16.dp))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Kontrol Rekaman Langsung",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = StudioTextPrimary
                    )

                    val totalSecs = recorderState.durationMs / 1000
                    val mins = totalSecs / 60
                    val secs = totalSecs % 60
                    val formattedTime = String.format(Locale.getDefault(), "%02d:%02d", mins, secs)

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xFF1E293B)
                    ) {
                        Text(
                            text = formattedTime,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            color = if (recorderState.status == RecordingStatus.RECORDING) StudioRecordRed else StudioTextPrimary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }

                AudioWaveformVisualizer(
                    amplitude = recorderState.amplitude,
                    isRecording = recorderState.status == RecordingStatus.RECORDING,
                    isPaused = recorderState.status == RecordingStatus.PAUSED,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (recorderState.status == RecordingStatus.PROCESSING) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = StudioPrimary.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, StudioPrimary.copy(alpha = 0.4f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("banner_processing_audio")
                        ) {
                            Row(
                                modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                CircularProgressIndicator(
                                    color = StudioPrimary,
                                    strokeWidth = 2.5.dp,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = "Mengolah volume & meredam noise listrik...",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = StudioPrimary
                                )
                            }
                        }
                    } else if (recorderState.status == RecordingStatus.IDLE) {
                        Button(
                            onClick = {
                                if (selectedSource == AudioCaptureSource.BROWSER_INTERNAL && !isMediaProjectionReady) {
                                    onRequestMediaProjection()
                                } else {
                                    viewModel.startRecording()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = StudioRecordRed),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("btn_start_record")
                        ) {
                            Icon(Icons.Default.FiberManualRecord, contentDescription = "Mulai Rekam", modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (selectedSource == AudioCaptureSource.BROWSER_INTERNAL) "Mulai Rekam Audio Internal" else "Mulai Rekam Mikrofon",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    } else {
                        Button(
                            onClick = {
                                if (recorderState.status == RecordingStatus.RECORDING) {
                                    viewModel.pauseRecording()
                                } else {
                                    viewModel.resumeRecording()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (recorderState.status == RecordingStatus.RECORDING) StudioWarningAmber else StudioSuccessGreen
                            ),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("btn_pause_resume")
                        ) {
                            Icon(
                                imageVector = if (recorderState.status == RecordingStatus.RECORDING) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (recorderState.status == RecordingStatus.RECORDING) "Jeda" else "Lanjut",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (recorderState.status == RecordingStatus.RECORDING) "Jeda" else "Lanjut",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Button(
                            onClick = { viewModel.stopRecording() },
                            colors = ButtonDefaults.buttonColors(containerColor = StudioRecordRed),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .weight(1.1f)
                                .height(48.dp)
                                .testTag("btn_stop_save")
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = "Simpan", modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Simpan", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }

                        OutlinedButton(
                            onClick = { viewModel.cancelRecording() },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFEF4444)),
                            border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.5f)),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier
                                .weight(0.9f)
                                .height(48.dp)
                                .testTag("btn_cancel_recording")
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Batal", modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(3.dp))
                            Text("Batal", fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // 4. AUDIO SOURCE & NATURAL AUDIO SETTINGS CARD
        Card(
            colors = CardDefaults.cardColors(containerColor = StudioDarkSurface),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Color(0xFF26334D), RoundedCornerShape(16.dp))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Sumber Audio",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = StudioTextPrimary
                )

                val isInternal = selectedSource == AudioCaptureSource.BROWSER_INTERNAL
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isInternal) StudioPrimary.copy(alpha = 0.12f) else StudioDarkCard,
                    border = BorderStroke(1.5.dp, if (isInternal) StudioPrimary else Color(0xFF334155)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            if (recorderState.status == RecordingStatus.IDLE) {
                                viewModel.setSource(AudioCaptureSource.BROWSER_INTERNAL)
                                if (!isMediaProjectionReady) onRequestMediaProjection()
                            }
                        }
                        .testTag("source_internal")
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = if (isInternal) StudioPrimary.copy(alpha = 0.2f) else Color(0xFF1E293B),
                            modifier = Modifier.size(36.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                    contentDescription = null,
                                    tint = if (isInternal) StudioPrimary else StudioTextMuted,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Audio Internal (Aplikasi Lain)",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isInternal) StudioPrimary else StudioTextPrimary
                            )
                            Text(
                                text = "Menangkap audio sistem 1:1 secara digital dan natural tanpa distorsi atau filter agresif.",
                                fontSize = 11.sp,
                                color = StudioTextSecondary
                            )
                        }
                    }
                }

                val isMic = selectedSource == AudioCaptureSource.MICROPHONE
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isMic) StudioWarningAmber.copy(alpha = 0.12f) else StudioDarkCard,
                    border = BorderStroke(1.5.dp, if (isMic) StudioWarningAmber else Color(0xFF334155)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            if (recorderState.status == RecordingStatus.IDLE) {
                                viewModel.setSource(AudioCaptureSource.MICROPHONE)
                            }
                        }
                        .testTag("source_mic")
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = if (isMic) StudioWarningAmber.copy(alpha = 0.2f) else Color(0xFF1E293B),
                            modifier = Modifier.size(36.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Mic,
                                    contentDescription = null,
                                    tint = if (isMic) StudioWarningAmber else StudioTextMuted,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Mikrofon HP",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isMic) StudioWarningAmber else StudioTextPrimary
                            )
                            Text(
                                text = "Merekam suara natural dari mikrofon perangkat tanpa penguatan berlebih.",
                                fontSize = 11.sp,
                                color = StudioTextSecondary
                            )
                        }
                    }
                }

                // Light Noise Suppressor control specifically for Microphone
                AnimatedVisibility(visible = isMic) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = StudioDarkCard,
                        border = BorderStroke(1.dp, Color(0xFF334155)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.GraphicEq,
                                contentDescription = null,
                                tint = StudioPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Peredam Noise Ringan (NoiseSuppressor)",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = StudioTextPrimary
                                )
                                Text(
                                    text = if (viewModel.isNoiseSuppressorAvailable) {
                                        "Mengurangi dengung latar ringan tanpa membuat suara robotik"
                                    } else {
                                        "NoiseSuppressor bawaan tidak tersedia di perangkat ini"
                                    },
                                    fontSize = 10.5.sp,
                                    color = StudioTextSecondary
                                )
                            }
                            Switch(
                                checked = micNoiseSuppressorEnabled && viewModel.isNoiseSuppressorAvailable,
                                enabled = viewModel.isNoiseSuppressorAvailable && recorderState.status == RecordingStatus.IDLE,
                                onCheckedChange = { viewModel.setMicNoiseSuppressorEnabled(it) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = StudioPrimary,
                                    checkedTrackColor = StudioPrimary.copy(alpha = 0.4f),
                                    uncheckedThumbColor = StudioTextMuted,
                                    uncheckedTrackColor = Color(0xFF1E293B)
                                ),
                                modifier = Modifier.testTag("switch_mic_noise_suppressor")
                            )
                        }
                    }
                }
            }
        }

        // 5. FORMAT SELECTOR (MP3, WAV, M4A)
        Card(
            colors = CardDefaults.cardColors(containerColor = StudioDarkSurface),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Color(0xFF26334D), RoundedCornerShape(16.dp))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Text(
                    text = "Format Audio (44.100 Hz)",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = StudioTextPrimary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "MP3 192 kbps, WAV PCM tanpa kompresi, atau M4A AAC:",
                    fontSize = 12.sp,
                    color = StudioTextSecondary
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        "MP3" to "192 kbps",
                        "WAV" to "Lossless",
                        "M4A" to "AAC"
                    ).forEach { (fmt, desc) ->
                        val isSelected = selectedFormat == fmt
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSelected) StudioPrimary.copy(alpha = 0.15f) else StudioDarkCard,
                            border = BorderStroke(
                                1.5.dp,
                                if (isSelected) StudioPrimary else Color(0xFF334155)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    if (recorderState.status == RecordingStatus.IDLE) {
                                        viewModel.setFormat(fmt)
                                    }
                                }
                                .testTag("chip_format_$fmt")
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = fmt,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isSelected) StudioPrimary else StudioTextPrimary
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = desc,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isSelected) StudioPrimary else StudioTextMuted
                                )
                            }
                        }
                    }
                }
            }
        }

        // 5.5. POST-RECORDING AUDIO ENHANCEMENT CARD (Anti-Clip Volume & Electrical Noise Reduction)
        Card(
            colors = CardDefaults.cardColors(containerColor = StudioDarkSurface),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Color(0xFF26334D), RoundedCornerShape(16.dp))
                .testTag("card_post_processing_settings")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.AutoFixHigh,
                        contentDescription = null,
                        tint = StudioPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Pengolahan Hasil Rekaman (Otomatis)",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = StudioTextPrimary
                    )
                }

                Text(
                    text = "Mengolah rekaman setelah berhenti agar suara lebih lantang tanpa pecah serta bersih dari dengung kebocoran listrik.",
                    fontSize = 11.5.sp,
                    color = StudioTextSecondary
                )

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = StudioDarkCard,
                    border = BorderStroke(1.dp, Color(0xFF334155)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = null,
                            tint = StudioSuccessGreen,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Naikkan Volume (Anti-Pecah)",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = StudioTextPrimary
                            )
                            Text(
                                text = "Normalisasi kenyaringan & limiter halus agar tidak clipping/distorsi",
                                fontSize = 10.5.sp,
                                color = StudioTextSecondary
                            )
                        }
                        Switch(
                            checked = postVolumeOptimizeEnabled,
                            enabled = recorderState.status == RecordingStatus.IDLE,
                            onCheckedChange = { viewModel.setPostVolumeOptimizeEnabled(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = StudioSuccessGreen,
                                checkedTrackColor = StudioSuccessGreen.copy(alpha = 0.4f),
                                uncheckedThumbColor = StudioTextMuted,
                                uncheckedTrackColor = Color(0xFF1E293B)
                            ),
                            modifier = Modifier.testTag("switch_post_volume_optimize")
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = StudioDarkCard,
                    border = BorderStroke(1.dp, Color(0xFF334155)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.GraphicEq,
                            contentDescription = null,
                            tint = StudioPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Noise Reduction & Anti Kebocoran Listrik",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = StudioTextPrimary
                            )
                            Text(
                                text = "Meredam dengung listrik 50/60 Hz & desis di sela-sela jeda rekaman",
                                fontSize = 10.5.sp,
                                color = StudioTextSecondary
                            )
                        }
                        Switch(
                            checked = postNoiseReductionEnabled,
                            enabled = recorderState.status == RecordingStatus.IDLE,
                            onCheckedChange = { viewModel.setPostNoiseReductionEnabled(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = StudioPrimary,
                                checkedTrackColor = StudioPrimary.copy(alpha = 0.4f),
                                uncheckedThumbColor = StudioTextMuted,
                                uncheckedTrackColor = Color(0xFF1E293B)
                            ),
                            modifier = Modifier.testTag("switch_post_noise_reduction")
                        )
                    }
                }
            }
        }

        // 6. STORAGE LOCATION BANNER
        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFF131D31)),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Folder, contentDescription = null, tint = StudioPrimary, modifier = Modifier.size(28.dp))
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Lokasi Penyimpanan",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = StudioTextPrimary
                    )
                    Text(
                        text = "Penyimpanan Internal / Music / BrowserRecordings",
                        fontSize = 11.sp,
                        color = StudioTextSecondary
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
    }
}
