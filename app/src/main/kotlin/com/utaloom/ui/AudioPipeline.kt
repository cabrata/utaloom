package com.utaloom.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.utaloom.playback.AudioQualityInfo
import com.utaloom.playback.LoudnessLevel
import com.utaloom.playback.PlayedAudio
import com.utaloom.playback.audioCodec
import com.utaloom.playback.audioCodecLabel
import com.utaloom.playback.formatSampleRate

/** Source reports and selected-track metadata stay separate; libVLC exposes no OS mixer telemetry here. */
@Composable
fun AudioPipelineDialog(
    info: AudioQualityInfo?,
    onDismiss: () -> Unit,
    loading: Boolean = false,
    error: String? = null,
    outputName: String = "System default",
    speed: Float = 1f,
    pitch: Int = 0,
    equalizerEnabled: Boolean = false,
    normalization: LoudnessLevel? = null,
    onNormalize: ((Boolean) -> Unit)? = null,
    onReload: (() -> Unit)? = null,
    preferences: (@Composable () -> Unit)? = null,
    upgrading: Boolean = false,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(max = 560.dp),
        title = { Text(tr("Audio pipeline")) },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when {
                    error != null -> Text(tr(error), color = MaterialTheme.colorScheme.error)
                    loading -> Text(tr("Loading audio details…"))
                    info == null -> Text(tr("No audio loaded. Play a track to view its format."))
                }
                if (upgrading) Text(tr("Checking for a better matching stream. Current audio keeps playing."),
                    style = MaterialTheme.typography.bodySmall)
                if (info != null) {
                    Text(tr(info.label), style = MaterialTheme.typography.titleMedium)
                    PipelineValue("Source", info.source)
                    info.reportedQuality?.let { PipelineValue("Provider quality label", it) }
                    info.manifestMimeType?.let { PipelineValue("Manifest", it) }
                    if (info.reportedAtmos) Text(tr("The provider reports a Dolby Atmos mix. Spatial playback on this output is unverified."))
                }
                if (onNormalize != null) {
                    val adjustment = normalization?.adjustmentDb(info?.loudnessDb) ?: 0.0
                    val description = when {
                        normalization == null -> "Off · Original track level"
                        info?.loudnessDb == null -> "No loudness data · Original track level"
                        adjustment == 0.0 -> "0 dB · Original track level"
                        else -> "%.1f dB · Turn off for original level".format(java.util.Locale.ROOT, adjustment)
                    }
                    SettingsToggle("Volume normalization", description, normalization != null, onChange = onNormalize)
                }
                if (preferences != null) {
                    HorizontalDivider()
                    Text(tr("Streaming preferences"), style = MaterialTheme.typography.titleSmall)
                    preferences()
                    Text(tr(if (onReload != null) "Changes apply to the next track. Choose Reload track to use them now."
                        else "Changes apply to the next stream. Downloaded files keep their original format."),
                        style = MaterialTheme.typography.bodySmall)
                }
                if (info != null) {
                    HorizontalDivider()
                    Text(tr(if (info.source == "Downloaded file" && info.reported?.mimeType == "flac") "FLAC file header" else "Source-reported format"),
                        style = MaterialTheme.typography.titleSmall)
                    PipelineFormat(info.reported)
                    HorizontalDivider()
                    Text(tr("Selected track (libVLC)"), style = MaterialTheme.typography.titleSmall)
                    if (info.measured == null) {
                        Text(tr("Track metadata not available yet."))
                    } else {
                        PipelineFormat(info.measured)
                        if (info.reported?.channels != null && info.measured.channels != null && info.reported.channels != info.measured.channels) {
                            Text(tr("Channel counts differ between the source and VLC. The device channel layout is unknown."),
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Text(tr("Track metadata describes the encoded audio, not decoded PCM or the device signal."), style = MaterialTheme.typography.bodySmall)
                }
                HorizontalDivider()
                Text(tr("Configured processing"), style = MaterialTheme.typography.titleSmall)
                PipelineValue("Speed", "${speed}×")
                PipelineValue("Pitch", "$pitch semitones")
                PipelineValue("Equalizer", if (equalizerEnabled) "Enabled" else "Off")
                HorizontalDivider()
                Text(tr("Output"), style = MaterialTheme.typography.titleSmall)
                PipelineValue("Selected device", outputName)
                Text(tr("Output rate, PCM depth, system mixer, bit-perfect playback and Atmos rendering are not measured."), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("Close")) } },
        dismissButton = { if (onReload != null) TextButton({ onDismiss(); onReload() }) { Text(tr("Reload track")) } },
    )
}

@Composable
private fun PipelineFormat(audio: PlayedAudio?) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        PipelineValue("Codec", audioCodecLabel(audioCodec(audio?.mimeType)).ifBlank { "Unknown" })
        PipelineValue("Bit depth", audio?.bitDepth?.let { "$it-bit" } ?: "Unknown")
        PipelineValue("Sample rate", audio?.sampleRateHz?.let(::formatSampleRate) ?: "Unknown")
        PipelineValue("Bitrate", audio?.bitrateKbps?.let { "$it kbps" } ?: "Unknown")
        PipelineValue("Channels", audio?.channels?.toString() ?: "Unknown")
    }
}

@Composable
private fun PipelineValue(label: String, value: String) {
    Text(tr("$label: $value"), style = MaterialTheme.typography.bodyMedium)
}
