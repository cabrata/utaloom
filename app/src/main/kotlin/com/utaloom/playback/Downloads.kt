package com.utaloom.playback

import com.metrolist.innertubex.extraction.AudioQuality
import com.utaloom.data.Library
import com.utaloom.data.Paths
import com.utaloom.data.Song
import com.utaloom.data.Stores
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.TimeUnit

// ponytail: tasks and progress live in memory; add persisted resume when a background download service exists.
data class ActiveDownload(
    val song: Song,
    val progress: Float? = null,
    val queued: Boolean = true,
    val downloadedBytes: Long = 0,
    val totalBytes: Long? = null,
) {
    val id get() = song.id
    val title get() = song.title
    val boundedProgress get() = progress?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
}

internal fun downloadProgress(downloadedBytes: Long, totalBytes: Long?): Float? =
    totalBytes?.takeIf { it > 0 }?.let { (downloadedBytes.toFloat() / it).coerceIn(0f, 1f) }

data class DownloadStorage(
    val directory: String,
    val downloadedCount: Int,
    val downloadedBytes: Long,
    val folderBytes: Long,
    val usableBytes: Long,
    val totalBytes: Long,
    val unavailableEntries: Int,
    val unreadableFiles: Int,
)

object Downloads {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = OkHttpClient.Builder().followSslRedirects(false).callTimeout(2, TimeUnit.MINUTES).build()
    private val limit = Semaphore(2)
    private class Task(val song: Song, val quality: String) {
        lateinit var job: Job
        var call: Call? = null
    }
    private val tasks = mutableMapOf<String, Task>()
    private val deleting = mutableSetOf<String>()
    private val _progress = MutableStateFlow<Map<String, Float>>(emptyMap())
    val progress = _progress.asStateFlow()
    private val _errors = MutableStateFlow<Map<String, String>>(emptyMap())
    val errors = _errors.asStateFlow()
    private val _activeDownloads = MutableStateFlow<Map<String, ActiveDownload>>(emptyMap())
    val activeDownloads = _activeDownloads.asStateFlow()
    private val _activeSongs = MutableStateFlow<Map<String, Song>>(emptyMap())
    val activeSongs = _activeSongs.asStateFlow()
    private val _removingAll = MutableStateFlow(false)
    val removingAll = _removingAll.asStateFlow()

    init {
        scope.launch {
            Stores.settings.state.map { it.offlineMode }.distinctUntilChanged().collect { offline ->
                if (offline) applyDownloadPreferences()
            }
        }
    }

    /** Also used by playback: reject unsafe paths, directories, empty files and symbolic links. */
    fun downloadedFile(id: String): File? = try {
        Stores.library.value.downloaded[id]?.let { path ->
            managedDownloadFile(Paths.downloads, id, path)?.takeIf { it.isFile && it.length() > 0 }
        }
    } catch (_: Exception) { null }

    fun isDownloaded(id: String): Boolean = downloadedFile(id) != null
    fun clearErrors() { _errors.value = emptyMap() }

    fun applyDownloadPreferences(): Boolean = synchronized(this) {
        Stores.settings.value.offlineMode.also { if (it) tasks.keys.toList().forEach(::cancelLocked) }
    }

    fun download(songs: List<Song>) {
        songs.distinctBy { it.id }.forEach { song ->
            if (!validDownloadId(song.id)) return@forEach
            synchronized(this) {
                if (song.id in tasks) return@forEach
                if (Stores.settings.value.offlineMode || _removingAll.value || song.id in deleting) {
                    _errors.update { it + (song.id to if (Stores.settings.value.offlineMode)
                        "Turn off offline mode to download music." else "Wait for download removal to finish, then retry.") }
                    return@forEach
                }
                val task = Task(song, normalizedDownloadQuality(Stores.settings.value.downloadQuality))
                task.job = scope.launch(start = CoroutineStart.LAZY) {
                    try {
                        limit.withPermit {
                            synchronized(this@Downloads) { checkCurrent(task) }
                            if (!isDownloaded(song.id)) fetch(task)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        synchronized(this@Downloads) {
                            if (tasks[song.id] === task && task.job.isActive && !Stores.settings.value.offlineMode)
                                _errors.update { it + (song.id to "Couldn't download ${song.title}. Check your connection and free space, then retry. Existing files were kept.") }
                        }
                    } finally {
                        synchronized(this@Downloads) {
                            if (removeCurrentDownload(tasks, song.id, task)) removeActive(song.id)
                        }
                    }
                }
                tasks[song.id] = task
                _errors.update { it - song.id }
                _progress.update { it + (song.id to 0f) }
                _activeDownloads.update { it + (song.id to ActiveDownload(song)) }
                _activeSongs.update { it + (song.id to song) }
                task.job.start()
            }
        }
    }

    fun cancel(id: String) = synchronized(this) { cancelLocked(id) }
    fun cancelAll() = synchronized(this) { tasks.keys.toList().forEach(::cancelLocked) }

    private fun cancelLocked(id: String) {
        val task = tasks.remove(id) ?: return
        removeActive(id)
        task.job.cancel()
        task.call?.cancel()
    }

    private fun removeActive(id: String) {
        _progress.update { it - id }
        _activeDownloads.update { it - id }
        _activeSongs.update { it - id }
    }

    // Called under the task lock before a request, state update or final file move.
    private fun checkCurrent(task: Task) {
        task.job.ensureActive()
        if (tasks[task.song.id] !== task || Stores.settings.value.offlineMode) throw CancellationException("Download stopped")
    }

    fun delete(id: String) {
        val path = synchronized(this) {
            if (_removingAll.value || !deleting.add(id)) return
            cancelLocked(id)
            Stores.library.value.downloaded[id]
        }
        scope.launch {
            try {
                if (path != null && Stores.library.value.downloaded[id] == path) {
                    try {
                        removeManagedDownload(Paths.downloads, id, path)
                        forgetRemoved(mapOf(id to path))
                        _errors.update { it - id }
                    } catch (_: Exception) {
                        _errors.update { it + (id to "Couldn't safely remove this download. Its library entry was kept. Check file permissions and retry.") }
                    }
                }
            } finally { synchronized(this@Downloads) { deleting.remove(id) } }
        }
    }

    /** Only registered, validated files are removed. Unrelated files and failed entries stay untouched. */
    fun deleteAll() {
        val saved = synchronized(this) {
            if (_removingAll.value) return
            _removingAll.value = true
            tasks.keys.toList().forEach(::cancelLocked)
            Stores.library.value.downloaded.filterKeys { it !in deleting }
        }
        scope.launch {
            val removed = mutableMapOf<String, String>()
            val failed = mutableMapOf<String, String>()
            try {
                saved.forEach { (id, path) ->
                    if (Stores.library.value.downloaded[id] == path) {
                        try {
                            removeManagedDownload(Paths.downloads, id, path)
                            removed[id] = path
                        } catch (_: Exception) {
                            failed[id] = "Couldn't safely remove a download. Its library entry was kept. Check file permissions and retry."
                        }
                    }
                }
                forgetRemoved(removed)
                _errors.update { (it - removed.keys) + failed }
            } finally { _removingAll.value = false }
        }
    }

    private fun forgetRemoved(removed: Map<String, String>) = Stores.library.update { library ->
        val ids = removed.keys.filter { library.downloaded[it] == removed[it] }.toSet()
        library.copy(downloaded = library.downloaded - ids, downloadedSongs = library.downloadedSongs - ids)
    }

    /** Flat managed folder only, no recursive scan or symlink traversal. Always off the UI thread. */
    suspend fun storageSummary(): DownloadStorage = withContext(Dispatchers.IO) {
        val directory = Paths.downloads
        val saved = Stores.library.value.downloaded
        val registered = saved.mapNotNull { (id, path) -> managedDownloadFile(directory, id, path)?.name }.toSet()
        var folderBytes = 0L
        var downloadedBytes = 0L
        var downloadedCount = 0
        var unreadable = 0
        Files.newDirectoryStream(directory.toPath()).use { files ->
            for (file in files) {
                currentCoroutineContext().ensureActive()
                try {
                    val attributes = Files.readAttributes(file, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
                    if (attributes.isRegularFile) {
                        folderBytes += attributes.size()
                        if (file.fileName.toString() in registered && attributes.size() > 0) {
                            downloadedBytes += attributes.size()
                            downloadedCount++
                        }
                    }
                } catch (_: java.io.IOException) { unreadable++ }
            }
        }
        val disk = Files.getFileStore(directory.toPath())
        DownloadStorage(directory.absolutePath, downloadedCount, downloadedBytes, folderBytes,
            disk.usableSpace, disk.totalSpace, saved.size - downloadedCount, unreadable)
    }

    private suspend fun fetch(task: Task) {
        val song = task.song
        synchronized(this) {
            checkCurrent(task)
            _activeDownloads.update { it + (song.id to ActiveDownload(song, queued = false)) }
        }
        // A playlist cannot be saved as audio. Only direct FLAC from servers allowing downloads qualifies.
        val preferFlac = task.quality == "HI_RES"
        if (preferFlac) {
            val flac = MusicAddons.resolve(song.id, Stores.settings.value.musicAddons, song.title, song.artists,
                song.duration, atmos = false, forDownload = true, quality = StreamQuality.HI_RES)
            if (flac != null) {
                try {
                    saveAudio(task, flac.url, "flac")
                    return
                } catch (e: CancellationException) {
                    throw e
                } catch (_: java.io.IOException) {
                    // An expired link or a mislabeled file can still fall back to YouTube.
                }
            }
        }
        currentCoroutineContext().ensureActive()
        synchronized(this) { checkCurrent(task) }
        val quality = if (preferFlac) AudioQuality.HIGH else AudioQuality.valueOf(task.quality)
        val stream = StreamResolver.resolve(song.id, quality, allowBoundedRange = true)
        val ext = if (stream.mimeType?.contains("mp4") == true) "m4a" else "webm"
        saveAudio(task, stream.audioUrl, ext, stream.headers, stream.contentLengthBytes, stream.rangeChunkSizeBytes)
    }

    private suspend fun saveAudio(
        task: Task, url: String, ext: String, headers: Map<String, String> = emptyMap(),
        contentLength: Long? = null, rangeChunkSize: Long = 1L shl 20,
    ) {
        currentCoroutineContext().ensureActive()
        val song = task.song
        val directory = Paths.downloads
        val target = directory.resolve("${song.id}.$ext")
        // Unique partial file prevents a cancelled worker from deleting a restarted download's bytes.
        val tmp = Files.createTempFile(directory.toPath(), "${song.id}-", ".part")
        var total = contentLength?.takeIf { it > 0 }
        val chunk = rangeChunkSize.takeIf { it > 0 }?.coerceAtMost(1L shl 20) ?: (1L shl 20)
        var pos = 0L
        var lastProgressAt = 0L
        try {
            Files.newOutputStream(tmp).use { out ->
                while (total == null || pos < total) {
                    currentCoroutineContext().ensureActive()
                    check(pos <= Long.MAX_VALUE - chunk) { "Download is too large" }
                    val end = minOf(pos + chunk, total ?: Long.MAX_VALUE) - 1
                    val req = Request.Builder().url(url).apply {
                        headers.forEach { (k, v) -> header(k, v) }
                        header("Range", "bytes=$pos-$end")
                    }.build()
                    val call = http.newCall(req)
                    synchronized(this) { checkCurrent(task); task.call = call }
                    var wholeResponse = false
                    val read = try {
                        call.execute().use { response ->
                            if (response.code == 416 && total == null && pos > 0) {
                                check(response.header("Content-Range") == "bytes */$pos") { "Invalid download length" }
                                total = pos
                                return@use 0L
                            }
                            if (response.code != 206 && (response.code != 200 || pos != 0L)) {
                                throw java.io.IOException("Invalid ranged response (${response.code})")
                            }
                            val expected = if (response.code == 206) {
                                val range = checkedDownloadRange(response.header("Content-Range"), pos, end)
                                range.total?.let { length ->
                                    check(total == null || total == length) { "Download length changed" }
                                    total = length
                                }
                                range.length
                            } else {
                                wholeResponse = true
                                response.body.contentLength().takeIf { it > 0 }?.let { length ->
                                    check(total == null || total == length) { "Download length changed" }
                                    total = length
                                }
                                total
                            }
                            var received = 0L
                            val buffer = ByteArray(64 * 1024)
                            response.body.byteStream().use { input ->
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    if (Stores.settings.value.offlineMode) throw CancellationException("Offline mode")
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    check(received <= Long.MAX_VALUE - count && (expected == null || count <= expected - received)) { "Response exceeds download length" }
                                    out.write(buffer, 0, count)
                                    received += count
                                    val now = System.nanoTime()
                                    if (now - lastProgressAt >= 100_000_000L) {
                                        synchronized(this@Downloads) {
                                            checkCurrent(task)
                                            val progress = downloadProgress(pos + received, total)
                                            _progress.update { it + (song.id to (progress ?: 0f)) }
                                            _activeDownloads.update { it + (song.id to ActiveDownload(song, progress, false, pos + received, total)) }
                                        }
                                        lastProgressAt = now
                                    }
                                }
                            }
                            check(received > 0 && (expected == null || received == expected)) { "Incomplete response" }
                            received
                        }
                    } finally { synchronized(this) { if (task.call === call) task.call = null } }
                    pos += read
                    if (wholeResponse) { total = pos; break }
                }
            }
            check(pos > 0 && total == pos) { "Incomplete download" }
            if (ext == "flac" && readFlacStreamInfo(tmp.toFile()) == null) throw java.io.IOException("Invalid FLAC header")
            synchronized(this) {
                checkCurrent(task)
                // Never overwrite an unrelated/orphaned file; the user can remove it explicitly.
                Files.move(tmp, target.toPath())
                Library.setDownloaded(song.id, target.absolutePath, song)
            }
        } finally { Files.deleteIfExists(tmp) }
    }
}
