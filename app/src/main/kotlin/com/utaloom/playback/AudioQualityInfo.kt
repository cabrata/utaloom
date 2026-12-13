package com.utaloom.playback

/** Selected encoded track metadata from libVLC, not the decoded PCM or OS mixer format. */
data class PlayedAudio(
    val bitDepth: Int? = null,
    val sampleRateHz: Int? = null,
    val bitrateKbps: Int? = null,
    val mimeType: String? = null,
    val channels: Int? = null,
)

/** Quality tier reflects selected codec and measured track metadata, never provider marketing text alone. */
data class AudioQualityInfo(
    val tier: Tier,
    val codec: String,
    val source: String,
    val bitDepth: Int? = null,
    val sampleRateHz: Int? = null,
    val bitrateKbps: Int? = null,
    val reportedQuality: String? = null,
    val reported: PlayedAudio? = null,
    val measured: PlayedAudio? = null,
    val reportedAtmos: Boolean = false,
    val manifestMimeType: String? = null,
    val loudnessDb: Double? = null,
) {
    enum class Tier { UNKNOWN, DOLBY_ATMOS, HI_RES, LOSSLESS, HIGH_QUALITY, LOSSY }

    private val reportedTier: Boolean
        get() = audioCodec(measured?.mimeType) == null || when (tier) {
            Tier.DOLBY_ATMOS -> audioCodec(measured?.mimeType) != "eac3-joc"
            Tier.HI_RES -> (measured?.bitDepth ?: 0) <= 16 && (measured?.sampleRateHz ?: 0) <= 48_000
            Tier.HIGH_QUALITY -> (measured?.bitrateKbps ?: 0) < 256
            else -> false
        }

    /** Short enough for the seek bar. Reserve format claims for streams with codec evidence. */
    val badge: String
        get() {
            val text = when (tier) {
                Tier.HI_RES -> "Hi-Res"
                Tier.LOSSLESS -> "Lossless"
                Tier.DOLBY_ATMOS -> "Dolby Atmos"
                Tier.HIGH_QUALITY -> "High quality"
                Tier.LOSSY -> return label
                Tier.UNKNOWN -> return "Audio details"
            }
            if (reportedTier) return "$text · reported"
            return if (tier == Tier.HI_RES && sampleRateHz != null) "$text · ${formatSampleRate(sampleRateHz)}" else text
        }

    val label: String
        get() {
            val quality = when (tier) {
                Tier.UNKNOWN -> "Audio quality unknown"
                Tier.DOLBY_ATMOS -> "Dolby Atmos format"
                Tier.HI_RES -> "Hi-res lossless format"
                Tier.LOSSLESS -> "Lossless format"
                Tier.HIGH_QUALITY -> "High quality"
                Tier.LOSSY -> listOfNotNull(codec.takeIf { it.isNotBlank() }, bitrateKbps?.let { "$it kbps" }).joinToString(" · ")
            }
            return if (tier != Tier.UNKNOWN && reportedTier) "$quality (reported)" else quality
        }
}

/** Add-on reports replace YouTube reports; selected-track measurements take precedence over both. */
fun audioQualityOf(
    addonStream: MusicAddons.Stream? = null,
    reported: PlayedAudio? = null,
    played: PlayedAudio? = null,
    source: String = "YouTube Music",
    loudnessDb: Double? = null,
): AudioQualityInfo? {
    if (addonStream == null && reported == null && played == null) return null
    val report = (addonStream?.let {
        PlayedAudio(it.bitDepth, it.sampleRateHz, it.bitrateKbps, it.codec, it.channels)
    } ?: reported)?.valid()
    val measured = played?.valid()
    val measuredCodec = audioCodec(measured?.mimeType)
    val reportedCodec = audioCodec(report?.mimeType)
    val codec = measuredCodec ?: reportedCodec
    val sameFormat = measuredCodec == null || measuredCodec == reportedCodec
    val bitDepth = measured?.bitDepth ?: report?.bitDepth?.takeIf { sameFormat }
    val sampleRateHz = measured?.sampleRateHz ?: report?.sampleRateHz?.takeIf { sameFormat }
    val bitrateKbps = measured?.bitrateKbps ?: report?.bitrateKbps?.takeIf { sameFormat }
    val tier = when {
        isAtmosCodec(codec, reportedCodec) -> AudioQualityInfo.Tier.DOLBY_ATMOS
        codec in LOSSLESS_CODECS -> if ((bitDepth ?: 0) > 16 || (sampleRateHz ?: 0) > 48_000) AudioQualityInfo.Tier.HI_RES else AudioQualityInfo.Tier.LOSSLESS
        codec == null -> AudioQualityInfo.Tier.UNKNOWN
        (bitrateKbps ?: 0) >= 256 -> AudioQualityInfo.Tier.HIGH_QUALITY
        else -> AudioQualityInfo.Tier.LOSSY
    }
    return AudioQualityInfo(
        tier = tier,
        codec = audioCodecLabel(codec),
        source = addonStream?.source ?: source,
        bitDepth = bitDepth,
        sampleRateHz = sampleRateHz,
        bitrateKbps = bitrateKbps,
        reportedQuality = addonStream?.quality,
        reported = report,
        measured = measured,
        reportedAtmos = addonStream?.isDolbyAtmos == true,
        manifestMimeType = addonStream?.manifestMimeType,
        loudnessDb = loudnessDb?.takeIf { addonStream == null && it.isFinite() },
    )
}

internal val LOSSLESS_CODECS = setOf("flac", "alac", "wav", "pcm", "ape", "aiff")

// VLC can expose only the base E-AC-3 codec of an E-AC-3 JOC stream.
internal fun isAtmosCodec(codec: String?, reportedCodec: String?): Boolean =
    codec == "eac3-joc" || (codec == "eac3" && reportedCodec == "eac3-joc")

internal fun formatSampleRate(hz: Int) = "${(hz / 1000.0).toString().removeSuffix(".0")} kHz"

private fun PlayedAudio.valid() = copy(
    bitDepth = bitDepth?.takeIf { it in 8..64 },
    sampleRateHz = sampleRateHz?.takeIf { it > 0 },
    bitrateKbps = bitrateKbps?.takeIf { it > 0 },
    mimeType = audioCodec(mimeType),
    channels = channels?.takeIf { it > 0 },
)

internal fun audioCodec(raw: String?): String? {
    val codec = raw?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
    return when (codec) {
        "none", "unknown", "dash", "hls", "mpd", "m3u8", "mp4", "m4a", "ogg", "webm",
        "audio/mp4", "audio/ogg", "audio/webm", "application/dash+xml", "application/x-mpegurl", "application/vnd.apple.mpegurl" -> null
        "audio/flac", "audio/x-flac" -> "flac"
        "audio/alac" -> "alac"
        "audio/wav", "audio/x-wav", "wave" -> "wav"
        "audio/raw", "araw", "s16l", "s16b", "s24l", "s24b", "s32l", "s32b", "f32l", "f32b", "f64l", "f64b", "u8", "s8" -> "pcm"
        "audio/mpeg", "mpga" -> "mp3"
        "audio/aac", "audio/mp4a-latm" -> "aac"
        "audio/opus" -> "opus"
        "audio/vorbis" -> "vorbis"
        "audio/eac3-joc", "eac3_joc", "ec3_joc", "ec3-joc", "ec+3" -> "eac3-joc"
        "audio/eac3", "e-ac-3", "ec-3", "ec3" -> "eac3"
        "audio/ac3", "a52" -> "ac3"
        else -> if (codec.startsWith("mp4a")) "aac" else codec.substringAfter('/')
    }
}

internal fun audioCodecLabel(codec: String?): String = when (codec) {
    null -> ""
    "opus" -> "Opus"
    "eac3-joc" -> "E-AC-3 JOC"
    "eac3" -> "E-AC-3"
    else -> codec.uppercase()
}
