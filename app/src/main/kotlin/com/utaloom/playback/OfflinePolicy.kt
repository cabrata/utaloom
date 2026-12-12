package com.utaloom.playback

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes

private val downloadIdPattern = Regex("[A-Za-z0-9_-]{11}")
private val downloadRangePattern = Regex("bytes (\\d+)-(\\d+)/(\\d+|\\*)")

internal fun validDownloadId(id: String): Boolean = downloadIdPattern.matches(id)

internal fun normalizedDownloadQuality(value: String): String =
    value.takeIf { it in setOf("AUTO", "HIGH", "LOW", "HI_RES") } ?: "HIGH"

/** RFC 9639 §8.2. Read the fixed STREAMINFO header only, never trust the file extension or a provider label. */
internal fun readFlacStreamInfo(file: File): PlayedAudio? {
    if (file.length() <= 42) return null
    val bytes = try {
        Files.newInputStream(file.toPath(), NOFOLLOW_LINKS).use { it.readNBytes(42) }
    } catch (_: IOException) {
        return null
    }
    if (bytes.size != 42) return null
    val header = ByteBuffer.wrap(bytes)
    if (header.int != 0x664C6143 || (header.int and Int.MAX_VALUE) != 34) return null
    val minBlock = header.short.toInt() and 0xffff
    val maxBlock = header.short.toInt() and 0xffff
    if (minBlock < 16 || maxBlock < minBlock) return null
    val format = header.getInt(18)
    val sampleRate = format ushr 12
    val channels = ((format ushr 9) and 7) + 1
    val depth = ((format ushr 4) and 31) + 1
    if (sampleRate == 0 || depth < 4) return null
    return PlayedAudio(bitDepth = depth, sampleRateHz = sampleRate, mimeType = "flac", channels = channels)
}

/** A stale worker must not remove the replacement worker's state. Call under the task lock. */
internal fun <T : Any> removeCurrentDownload(tasks: MutableMap<String, T>, id: String, task: T): Boolean =
    tasks[id] === task && tasks.remove(id) === task

/** Saved library paths are input, not permission to read or delete arbitrary files. */
internal fun managedDownloadFile(directory: File, id: String, savedPath: String): File? {
    if (!validDownloadId(id)) return null
    return try {
        val file = File(savedPath)
        if (!file.isAbsolute) return null
        val normalized = file.toPath().normalize().toFile()
        if (normalized.name !in listOf("$id.m4a", "$id.webm", "$id.flac") ||
            normalized.parentFile?.canonicalFile != directory.canonicalFile ||
            Files.isSymbolicLink(normalized.toPath())
        ) null else normalized
    } catch (_: Exception) {
        null
    }
}

internal fun removeManagedDownload(directory: File, id: String, savedPath: String) {
    val file = requireNotNull(managedDownloadFile(directory, id, savedPath)) { "Not a managed download" }
    val attributes = try {
        Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS)
    } catch (_: NoSuchFileException) {
        return
    }
    check(attributes.isRegularFile) { "Not a downloaded file" }
    Files.deleteIfExists(file.toPath())
}

internal data class DownloadRange(val start: Long, val end: Long, val total: Long?) {
    val length get() = end - start + 1
}

internal fun checkedDownloadRange(header: String?, start: Long, end: Long): DownloadRange {
    val match = requireNotNull(downloadRangePattern.matchEntire(header.orEmpty())) { "Invalid Content-Range" }
    val from = requireNotNull(match.groupValues[1].toLongOrNull())
    val to = requireNotNull(match.groupValues[2].toLongOrNull())
    val total = if (match.groupValues[3] == "*") null else requireNotNull(match.groupValues[3].toLongOrNull())
    require(from == start && to in from..end && to < Long.MAX_VALUE && (total == null || total > to)) { "Mismatched Content-Range" }
    return DownloadRange(from, to, total)
}
