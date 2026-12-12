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
import com.utaloom.playback.Player
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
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
            Player.state.map { state ->
                val song = state.current ?: return@map null
                Media(song.id, song.title, song.artistText, song.album.orEmpty(),
                    when {
                        state.isBuffering -> 1 // Changing
                        state.isPlaying -> 3 // Playing
                        else -> 4 // Paused
                    },
                    !Player.remoteControlled, state.hasNext)
            }.distinctUntilChanged().collect { media ->
                session.update(media)
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            System.err.println("Windows media controls stopped: " + failure.message)
        } finally {
            session.close()
        }
    }

    private data class Media(
        val id: String, val title: String, val artist: String, val album: String,
        val status: Int, val canControl: Boolean, val hasNext: Boolean,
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
        private val handler: ButtonHandler,
        private val token: Long,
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
                if (old == null || old.id != media.id || old.title != media.title || old.artist != media.artist || old.album != media.album) {
                    updater.call(16) // ClearAll, including metadata left over from the last track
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
            previous = media
        }

        fun close() {
            handler.active = false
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
                var handler: ButtonHandler? = null
                try {
                    val factory = withHString("Windows.Media.SystemMediaTransportControls") {
                        val out = PointerByReference()
                        checkHr(api.RoGetActivationFactory(it, interop, out), "SMTC activation")
                        checkNotNull(out.value)
                    }
                    controls = try { factory.out(6, hwnd, controlInterface.pointer) } finally { factory.release() }
                    controls.call(Controls.ENABLED, false.toAbi())
                    updater = controls.out(Controls.UPDATER)
                    handler = ButtonHandler()
                    val token = LongByReference()
                    controls.call(Controls.ADD_BUTTON, handler.pointer, token)
                    return Session(controls, updater, handler, token.value, uninitialize)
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

    // The event delegate is IUnknown + Invoke. It is agile because Invoke only reads the
    // event argument synchronously and dispatches the actual playback action to the EDT.
    private class ButtonHandler {
        @Volatile var active = true
        private val refs = AtomicInteger(1)
        private val marshaler: Pointer
        private val query = object : Query {
            override fun invoke(self: Pointer, iid: Pointer, out: PointerByReference): Int {
                out.value = null
                return when (GUID(iid).toGuidString().lowercase()) {
                    "{00000000-0000-0000-c000-000000000046}", // IUnknown
                    "{94ea2b94-e9cc-49e0-c0ff-ee64ca8f5b90}", // IAgileObject
                    "{0557e996-7b23-5bae-aa81-ea0d671143a4}" -> { // TypedEventHandler<SMTC, ButtonPressedEventArgs>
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
                val button = IntByReference()
                if (args.invoke(6, button) >= 0) {
                    val value = button.value
                    EventQueue.invokeLater {
                        if (!active || Player.remoteControlled || Player.state.value.current == null) return@invokeLater
                        when (value) {
                            0 -> Player.play()
                            1 -> Player.pause()
                            6 -> Player.next()
                            7 -> Player.previous()
                        }
                    }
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
        fun RoGetActivationFactory(name: Pointer?, iid: GUID, out: PointerByReference): Int
        fun WindowsCreateString(source: WString, length: Int, out: PointerByReference): Int
        fun WindowsDeleteString(value: Pointer?): Int
    }
    private val api by lazy { Native.load("combase", WinRt::class.java) }
    private val interop = GUID("{ddb0472d-c911-4a1f-86d9-dc3d71a95f5a}")
    private val controlInterface = GUID("{99fa3ff4-1742-42a6-902e-087d41f965ec}").apply { write() }
    private val musicProperties2 = GUID("{00368462-97d3-44b9-b00f-008afcefaf18}").apply { write() }
    private val liveHandlers = ConcurrentHashMap.newKeySet<ButtonHandler>()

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
