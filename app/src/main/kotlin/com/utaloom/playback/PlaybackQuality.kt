package com.utaloom.playback

import com.metrolist.innertubex.extraction.AudioQuality
import com.utaloom.data.Settings
import kotlin.math.pow

/** Add-on choices are requests. YouTube always receives a quality supported by the extractor. */
enum class StreamQuality(val label: String, val youtube: AudioQuality) {
    AUTO("Automatic", AudioQuality.AUTO),
    HI_RES("Hi-Res lossless", AudioQuality.HIGH),
    LOSSLESS("Lossless", AudioQuality.HIGH),
    HIGH("High (YouTube)", AudioQuality.HIGH),
    LOW("Low (YouTube)", AudioQuality.LOW);

    val compareSources get() = this == HI_RES || this == LOSSLESS
    val allowsAddons get() = this == AUTO || compareSources
}

enum class LoudnessLevel(val label: String, val targetLufs: Int) {
    QUIET("Quiet", -19),
    BALANCED("Balanced", -14),
    LOUD("Loud", -11),
    AGGRESSIVE("Loudest", -7);

    // The same reference as Utaloom Android. Desktop only attenuates, including during a crossfade.
    fun adjustmentDb(loudnessDb: Double?): Double {
        if (loudnessDb == null || !loudnessDb.isFinite()) return 0.0
        val measuredLufs = loudnessDb + AGGRESSIVE.targetLufs
        return (targetLufs - measuredLufs).coerceAtMost(0.0)
    }

    fun gain(loudnessDb: Double?): Double = 10.0.pow(adjustmentDb(loudnessDb) / 20.0)
}

/** YouTube's perceptual value is absolute LUFS; its legacy value is relative to the Android reference. */
internal fun youtubeLoudnessDb(loudnessDb: Double?, perceptualLoudnessDb: Double?): Double? =
    perceptualLoudnessDb?.takeIf { it.isFinite() }?.minus(LoudnessLevel.AGGRESSIVE.targetLufs)
        ?: loudnessDb?.takeIf { it.isFinite() }

/** Gain is a live playback control. Changing it must not discard a preloaded track. */
internal val Settings.normalizationLevel: LoudnessLevel?
    get() = if (normalizeVolume) LoudnessLevel.entries.find { it.name == loudnessLevel }
        ?: LoudnessLevel.AGGRESSIVE else null

/** Snapshot the settings that affect a resolved stream, including preloaded tracks. */
internal data class PlaybackQuality(
    val quality: StreamQuality,
    val addons: List<MusicAddon>,
    val atmos: Boolean,
) {
    constructor(settings: Settings) : this(
        StreamQuality.entries.find { it.name == settings.audioQuality } ?: StreamQuality.AUTO,
        settings.musicAddons,
        settings.preferDolbyAtmos,
    )
}
