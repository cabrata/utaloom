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
import com.utaloom.playback.PlayedAudio
import com.utaloom.playback.audioCodec
import com.utaloom.playback.audioCodecLabel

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
    normalizationEnabled: Boolean = false,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(max = 560.dp),
        title = { Text("Audio pipeline") },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when {
                    error != null -> Text(error, color = MaterialTheme.colorScheme.error)
                    loading -> Text("Loading audio details…")
                    info == null -> Text("No audio loaded. Play a track to view its format.")
                }
                if (info != null) {
                    Text(info.label, style = MaterialTheme.typography.titleMedium)
                    PipelineValue("Source", info.source)
                    info.reportedQuality?.let { PipelineValue("Provider quality label", it) }
                    info.manifestMimeType?.let { PipelineValue("Manifest", it) }
                    if (info.reportedAtmos) Text("Provider reports an Atmos mix. Spatial playback on this output is not verified.")
                    HorizontalDivider()
                    Text("Source-reported format", style = MaterialTheme.typography.titleSmall)
                    PipelineFormat(info.reported)
                    HorizontalDivider()
                    Text("Selected track (libVLC)", style = MaterialTheme.typography.titleSmall)
                    if (info.measured == null) {
                        Text("Track metadata not available yet.")
                    } else {
                        PipelineFormat(info.measured)
                    }
                    Text("Track metadata describes the encoded audio, not decoded PCM or the device signal.", style = MaterialTheme.typography.bodySmall)
                }
                HorizontalDivider()
                Text("Configured processing", style = MaterialTheme.typography.titleSmall)
                PipelineValue("Speed", "${speed}×")
                PipelineValue("Pitch", "$pitch semitones")
                PipelineValue("Equalizer", if (equalizerEnabled) "Enabled" else "Off")
                PipelineValue("Volume normalization", if (normalizationEnabled) "Enabled when source loudness is available" else "Off")
                HorizontalDivider()
                Text("Output", style = MaterialTheme.typography.titleSmall)
                PipelineValue("Selected device", outputName)
                Text("Output rate, PCM depth, system mixer, bit-perfect playback and Atmos rendering are not measured.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun PipelineFormat(audio: PlayedAudio?) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        PipelineValue("Codec", audioCodecLabel(audioCodec(audio?.mimeType)).ifBlank { "Unknown" })
        PipelineValue("Bit depth", audio?.bitDepth?.let { "$it-bit" } ?: "Unknown")
        PipelineValue("Sample rate", audio?.sampleRateHz?.let { "${(it / 1000.0).toString().removeSuffix(".0")} kHz" } ?: "Unknown")
        PipelineValue("Bitrate", audio?.bitrateKbps?.let { "$it kbps" } ?: "Unknown")
        PipelineValue("Channels", audio?.channels?.toString() ?: "Unknown")
    }
}

@Composable
private fun PipelineValue(label: String, value: String) {
    Text("$label: $value", style = MaterialTheme.typography.bodyMedium)
}
