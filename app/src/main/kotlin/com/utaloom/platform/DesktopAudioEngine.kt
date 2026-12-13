package com.utaloom.playback

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.utaloom.data.Stores
import uk.co.caprica.vlcj.binding.lib.LibVlc
import uk.co.caprica.vlcj.binding.support.strings.NativeString
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.media.AudioTrackInfo
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter

interface LibVlcCore : Library {
    fun var_SetChecked(obj: Pointer, name: String, type: Int, value: String): Int

    companion object {
        val INSTANCE: LibVlcCore? by lazy {
            com.utaloom.platform.NativeLibs.discoverVlc()
            val dir = com.utaloom.platform.NativeLibs.vlcPath
            if (dir != null) {
                com.sun.jna.NativeLibrary.addSearchPath("vlccore", dir)
                com.sun.jna.NativeLibrary.addSearchPath("libvlccore", dir)
            }
            val fileCandidates = if (dir != null) {
                listOf(
                    java.io.File(dir, "libvlccore.dll"),
                    java.io.File(dir, "libvlccore.dylib"),
                    java.io.File(dir, "libvlccore.so"),
                    java.io.File(dir, "libvlccore.so.9"),
                ).filter { it.exists() }.map { it.absolutePath }
            } else emptyList()

            (fileCandidates + listOf("libvlccore", "vlccore")).firstNotNullOfOrNull { target ->
                runCatching { Native.load(target, LibVlcCore::class.java) }.getOrNull()
            }
        }
    }
}

fun audioEngineOptions(pitch: Int = 0): List<String> {
    val boundedPitch = AudioEffects.sanitizePitch(pitch)
    val filterChain = if (boundedPitch != 0) "scaletempo:scaletempo_pitch" else "scaletempo"
    return buildList {
        add("--no-video")
        add("--network-caching=1500")
        if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) {
            // MMDevice cubes volume into the Windows mixer; DirectSound keeps it on the stream.
            add("--aout=directsound")
            add("--no-volume-save")
        }
        add("--audio-filter=$filterChain")
        if (boundedPitch != 0) {
            add("--pitch-shift=$boundedPitch")
        }
        if (System.getenv("UTALOOM_DEBUG") == null) add("--quiet") else add("--verbose=1")
    }
}

fun createAudioEngine(pitch: Int = Stores.settings.value.playbackPitch): AudioEngine {
    val boundedPitch = AudioEffects.sanitizePitch(pitch)
    val options = audioEngineOptions(boundedPitch)
    val factory = MediaPlayerFactory(*options.toTypedArray())
    return try {
        AudioEffects.populateFromFactory(factory)
        val player = factory.mediaPlayers().newMediaPlayer()
        DesktopAudioEngine(factory, player, boundedPitch)
    } catch (e: Throwable) {
        factory.release()
        throw e
    }
}

private class DesktopAudioEngine(
    private val factory: MediaPlayerFactory,
    private val player: MediaPlayer,
    private val pitch: Int,
) : AudioEngine {
    private val listeners = mutableMapOf<AudioEngine.Listener, MediaPlayerEventAdapter>()
    private var lastEqEnabled = false
    @Volatile private var requestedVolume: Int? = null

    init {
        player.events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
            override fun playing(mediaPlayer: MediaPlayer) = reapplyVolume()
            override fun paused(mediaPlayer: MediaPlayer) = reapplyVolume()
            override fun volumeChanged(mediaPlayer: MediaPlayer, volume: Float) {
                if (volume >= 0f) reapplyVolume()
            }

            private fun reapplyVolume() {
                try {
                    player.submit {
                        requestedVolume?.let { if (player.audio().volume() != it) player.audio().setVolume(it) }
                    }
                } catch (_: java.util.concurrent.RejectedExecutionException) {
                    // VLC can emit a final volume callback after its executor starts shutting down.
                }
            }
        })
        syncAudioFilter(player, pitch, enabled = false)
    }

    @Synchronized override fun addListener(listener: AudioEngine.Listener) {
        if (listener in listeners) return
        val adapter = object : MediaPlayerEventAdapter() {
            override fun playing(mediaPlayer: MediaPlayer) = listener.playing()
            override fun paused(mediaPlayer: MediaPlayer) = listener.paused()
            override fun stopped(mediaPlayer: MediaPlayer) = listener.stopped()
            override fun buffering(mediaPlayer: MediaPlayer, newCache: Float) = listener.buffering(newCache)
            override fun timeChanged(mediaPlayer: MediaPlayer, newTime: Long) = listener.timeChanged(newTime)
            override fun lengthChanged(mediaPlayer: MediaPlayer, newLength: Long) = listener.lengthChanged(newLength)
            override fun finished(mediaPlayer: MediaPlayer) = listener.finished()
            override fun error(mediaPlayer: MediaPlayer) = listener.error()
        }
        listeners[listener] = adapter
        player.events().addMediaPlayerEventListener(adapter)
    }

    @Synchronized override fun removeListener(listener: AudioEngine.Listener) {
        listeners.remove(listener)?.let { player.events().removeMediaPlayerEventListener(it) }
    }

    override fun submit(task: () -> Unit) { player.submit { task() } }
    override fun play() { player.controls().play() }
    override fun setPause(paused: Boolean) { player.controls().setPause(paused) }
    override fun seek(positionMs: Long) { player.controls().setTime(positionMs) }
    override fun stop() { player.controls().stop() }
    override fun setVolume(volume: Int) {
        val bounded = volume.coerceIn(0, 150)
        requestedVolume = bounded
        player.audio().setVolume(bounded)
    }

    override fun playedAudio(): PlayedAudio? = runCatching {
        val selectedId = player.audio().track()
        if (selectedId < 0) null else selectedPlayedAudio(player.media().info().audioTracks(), selectedId)
    }.getOrNull()

    override fun audioOutputs(): AudioOutputState = runCatching {
        audioOutputSnapshot(nativeAudioOutputDevices(), player.audio().outputDevice())
    }.getOrElse {
        AudioOutputState(error = "VLC could not read audio devices. Start playback, then refresh.")
    }

    private fun nativeAudioOutputDevices(): List<AudioOutputDevice> {
        if (!System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) {
            return player.audio().outputDevices().map { AudioOutputDevice(it.deviceId, it.longName.orEmpty()) }
        }
        // DirectSound's active list has no hotplug updates. Re-query its config without changing the output module.
        val head = LibVlc.libvlc_audio_output_device_list_get(factory.libVlcInstance.get(), "directx") ?: return emptyList()
        return try {
            buildList {
                var device: uk.co.caprica.vlcj.binding.internal.libvlc_audio_output_device_t? = head
                while (device != null) {
                    add(AudioOutputDevice(
                        NativeString.copyNativeString(device.psz_device),
                        NativeString.copyNativeString(device.psz_description).orEmpty(),
                    ))
                    device = device.p_next
                }
            }
        } finally {
            LibVlc.libvlc_audio_output_device_list_release(head.pointer)
        }
    }

    override val currentAudioOutput: AudioOutputDevice get() = audioOutputs().current

    override fun selectAudioOutputDevice(deviceId: String?): Boolean {
        val id = deviceId?.takeIf { it.isNotEmpty() }
        if (audioOutputs().devices.none { it.id == id }) return false
        return runCatching {
            // A null module moves the existing output; changing modules would lose DirectSound stream volume.
            player.audio().setOutputDevice(null, id ?: "")
            // ponytail: wait up to 500 ms for VLC's queued device report; refresh exposes slower backend changes.
            repeat(20) {
                if (player.audio().outputDevice()?.takeIf { it.isNotEmpty() } == id) return@runCatching true
                Thread.sleep(25)
            }
            player.audio().outputDevice()?.takeIf { it.isNotEmpty() } == id
        }.getOrDefault(false)
    }

    override fun setEqualizer(enabled: Boolean, preamp: Float, bands: List<Float>) {
        lastEqEnabled = enabled
        if (!enabled) {
            player.audio().setEqualizer(null)
            syncAudioFilter(player, pitch, enabled = false)
            return
        }
        val eq = factory.equalizer().newEqualizer()
        eq.setPreamp(AudioEffects.sanitizePreamp(preamp))
        val count = minOf(eq.bandCount(), bands.size)
        for (i in 0 until count) {
            val amp = bands[i]
            if (amp.isFinite()) eq.setAmp(i, AudioEffects.sanitizePreamp(amp))
        }
        player.audio().setEqualizer(eq)
        syncAudioFilter(player, pitch, enabled = true)
    }

    override fun setRate(rate: Float): Boolean {
        val validRate = AudioEffects.sanitizeSpeed(rate)
        return player.controls().setRate(validRate)
    }

    override val rate: Float
        get() = player.status().rate().takeIf { it.isFinite() && it > 0f } ?: 1f

    // Keep JNA callbacks strongly reachable until the native player has released its media.
    private var rangeMedia: RangeMedia? = null

    override fun loadStream(input: StreamInput, startPaused: Boolean) =
        prepare(input.url, emptyMap(), startPaused, RangeMedia(input))

    override fun load(url: String, headers: Map<String, String>, startPaused: Boolean) =
        prepare(url, headers, startPaused, null)

    private fun prepare(url: String, headers: Map<String, String>, startPaused: Boolean, media: RangeMedia?): Boolean {
        // ponytail: VLC supports User-Agent and Referer options, add a custom HTTP layer if other headers are required.
        val options = headers.mapNotNull { (name, value) ->
            when {
                name.equals("User-Agent", ignoreCase = true) -> ":http-user-agent=$value"
                name.equals("Referer", ignoreCase = true) -> ":http-referrer=$value"
                else -> null
            }
        } + listOfNotNull(
            "start-paused".takeIf { startPaused },
            ":http-reconnect".takeIf { url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true) },
        )
        val windows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)
        val device = if (windows) player.audio().outputDevice() else null
        val prepared = if (media == null) player.media().prepare(url, *options.toTypedArray())
            else player.media().prepare(media, *options.toTypedArray())
        if (!prepared) return false
        rangeMedia = media
        if (windows) {
            // VLCJ prepare stops its subitem player and destroys the aout, including any preloaded stream volume.
            if (!player.audio().setOutput("directsound")) return false
            device?.let { selectAudioOutputDevice(it) }
        }
        requestedVolume?.let { player.audio().setVolume(it) }
        syncAudioFilter(player, pitch, lastEqEnabled)
        player.controls().play()
        return true
    }

    override val time: Long get() = player.status().time()
    override val length: Long get() = player.status().length()
    override val isSeekable: Boolean get() = player.status().isSeekable

    override fun release() {
        try {
            player.release()
        } finally {
            factory.release()
        }
    }
}

internal fun selectedPlayedAudio(tracks: List<AudioTrackInfo>, selectedId: Int): PlayedAudio? {
    if (selectedId < 0) return null
    val track = tracks.firstOrNull { it.id() == selectedId } ?: return null
    return PlayedAudio(
        // ponytail: VLC 3 exposes no encoded bit depth here; leave unknown until a trustworthy parser exists.
        bitDepth = null,
        sampleRateHz = track.rate().takeIf { it > 0 },
        bitrateKbps = track.bitRate().takeIf { it > 0 }?.div(1000)?.takeIf { it > 0 },
        mimeType = track.codecName()?.trim()?.takeIf { it.isNotEmpty() },
        channels = track.channels().takeIf { it > 0 },
    )
}

/** Normalizes VLC's empty default ID without inventing device availability or a hardware name. */
internal fun audioOutputSnapshot(devices: List<AudioOutputDevice>, currentId: String?): AudioOutputState {
    val available = devices.map {
        val id = it.id?.takeIf { value -> value.isNotEmpty() }
        if (id == null) AudioOutputDevice.DEFAULT else it.copy(name = it.name.ifBlank { id })
    }.distinctBy { it.id }
    val id = currentId?.takeIf { it.isNotEmpty() }
    val current = if (id == null) AudioOutputDevice.DEFAULT else {
        available.firstOrNull { it.id == id } ?: AudioOutputDevice(id, "Current output (device name unavailable)")
    }
    return AudioOutputState(
        devices = available.sortedBy { it.id != null },
        current = current,
        error = if (available.isEmpty()) "VLC reports no selectable devices. Start playback, then refresh, or use your system sound settings." else null,
    )
}

internal fun syncAudioFilter(player: MediaPlayer, pitch: Int, enabled: Boolean = false) {
    val bounded = AudioEffects.sanitizePitch(pitch)
    val filterString = when {
        enabled && bounded != 0 -> "equalizer:scaletempo:scaletempo_pitch"
        enabled -> "equalizer:scaletempo"
        bounded != 0 -> "scaletempo:scaletempo_pitch"
        else -> "scaletempo"
    }
    runCatching {
        val ptr = player.mediaPlayerInstance()?.getPointer() ?: return@runCatching
        LibVlcCore.INSTANCE?.var_SetChecked(ptr, "audio-filter", 0x0040, filterString)
    }
}
