package com.utaloom.platform

import com.utaloom.data.Song
import com.utaloom.data.Stores
import com.utaloom.playback.Player
import com.utaloom.playback.PlayerState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.*
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.SocketChannel
import java.util.UUID

internal enum class DiscordOpcode(val code: Int) {
    HANDSHAKE(0), FRAME(1), CLOSE(2), PING(3), PONG(4)
}

internal class DiscordRpcFrame(val opcode: DiscordOpcode, val payload: ByteArray)

internal fun parseDiscordFrame(header: ByteBuffer, body: ByteArray): DiscordRpcFrame {
    val code = header.order(ByteOrder.LITTLE_ENDIAN).getInt(0)
    val op = DiscordOpcode.entries.firstOrNull { it.code == code } ?: throw IllegalArgumentException("Unknown Discord opcode $code")
    return DiscordRpcFrame(op, body)
}

internal fun encodeDiscordFrame(opcode: DiscordOpcode, jsonText: String): ByteBuffer {
    val bytes = jsonText.toByteArray(Charsets.UTF_8)
    require(bytes.size <= 65_536) { "Discord payload too large" }
    val buffer = ByteBuffer.allocate(8 + bytes.size).order(ByteOrder.LITTLE_ENDIAN)
    buffer.putInt(opcode.code)
    buffer.putInt(bytes.size)
    buffer.put(bytes)
    buffer.flip()
    return buffer
}

internal interface DiscordTransport : Closeable {
    suspend fun writeFrame(opcode: DiscordOpcode, payload: String)
    /** Reads available bytes only. Zero means no data yet, negative means EOF. */
    fun read(buffer: ByteBuffer): Int
}

private suspend fun <T : Any> ipcTimeout(block: suspend () -> T): T =
    withTimeoutOrNull(5_000) { block() } ?: error("Discord IPC timed out")

internal suspend fun DiscordTransport.readFrame(): DiscordRpcFrame? {
    val header = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
    val count = read(header)
    check(count >= 0) { "Discord socket closed" }
    if (count == 0) return null

    suspend fun fill(buffer: ByteBuffer) {
        while (buffer.hasRemaining()) {
            val n = read(buffer)
            check(n >= 0) { "Discord socket closed mid-frame" }
            if (n == 0) delay(20)
        }
    }
    return ipcTimeout {
        fill(header)
        val length = header.getInt(4)
        require(length in 0..65_536) { "Frame size out of bounds: $length" }
        val body = ByteBuffer.allocate(length)
        fill(body)
        parseDiscordFrame(header, body.array())
    }
}

internal class UnixSocketTransport(private val channel: SocketChannel) : DiscordTransport {
    init {
        channel.configureBlocking(false)
    }

    override suspend fun writeFrame(opcode: DiscordOpcode, payload: String) = ipcTimeout {
        val buf = encodeDiscordFrame(opcode, payload)
        while (buf.hasRemaining()) {
            if (channel.write(buf) == 0) delay(20)
        }
    }

    override fun read(buffer: ByteBuffer) = channel.read(buffer)

    override fun close() {
        runCatching { channel.close() }
    }
}

internal class WindowsPipeTransport(private val pipe: RandomAccessFile) : DiscordTransport {
    // On Windows available() peeks at the named pipe without starting a blocking read.
    private val input = FileInputStream(pipe.fd)

    override suspend fun writeFrame(opcode: DiscordOpcode, payload: String) {
        val buf = encodeDiscordFrame(opcode, payload)
        pipe.write(buf.array(), 0, buf.remaining())
    }

    override fun read(buffer: ByteBuffer): Int {
        val available = minOf(input.available(), buffer.remaining())
        if (available == 0) return 0
        val n = input.read(buffer.array(), buffer.arrayOffset() + buffer.position(), available)
        if (n > 0) buffer.position(buffer.position() + n)
        return n
    }

    override fun close() {
        runCatching { pipe.close() }
    }
}

internal fun candidateDiscordIpcPipes(): List<String> {
    val os = System.getProperty("os.name").lowercase()
    val isWin = os.contains("win")
    val list = mutableListOf<String>()
    if (isWin) {
        for (i in 0..9) list += "\\\\?\\pipe\\discord-ipc-$i"
    } else {
        val baseDirs = listOfNotNull(
            System.getenv("XDG_RUNTIME_DIR"),
            System.getenv("TMPDIR"),
            System.getenv("TMP"),
            System.getenv("TEMP"),
            "/tmp"
        ).distinct()
        for (dir in baseDirs) {
            for (i in 0..9) list += File(dir, "discord-ipc-$i").absolutePath
        }
    }
    return list
}

internal fun connectDiscordTransport(): DiscordTransport? {
    val os = System.getProperty("os.name").lowercase()
    val isWin = os.contains("win")
    for (candidate in candidateDiscordIpcPipes()) {
        if (isWin) {
            val pipe = runCatching { RandomAccessFile(candidate, "rw") }.getOrNull()
            if (pipe != null) return WindowsPipeTransport(pipe)
        } else {
            val file = File(candidate)
            if (!file.exists()) continue
            val channel = runCatching {
                val ch = SocketChannel.open(StandardProtocolFamily.UNIX)
                ch.connect(UnixDomainSocketAddress.of(file.toPath()))
                ch
            }.getOrNull()
            if (channel != null) return UnixSocketTransport(channel)
        }
    }
    return null
}

private val PlayerState.canShare get() = isPlaying && !isBuffering && error == null

private fun PlayerState.durationSeconds(song: Song): Long =
    (durationMs.takeIf { it > 0 } ?: ((song.duration ?: 0) * 1000L)) / 1000L

internal fun discordActivityPayload(nonce: String, song: Song?, state: PlayerState, epochNow: Long): String {
    val root = buildJsonObject {
        put("cmd", "SET_ACTIVITY")
        putJsonObject("args") {
            put("pid", ProcessHandle.current().pid())
            if (!state.canShare || song == null) {
                put("activity", JsonNull)
            } else {
                putJsonObject("activity") {
                    put("type", 2) // LISTENING
                    put("details", song.title.take(128))
                    put("state", song.artistText.take(128))
                    val duration = state.durationSeconds(song)
                    val start = (epochNow - (state.positionMs / 1000L)).coerceAtLeast(0)
                    putJsonObject("timestamps") {
                        put("start", start)
                        if (duration > 0) put("end", start + duration)
                    }
                    putJsonArray("buttons") {
                        if (song.id.matches(Regex("[A-Za-z0-9_-]{11}"))) {
                            addJsonObject {
                                put("label", "Listen on YouTube Music")
                                put("url", "https://music.youtube.com/watch?v=${song.id}")
                            }
                        }
                        addJsonObject {
                            put("label", "Get Utaloom")
                            put("url", "https://github.com/cabrata/utaloom/releases")
                        }
                    }
                    putJsonObject("assets") {
                        song.thumbnail?.takeIf { it.startsWith("http") }?.let { put("large_image", it.take(256)) }
                        song.album?.takeIf { it.isNotBlank() }?.let { put("large_text", it.take(128)) }
                    }
                }
            }
        }
        put("nonce", nonce)
    }
    return root.toString()
}

/** One IPC connection. Only acknowledged updates count, and a reconnect starts fresh. */
internal class DiscordSession(private val transport: DiscordTransport) {
    // Discord advances the progress bar from timestamps. Ordinary player ticks need no RPC.
    private data class Activity(val song: Song, val duration: Long, val positionRevision: Long)

    private var published: Activity? = null
    private var bufferingSince: Long? = null
    private var lastWriteMs: Long? = null

    suspend fun handshake(appId: String) {
        val handshake = buildJsonObject {
            put("v", 1)
            put("client_id", appId)
        }
        transport.writeFrame(DiscordOpcode.HANDSHAKE, handshake.toString())
        receive { it["evt"]?.jsonPrimitive?.content == "READY" }
    }

    /** Drain unsolicited messages, or wait for the specific reply to one outstanding command. */
    private suspend fun receive(matches: ((JsonObject) -> Boolean)? = null) = ipcTimeout {
        while (true) {
            currentCoroutineContext().ensureActive()
            val frame = transport.readFrame()
            if (frame == null) {
                if (matches == null) break
                delay(20)
                continue
            }
            when (frame.opcode) {
                DiscordOpcode.PING -> transport.writeFrame(DiscordOpcode.PONG, frame.payload.decodeToString())
                DiscordOpcode.PONG -> Unit
                DiscordOpcode.FRAME -> {
                    val reply = Json.parseToJsonElement(frame.payload.decodeToString()).jsonObject
                    check(reply["evt"]?.jsonPrimitive?.content != "ERROR") { "Discord rejected RPC" }
                    if (matches?.invoke(reply) == true) break
                }
                DiscordOpcode.CLOSE, DiscordOpcode.HANDSHAKE -> error("Discord connection closed")
            }
        }
    }

    suspend fun update(
        state: PlayerState,
        nowMs: Long = System.nanoTime() / 1_000_000L,
        epochNow: Long = System.currentTimeMillis() / 1000L,
    ) {
        receive()
        // Avoid clearing and immediately restoring the activity between two tracks.
        if (state.isBuffering && state.error == null) {
            val since = bufferingSince ?: nowMs.also { bufferingSince = it }
            if (nowMs - since < 1_000) return
        } else {
            bufferingSince = null
        }

        val activity = state.current?.takeIf { state.canShare }?.let {
            Activity(it, state.durationSeconds(it), state.positionRevision)
        }
        if (activity == published) {
            // A disconnected Windows pipe can look like an empty pipe until the next write.
            val last = lastWriteMs ?: nowMs.also { lastWriteMs = it }
            if (nowMs - last >= 30_000) {
                transport.writeFrame(DiscordOpcode.PING, "{}")
                lastWriteMs = nowMs
            }
            return
        }

        val nonce = UUID.randomUUID().toString()
        val payload = discordActivityPayload(nonce, activity?.song, state, epochNow)
        transport.writeFrame(DiscordOpcode.FRAME, payload)
        receive {
            it["cmd"]?.jsonPrimitive?.content == "SET_ACTIVITY" && it["nonce"]?.jsonPrimitive?.content == nonce
        }
        published = activity
        lastWriteMs = nowMs
    }

    suspend fun clear() {
        if (published == null) return
        val payload = discordActivityPayload(UUID.randomUUID().toString(), null, PlayerState(), 0)
        transport.writeFrame(DiscordOpcode.FRAME, payload)
    }
}

const val DEFAULT_DISCORD_APPLICATION_ID = "1581908501893095536"

internal fun effectiveDiscordApplicationId(configured: String): String =
    configured.trim().ifBlank { DEFAULT_DISCORD_APPLICATION_ID }

/** Rich presence via native length-bounded Discord IPC without third-party frameworks. */
object DiscordPresence {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _status = MutableStateFlow("Disabled")
    val status: StateFlow<String> = _status.asStateFlow()
    private var job: Job? = null

    @Synchronized fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            Stores.settings.state
                .map { if (it.discordEnabled) effectiveDiscordApplicationId(it.discordApplicationId) else null }
                .distinctUntilChanged()
                .collectLatest { appId ->
                    if (appId == null) _status.value = "Disabled" else loop(appId)
                }
        }
    }

    @Synchronized fun stop() {
        job?.cancel()
        job = null
        _status.value = "Stopped"
    }

    private suspend fun loop(appId: String) {
        while (currentCoroutineContext().isActive) {
            var connected = false
            try {
                _status.value = "Connecting to Discord..."
                val transport = connectDiscordTransport()
                if (transport == null) {
                    _status.value = "Discord app not found"
                } else transport.use {
                    val session = DiscordSession(it)
                    session.handshake(appId)
                    connected = true
                    _status.value = "Connected"
                    try {
                        while (currentCoroutineContext().isActive) {
                            session.update(Player.state.value)
                            delay(250)
                        }
                    } finally {
                        withContext(NonCancellable) { runCatching { session.clear() } }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _status.value = if (connected) "Disconnected, reconnecting..."
                    else "Handshake rejected (verify Application ID)"
            }
            delay(2500)
        }
    }
}
