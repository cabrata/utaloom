package com.utaloom.playback

import com.utaloom.data.Paths
import com.utaloom.data.Settings
import com.utaloom.data.Song
import com.utaloom.data.Stores
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.BitSet

/** Never persist a stream URL or HTTP headers. A different account or rendition has its own cache. */
internal fun cacheOwner(settings: Settings): String {
    val identity = settings.accountEmail ?: settings.dataSyncId ?: settings.accountName ?: "guest"
    return MessageDigest.getInstance("SHA-256").digest(identity.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
}

@Serializable
internal data class CachedTrack(
    val song: Song,
    val owner: String,
    val quality: String,
    val size: Long,
    val loudnessDb: Double?,
) {
    val key get() = "${owner}_${song.id}_$quality"
}

internal val streamCache by lazy { StreamCache(Paths.dir.resolve("stream-cache")) { Stores.settings.value.streamCacheMb } }

internal class StreamCache(private val dir: File, private val limitMb: () -> Int) {
    private val _tracks = MutableStateFlow<List<CachedTrack>>(emptyList())
    val tracks = _tracks.asStateFlow()
    private var revision = 0L
    private val validKey = Regex("[0-9a-f]{24}_[a-zA-Z0-9_-]{11}_[A-Z_]{1,20}")
    private val limit get() = limitMb().coerceIn(0, 4096) * 1024L * 1024L
    private fun audio(key: String) = dir.resolve("$key.audio")
    private fun info(key: String) = dir.resolve("$key.json")
    private fun valid(track: CachedTrack) = validKey.matches(track.key) && track.size > 0 &&
        Files.isRegularFile(audio(track.key).toPath(), NOFOLLOW_LINKS) && audio(track.key).length() == track.size

    init {
        val files = dir.listFiles().orEmpty()
        _tracks.value = files.mapNotNull { file ->
            if (file.extension != "json" || !validKey.matches(file.nameWithoutExtension)) return@mapNotNull null
            runCatching {
                val t = Json.decodeFromString<CachedTrack>(file.readText())
                t.takeIf { it.key == file.nameWithoutExtension && valid(it) }
            }.getOrNull()
        }.sortedByDescending { audio(it.key).lastModified() }
        val keys = _tracks.value.map { it.key }.toSet()
        files.filter { (it.extension == "part" && it.name.startsWith("stream-")) ||
            (it.extension in listOf("audio", "json") && validKey.matches(it.nameWithoutExtension) && it.nameWithoutExtension !in keys)
        }.forEach { it.delete() }
        trim()
    }

    @Synchronized
    fun lookup(id: String, owner: String, quality: String, offline: Boolean): Pair<File, CachedTrack>? {
        if (limit == 0L) return null
        val matches = tracks.value.filter { it.song.id == id && it.owner == owner && valid(it) }
        val track = matches.firstOrNull { it.quality == quality } ?: matches.firstOrNull()?.takeIf { offline } ?: return null
        val file = audio(track.key)
        file.setLastModified(System.currentTimeMillis())
        _tracks.value = listOf(track) + (tracks.value - track)
        return file to track
    }

    @Synchronized
    fun trim(clear: Boolean = false) {
        if (clear) revision++
        var remaining = if (clear) 0L else limit
        _tracks.value = tracks.value.filter {
            if (it.size <= remaining) {
                remaining -= it.size
                true
            } else {
                info(it.key).delete()
                audio(it.key).delete()
                false
            }
        }
    }

    @Synchronized
    fun writer(track: CachedTrack, chunk: Int): Writer? {
        if (track.size !in 1..limit || !validKey.matches(track.key)) return null
        dir.mkdirs()
        return Writer(track, chunk, revision)
    }

    /** A seek to the end must not promote a sparse file. Only publish after every block is verified. */
    inner class Writer(private val track: CachedTrack, private val chunk: Int, private val version: Long) : AutoCloseable {
        private val tmp = File.createTempFile("stream-", ".part", dir)
        private val file = RandomAccessFile(tmp, "rw")
        private val blocks = BitSet()
        private var closed = false

        fun put(offset: Long, bytes: ByteArray) {
            if (closed) return
            require(offset in 0 until track.size && offset % chunk == 0L && bytes.size.toLong() == minOf(track.size - offset, chunk.toLong()))
            file.seek(offset)
            file.write(bytes)
            blocks.set((offset / chunk).toInt())
            if (blocks.nextClearBit(0).toLong() * chunk < track.size) return
            file.close()
            closed = true
            synchronized(this@StreamCache) {
                try {
                    if (version != revision || track.size > limit) return
                    Files.move(tmp.toPath(), audio(track.key).toPath(), StandardCopyOption.REPLACE_EXISTING)
                    info(track.key).writeText(Json.encodeToString(CachedTrack.serializer(), track))
                    _tracks.value = listOf(track) + tracks.value.filterNot { it.key == track.key }
                    trim()
                } finally { tmp.delete() }
            }
        }

        override fun close() {
            if (!closed) {
                closed = true
                try { file.close() } finally { tmp.delete() }
            }
        }
    }
}
