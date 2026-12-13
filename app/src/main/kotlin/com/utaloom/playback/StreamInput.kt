package com.utaloom.playback

import com.utaloom.data.Stores
import okhttp3.OkHttpClient
import okhttp3.Request
import uk.co.caprica.vlcj.media.callback.DefaultCallbackMedia
import java.io.IOException
import java.util.concurrent.TimeUnit

private val audioHttp = OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS).build()

/** Single seekable media source per VLC player. Reads are bounded even after seeking. */
class StreamInput internal constructor(
    internal val url: String,
    internal val headers: Map<String, String>,
    internal val track: CachedTrack,
    rangeBytes: Long,
) {
    internal val blockSize = rangeBytes.takeIf { it > 0 }?.coerceAtMost(256L * 1024)?.toInt() ?: 256 * 1024

    internal fun fetch(offset: Long): ByteArray {
        val end = minOf(track.size - 1, offset + blockSize - 1)
        val data = ByteArray((end - offset + 1).toInt())
        var pos = offset
        var requests = 0
        while (pos <= end) {
            check(!Stores.settings.value.offlineMode && ++requests <= 8)
            val request = Request.Builder().url(url).apply {
                headers.forEach { (name, value) -> header(name, value) }
                header("Range", "bytes=$pos-$end")
                header("Accept-Encoding", "identity")
            }.build()
            audioHttp.newCall(request).execute().use { response ->
                check(response.code == 206 || (response.code == 200 && pos == 0L && end == track.size - 1))
                val length = if (response.code == 206) {
                    val range = checkedDownloadRange(response.header("Content-Range"), pos, end)
                    check(range.total == null || range.total == track.size)
                    range.length.toInt()
                } else data.size
                val body = response.body.byteStream()
                check(body.readNBytes(data, (pos - offset).toInt(), length) == length && body.read() == -1)
                pos += length
            }
        }
        return data
    }
}

internal class RangeMedia(private val source: StreamInput) : DefaultCallbackMedia(true, 64 * 1024) {
    private val size = source.track.size
    private var position = 0L
    private var offset = -1L
    private var buffer = ByteArray(0)
    private var writer: StreamCache.Writer? = null

    override fun onGetSize() = size

    override fun onOpen(): Boolean {
        position = 0
        offset = -1
        writer = runCatching { streamCache.writer(source.track, source.blockSize) }.getOrNull()
        return true
    }

    override fun onSeek(newPosition: Long): Boolean {
        if (newPosition !in 0..size) return false
        position = newPosition
        return true
    }

    override fun onRead(bytes: ByteArray, length: Int): Int {
        if (position == size) return 0
        val start = position / source.blockSize * source.blockSize
        if (start != offset) {
            buffer = try { source.fetch(start) } catch (e: Exception) {
                throw IOException("Audio range unavailable", e)
            }
            offset = start
            // Disk failures must never make a healthy stream unplayable.
            try { writer?.put(start, buffer) } catch (_: Exception) { onClose() }
        }
        val from = (position - offset).toInt()
        val count = minOf(length, buffer.size - from)
        buffer.copyInto(bytes, 0, from, from + count)
        position += count
        return count
    }

    override fun onClose() {
        runCatching { writer?.close() }
        writer = null
    }
}
