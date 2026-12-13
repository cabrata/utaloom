package com.utaloom.playback

/** Device IDs belong to the current VLC output module, not to a casting or pairing service. */
data class AudioOutputDevice(val id: String?, val name: String) {
    companion object {
        val DEFAULT = AudioOutputDevice(null, "System default")
    }
}

data class AudioOutputState(
    val devices: List<AudioOutputDevice> = emptyList(),
    val current: AudioOutputDevice = AudioOutputDevice.DEFAULT,
    val error: String? = null,
)

/** Platform audio backend. Positions and lengths are in milliseconds. */
interface AudioEngine {
    interface Listener {
        fun playing() {}
        fun paused() {}
        fun stopped() {}
        /** 0..100, with 100 indicating that playback is ready. */
        fun buffering(percent: Float) {}
        fun timeChanged(timeMs: Long) {}
        fun lengthChanged(lengthMs: Long) {}
        fun finished() {}
        fun error() {}
    }

    fun addListener(listener: Listener)
    fun removeListener(listener: Listener)
    /** Queues work outside native event callbacks on the backend's playback thread. */
    fun submit(task: () -> Unit)
    fun play()
    fun setPause(paused: Boolean)
    fun seek(positionMs: Long)
    fun stop()
    /** 100 is unity gain. Player may request up to 150. Backends retain requested gain across output initialization. */
    fun setVolume(volume: Int)
    fun setRate(rate: Float): Boolean = false
    fun setEqualizer(enabled: Boolean, preamp: Float, bands: List<Float>) {}
    /** Selected encoded track metadata, not decoded PCM or mixer format. Call through submit. */
    fun playedAudio(): PlayedAudio? = null
    /** Call through submit, never from a native event callback. Unavailable enumeration carries an error. */
    fun audioOutputs(): AudioOutputState = AudioOutputState(
        current = currentAudioOutput,
        error = "Audio output selection is unavailable for this playback engine.",
    )
    val currentAudioOutput: AudioOutputDevice get() = AudioOutputDevice.DEFAULT
    /** Null means system default. True only when the backend reports the requested device. Call through submit. */
    fun selectAudioOutputDevice(deviceId: String?): Boolean = false
    val rate: Float get() = 1f
    /** Returns false if the backend rejects the media. Headers are unmodified HTTP headers. */
    fun load(url: String, headers: Map<String, String>, startPaused: Boolean): Boolean
    fun loadStream(input: StreamInput, startPaused: Boolean): Boolean = load(input.url, input.headers, startPaused)
    val time: Long
    val length: Long get() = -1L
    val isSeekable: Boolean
    fun release()
}
