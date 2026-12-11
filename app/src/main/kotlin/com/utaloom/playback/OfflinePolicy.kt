package com.utaloom.playback

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes

private val downloadIdPattern = Regex("[A-Za-z0-9_-]{11}")
private val downloadRangePattern = Regex("bytes (\\d+)-(\\d+)/(\\d+|\\*)")

internal fun validDownloadId(id: String): Boolean = downloadIdPattern.matches(id)

internal fun normalizedDownloadQuality(value: String): String =
    value.takeIf { it in setOf("AUTO", "HIGH", "LOW") } ?: "HIGH"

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
        if (normalized.name !in listOf("$id.m4a", "$id.webm") ||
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
