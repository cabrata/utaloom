package com.utaloom.playback

import com.utaloom.playback.AudioQualityInfo.Tier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioQualityInfoTest {
    private fun stream(codec: String? = null, depth: Int? = null, rate: Int? = null) =
        MusicAddons.Stream("https://example.com/audio", "Provider", "Provider", codec, depth, rate)

    @Test
    fun addonReportsReplaceYoutubeReportsButAreNotMeasurements() {
        val youtube = PlayedAudio(sampleRateHz = 48_000, bitrateKbps = 141, mimeType = "opus")
        val info = audioQualityOf(stream("flac", 24, 96_000), youtube)!!
        assertEquals(Tier.HI_RES, info.tier)
        assertEquals("Provider", info.source)
        assertEquals("FLAC", info.codec)
        assertEquals(96_000, info.reported?.sampleRateHz)
        assertNull(info.measured)
        assertTrue(info.label.endsWith("(reported)"))
        val fallback = audioQualityOf(reported = youtube)!!
        assertEquals(Tier.LOSSY, fallback.tier)
        assertEquals("Opus", fallback.codec)
        assertEquals(141, fallback.bitrateKbps)
        assertNull(audioQualityOf())
    }

    @Test
    fun selectedTrackOverridesClaimsWithoutLeakingWrongRates() {
        val addon = stream("flac", 24, 192_000).copy(quality = "HI_RES_LOSSLESS", bitrateKbps = 2_900)
        val played = PlayedAudio(sampleRateHz = 48_000, bitrateKbps = 128, mimeType = "audio/mp4a-latm")
        val info = audioQualityOf(addon, played = played)!!
        assertEquals(Tier.LOSSY, info.tier)
        assertEquals("AAC", info.codec)
        assertEquals(128, info.bitrateKbps)
        assertEquals("HI_RES_LOSSLESS", info.reportedQuality)
        assertNull(info.bitDepth)
        assertEquals(24, info.reported?.bitDepth)
        val incomplete = audioQualityOf(addon, played = PlayedAudio(mimeType = "aac"))!!
        assertNull(incomplete.sampleRateHz)
        assertNull(incomplete.bitrateKbps)
        assertFalse(incomplete.label.endsWith("(reported)"))
    }

    @Test
    fun losslessAndAtmosNeedCodecsNotMarketingLabels() {
        assertEquals(Tier.UNKNOWN, audioQualityOf(stream().copy(quality = "LOSSLESS", isDolbyAtmos = true))!!.tier)
        assertEquals(Tier.LOSSY, audioQualityOf(stream("mp3", 24, 96_000))!!.tier)
        assertEquals(Tier.LOSSY, audioQualityOf(stream("ec-3").copy(quality = "DOLBY_ATMOS", isDolbyAtmos = true))!!.tier)
        assertEquals(Tier.LOSSLESS, audioQualityOf(stream("flac", 16, 48_000))!!.tier)
        assertEquals(Tier.HI_RES, audioQualityOf(stream("flac", 24, 44_100))!!.tier)
        assertEquals(Tier.HI_RES, audioQualityOf(stream("flac", 16, 96_000))!!.tier)
        val atmos = audioQualityOf(played = PlayedAudio(mimeType = "audio/eac3-joc"))!!
        assertEquals(Tier.DOLBY_ATMOS, atmos.tier)
        assertEquals("E-AC-3 JOC", atmos.codec)
        assertEquals("Dolby Atmos format", atmos.label)
        assertEquals(Tier.UNKNOWN, audioQualityOf(reported = PlayedAudio(mimeType = "audio/mp4"))!!.tier)
    }

    @Test
    fun highQualityThresholdAndInvalidMeasurementsStayHonest() {
        val aac = stream("aac").copy(bitrateKbps = 255)
        assertEquals(Tier.LOSSY, audioQualityOf(aac)!!.tier)
        assertEquals(Tier.HIGH_QUALITY, audioQualityOf(aac.copy(bitrateKbps = 256))!!.tier)
        val invalid = audioQualityOf(played = PlayedAudio(-1, 0, -20, channels = -1))!!
        assertNull(invalid.bitDepth)
        assertNull(invalid.sampleRateHz)
        assertNull(invalid.bitrateKbps)
        assertNull(invalid.measured?.channels)
        val partial = audioQualityOf(stream("flac", 24, 96_000), played = PlayedAudio(mimeType = "flac"))!!
        assertEquals("Hi-res lossless format (reported)", partial.label)
    }
}
