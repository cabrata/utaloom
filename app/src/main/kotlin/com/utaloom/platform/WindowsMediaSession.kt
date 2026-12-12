package com.utaloom.platform

import com.sun.jna.CallbackReference
import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Guid.GUID
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.LongByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import com.utaloom.data.Stores
import com.utaloom.playback.Player
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import java.awt.EventQueue
import java.awt.Window
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Keeps Windows Now Playing tied to the existing top-level window, not the audio engine. */
internal object WindowsMediaSession {
    suspend fun publishFor(window: Window) = withContext(Dispatchers.Swing) {
        val session = runCatching { Session.open(Native.getWindowPointer(window)) }.getOrElse {
            System.err.println("Windows media controls unavailable: " + it.message)
            return@withContext
        }
        try {
            coroutineScope {
                var pendingCover: Job? = null
                var activeCover: Cover? = null
                Player.state.combine(Stores.settings.state) { state, settings ->
                    val song = state.current ?: return@combine null
                    Media(song.id, song.title, song.artistText, song.album.orEmpty(),
                        when {
                            state.isBuffering -> 1 // Changing
                            state.isPlaying -> 3 // Playing
                            else -> 4 // Paused
                        },
                        !Player.remoteControlled, state.hasNext, state.durationMs, state.positionMs, state.positionRevision, state.speed,
                        song.thumbnail?.takeIf { it.isNotBlank() }?.let { Cover(song.id, it, settings.offlineMode) })
                }.distinctUntilChanged().collect { media ->
                    session.update(media)
                    val cover = media?.cover
                    if (cover != activeCover) {
                        pendingCover?.cancel()
                        activeCover = cover
                        pendingCover = cover?.let { current ->
                            launch {
                                val bytes = withContext(Dispatchers.IO) {
                                    val file = DesktopMediaArtwork.get(current.url, current.offline)
                                    runCatching {
                                        file?.inputStream()?.use { it.readNBytes(MAX_ART_BYTES + 1) }
                                            ?.takeIf { it.size in 1..MAX_ART_BYTES }
                                    }.getOrNull()
                                }
                                if (activeCover == current && bytes != null) {
                                    runCatching { session.setThumbnail(bytes) }
                                        .onFailure { System.err.println("Windows cover art unavailable: " + it.message) }
                                }
                            }
                        }
                    }
                }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            System.err.println("Windows media controls stopped: " + failure.message)
        } finally {
            session.close()
        }
    }

    private const val MAX_ART_BYTES = 2 * 1024 * 1024
    private data class Cover(val id: String, val url: String, val offline: Boolean)
    private data class Media(
        val id: String, val title: String, val artist: String, val album: String,
        val status: Int, val canControl: Boolean, val hasNext: Boolean,
        val durationMs: Long, val positionMs: Long, val positionRevision: Long,
        val speed: Float, val cover: Cover?,
    )

    /** ABI slots include the six IInspectable methods. See Microsoft's Windows.Media metadata. */
    private object Controls {
        const val STATUS = 7
        const val UPDATER = 8
        const val ENABLED = 11
        const val PLAY = 13
        const val PAUSE = 17
        const val PREVIOUS = 25
        const val NEXT = 27
        const val ADD_BUTTON = 32
        const val REMOVE_BUTTON = 33
    }

    private class Session(
        private val controls: Pointer,
        private val updater: Pointer,
        private val handler: MediaHandler,
        private val token: Long,
        private val timeline: Timeline?,
        private val uninitialize: Boolean,
    ) {
        private var previous: Media? = null

        fun update(media: Media?) {
            val old = previous
            if (media == null) {
                if (old != null) {
                    controls.call(Controls.STATUS, 0) // Closed
                    controls.call(Controls.ENABLED, false.toAbi())
                    updater.call(16) // ClearAll
                    updater.call(17) // Update
                }
            } else {
                if (old == null || old.id != media.id || old.title != media.title || old.artist != media.artist ||
                    old.album != media.album || old.cover != media.cover) {
                    // Discard the previous song's picture at the same time as its title.
                    // Don't clear a still-published picture on play/pause or a title correction.
                    if (old == null || old.id != media.id || old.cover != media.cover) updater.call(16)
                    updater.call(7, 1) // Music
                    val music = updater.out(12)
                    try {
                        withHString(media.title) { music.call(7, it) }
                        withHString(media.artist) { music.call(11, it) }
                        val extended = PointerByReference()
                        if (music.invoke(0, musicProperties2.pointer, extended) >= 0) {
                            extended.value?.let { properties ->
                                try { withHString(media.album) { properties.call(7, it) } }
                                finally { properties.release() }
                            }
                        }
                    } finally {
                        music.release()
                    }
                    updater.call(17) // Publish the updated metadata
                }
                if (old?.canControl != media.canControl) {
                    controls.call(Controls.PLAY, media.canControl.toAbi())
                    controls.call(Controls.PAUSE, media.canControl.toAbi())
                    controls.call(Controls.PREVIOUS, media.canControl.toAbi())
                }
                if (old == null || old.canControl != media.canControl || old.hasNext != media.hasNext) {
                    controls.call(Controls.NEXT, (media.canControl && media.hasNext).toAbi())
                }
                if (old?.status != media.status) controls.call(Controls.STATUS, media.status)
                if (old == null) controls.call(Controls.ENABLED, true.toAbi())
            }
            timeline?.update(media)
            previous = media
        }

        fun setThumbnail(bytes: ByteArray) {
            // Windows consumes a real local stream rather than attempting a network request
            // from Explorer. This also avoids the WinRT file-URI restrictions for unpackaged apps.
            val stream = checkNotNull(shellStreams.SHCreateMemStream(bytes, bytes.size)) { "Could not allocate cover stream" }
            try {
                val result = PointerByReference()
                checkHr(streamBridge.CreateRandomAccessStreamOverStream(stream, 0, randomAccessStream, result), "Wrap SMTC cover")
                val random = checkNotNull(result.value)
                try {
                    val factory = activationFactory("Windows.Storage.Streams.RandomAccessStreamReference", streamReferenceStatics)
                    try {
                        val reference = factory.out(8, random) // CreateFromStream
                        try {
                            updater.call(11, reference) // SetThumbnail
                            updater.call(17) // Update
                        } finally {
                            reference.release()
                        }
                    } finally {
                        factory.release()
                    }
                } finally {
                    random.release()
                }
            } finally {
                stream.release()
            }
        }

        fun close() {
            handler.active = false
            timeline?.close()
            runCatching { controls.call(Controls.ENABLED, false.toAbi()) }
            try {
                controls.call(Controls.REMOVE_BUTTON, token)
            } catch (failure: Exception) {
                System.err.println("Could not remove Windows media callback: " + failure.message)
            } finally {
                try {
                    updater.release()
                    controls.release()
                    handler.releaseOwner()
                } finally {
                    if (uninitialize) api.RoUninitialize()
                }
            }
        }

        companion object {
            fun open(hwnd: Pointer): Session {
                val initialization = api.RoInitialize(0) // STA: same thread as the window
                if (initialization != 0x80010106.toInt()) checkHr(initialization, "RoInitialize")
                val uninitialize = initialization >= 0
                var controls: Pointer? = null
                var updater: Pointer? = null
                var handler: MediaHandler? = null
                try {
                    val factory = activationFactory("Windows.Media.SystemMediaTransportControls", interop)
                    controls = try { factory.out(6, hwnd, controlInterface.pointer) } finally { factory.release() }
                    controls.call(Controls.ENABLED, false.toAbi())
                    updater = controls.out(Controls.UPDATER)
                    handler = MediaHandler("{0557e996-7b23-5bae-aa81-ea0d671143a4}", {
                        val button = IntByReference()
                        if (it.invoke(6, button) >= 0) button.value.toLong() else null
                    }) { button ->
                        when (button) {
                            0L -> Player.play()
                            1L -> Player.pause()
                            6L -> Player.next()
                            7L -> Player.previous()
                        }
                    }
                    val token = LongByReference()
                    controls.call(Controls.ADD_BUTTON, handler.pointer, token)
                    val timeline = runCatching { Timeline.open(controls) }.onFailure {
                        System.err.println("Windows seek slider unavailable: " + it.message)
                    }.getOrNull()
                    return Session(controls, updater, handler, token.value, timeline, uninitialize)
                } catch (t: Throwable) {
                    updater?.release()
                    controls?.release()
                    handler?.releaseOwner()
                    if (uninitialize) api.RoUninitialize()
                    throw t
                }
            }
        }
    }

    private class Timeline(
        private val controls: Pointer,
        private val properties: Pointer,
        private val handler: MediaHandler,
        private val token: Long,
    ) {
        private var published: Media? = null
        private var valid = true

        fun update(media: Media?) {
            val old = published
            if (media == null) {
                published = null
                return
            }
            if (!valid) return
            val duration = media.durationMs.coerceIn(0, Long.MAX_VALUE / 10_000)
            val position = media.positionMs.coerceIn(0, duration)
            // Windows extrapolates between updates while playing. Publish immediately
            // on seek, track/speed/status changes, then about every five seconds.
            if (old != null && old.id == media.id && old.durationMs == media.durationMs &&
                old.positionRevision == media.positionRevision && old.status == media.status &&
                old.speed == media.speed && old.canControl == media.canControl &&
                kotlin.math.abs(position - old.positionMs) < 5_000) return
            try {
                if (old?.speed != media.speed) controls.call(11, media.speed.toDouble()) // PlaybackRate
                properties.call(7, 0L) // StartTime
                properties.call(9, duration * 10_000) // EndTime
                properties.call(11, 0L) // MinSeekTime
                properties.call(13, if (media.canControl) duration * 10_000 else 0L) // MaxSeekTime
                properties.call(15, position * 10_000) // Position
                controls.call(12, properties) // UpdateTimelineProperties
                published = media.copy(positionMs = position)
            } catch (failure: Exception) {
                valid = false
                handler.active = false
                System.err.println("Windows seek slider stopped: " + failure.message)
            }
        }

        fun close() {
            handler.active = false
            runCatching { controls.call(14, token) } // RemovePlaybackPositionChangeRequested
            properties.release()
            controls.release()
            handler.releaseOwner()
        }

        companion object {
            fun open(base: Pointer): Timeline {
                val controls = base.out(0, controls2Interface.pointer) // QueryInterface
                var properties: Pointer? = null
                var handler: MediaHandler? = null
                try {
                    val instance = withHString("Windows.Media.SystemMediaTransportControlsTimelineProperties") { name ->
                        val out = PointerByReference()
                        checkHr(api.RoActivateInstance(name, out), "Activate SMTC timeline")
                        checkNotNull(out.value)
                    }
                    properties = try { instance.out(0, timelineInterface.pointer) } finally { instance.release() }
                    handler = MediaHandler("{44e34f15-bdc0-50a7-ace4-39e91fb753f1}", {
                        val ticks = LongByReference()
                        if (it.invoke(6, ticks) >= 0) ticks.value else null
                    }) { ticks ->
                        val duration = Player.state.value.durationMs
                        if (ticks >= 0 && duration > 0) Player.seekTo((ticks / 10_000).coerceAtMost(duration))
                    }
                    val token = LongByReference()
                    controls.call(13, handler.pointer, token) // PlaybackPositionChangeRequested
                    return Timeline(controls, properties, handler, token.value)
                } catch (failure: Exception) {
                    properties?.release()
                    controls.release()
                    handler?.releaseOwner()
                    throw failure
                }
            }
        }
    }

    // The event delegate is IUnknown + Invoke. It is agile because Invoke only reads the
    // event argument synchronously and dispatches the actual playback action to the EDT.
    private class MediaHandler(
        private val interfaceId: String,
        private val read: (Pointer) -> Long?,
        private val command: (Long) -> Unit,
    ) {
        @Volatile var active = true
        private val refs = AtomicInteger(1)
        private val marshaler: Pointer
        private val query = object : Query {
            override fun invoke(self: Pointer, iid: Pointer, out: PointerByReference): Int {
                out.value = null
                return when (GUID(iid).toGuidString().lowercase()) {
                    "{00000000-0000-0000-c000-000000000046}", // IUnknown
                    "{94ea2b94-e9cc-49e0-c0ff-ee64ca8f5b90}", // IAgileObject
                    interfaceId -> { // TypedEventHandler<SMTC, event args>
                        refs.incrementAndGet()
                        out.value = self
                        0
                    }
                    "{00000003-0000-0000-c000-000000000046}" -> marshaler.invoke(0, iid, out) // IMarshal
                    else -> 0x80004002.toInt()
                }
            }
        }
        private val addRef = object : RefCount {
            override fun invoke(self: Pointer) = refs.incrementAndGet()
        }
        private val release = object : RefCount {
            override fun invoke(self: Pointer) = releaseOwner()
        }
        private val event = object : Press {
            override fun invoke(self: Pointer, sender: Pointer?, args: Pointer?): Int {
                if (!active || args == null) return 0
                val value = runCatching { read(args) }.getOrNull() ?: return 0
                val currentId = Player.state.value.current?.id ?: return 0
                EventQueue.invokeLater {
                    if (active && !Player.remoteControlled && Player.state.value.current?.id == currentId) command(value)
                }
                return 0
            }
        }
        private val table = Memory(4L * Native.POINTER_SIZE)
        val pointer = Memory(Native.POINTER_SIZE.toLong())
        init {
            listOf(query, addRef, release, event).forEachIndexed { index, callback ->
                table.setPointer(index.toLong() * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(callback))
            }
            pointer.setPointer(0, table)
            val out = PointerByReference()
            checkHr(ole.CoCreateFreeThreadedMarshaler(pointer, out), "SMTC callback marshaler")
            marshaler = checkNotNull(out.value)
            liveHandlers.add(this)
        }
        fun releaseOwner(): Int = refs.decrementAndGet().also {
            if (it == 0) {
                marshaler.release()
                liveHandlers.remove(this)
            }
        }
    }

    interface Query : StdCallLibrary.StdCallCallback {
        fun invoke(self: Pointer, iid: Pointer, out: PointerByReference): Int
    }
    interface RefCount : StdCallLibrary.StdCallCallback {
        fun invoke(self: Pointer): Int
    }
    interface Press : StdCallLibrary.StdCallCallback {
        fun invoke(self: Pointer, sender: Pointer?, args: Pointer?): Int
    }

    private interface OleMarshaler : StdCallLibrary {
        fun CoCreateFreeThreadedMarshaler(outer: Pointer, out: PointerByReference): Int
    }
    private val ole by lazy { Native.load("ole32", OleMarshaler::class.java) }

    private interface WinRt : StdCallLibrary {
        fun RoInitialize(mode: Int): Int
        fun RoUninitialize()
        fun RoActivateInstance(name: Pointer?, out: PointerByReference): Int
        fun RoGetActivationFactory(name: Pointer?, iid: GUID, out: PointerByReference): Int
        fun WindowsCreateString(source: WString, length: Int, out: PointerByReference): Int
        fun WindowsDeleteString(value: Pointer?): Int
    }
    private interface ShellStreams : StdCallLibrary {
        fun SHCreateMemStream(data: ByteArray, length: Int): Pointer?
    }
    private interface StreamBridge : StdCallLibrary {
        fun CreateRandomAccessStreamOverStream(stream: Pointer, options: Int, iid: GUID, out: PointerByReference): Int
    }
    private val shellStreams by lazy { Native.load("shlwapi", ShellStreams::class.java) }
    private val streamBridge by lazy { Native.load("shcore", StreamBridge::class.java) }
    private val randomAccessStream = GUID("{905a0fe1-bc53-11df-8c49-001e4fc686da}")
    private val streamReferenceStatics = GUID("{857309dc-3fbf-4e7d-986f-ef3b1a07a964}")
    private val api by lazy { Native.load("combase", WinRt::class.java) }
    private val interop = GUID("{ddb0472d-c911-4a1f-86d9-dc3d71a95f5a}")
    private val controlInterface = GUID("{99fa3ff4-1742-42a6-902e-087d41f965ec}").apply { write() }
    private val musicProperties2 = GUID("{00368462-97d3-44b9-b00f-008afcefaf18}").apply { write() }
    private val controls2Interface = GUID("{ea98d2f6-7f3c-4af2-a586-72889808efb1}").apply { write() }
    private val timelineInterface = GUID("{5125316a-c3a2-475b-8507-93534dc88f15}").apply { write() }
    private val liveHandlers = ConcurrentHashMap.newKeySet<MediaHandler>()

    private fun activationFactory(className: String, iid: GUID): Pointer = withHString(className) { name ->
        val out = PointerByReference()
        checkHr(api.RoGetActivationFactory(name, iid, out), className + " activation")
        checkNotNull(out.value)
    }
    private fun Boolean.toAbi(): Byte = if (this) 1 else 0
    private inline fun <T> withHString(value: String, use: (Pointer?) -> T): T {
        val out = PointerByReference()
        checkHr(api.WindowsCreateString(WString(value), value.length, out), "WindowsCreateString")
        return try { use(out.value) } finally { api.WindowsDeleteString(out.value) }
    }
    private fun checkHr(hr: Int, operation: String) {
        check(hr >= 0) { operation + " failed (0x" + hr.toUInt().toString(16) + ")" }
    }
    private fun Pointer.invoke(slot: Int, vararg args: Any?): Int =
        Function.getFunction(getPointer(0).getPointer(slot.toLong() * Native.POINTER_SIZE), Function.ALT_CONVENTION)
            .invokeInt(arrayOf(this, *args))
    private fun Pointer.call(slot: Int, vararg args: Any?) = checkHr(invoke(slot, *args), "SMTC slot " + slot)
    private fun Pointer.out(slot: Int, vararg args: Any?): Pointer {
        val out = PointerByReference()
        call(slot, *args, out)
        return checkNotNull(out.value)
    }
    private fun Pointer.release() { invoke(2) }
}
