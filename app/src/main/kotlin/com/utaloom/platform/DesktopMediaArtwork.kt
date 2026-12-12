package com.utaloom.platform

import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.toBitmap
import com.utaloom.data.Paths
import java.io.File
import java.net.URI
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

/** Small local cover files that both system media integrations can read without fetching remotely. */
internal object DesktopMediaArtwork {
    private const val SIZE = 384
    private const val MAX_FILES = 48
    private val directory get() = Paths.dir.resolve("system-media-art")

    private fun cacheName(url: String) = MessageDigest.getInstance("SHA-256")
        .digest(url.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 0xff) } + ".png"

    fun remoteUrl(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        return url.takeIf {
            (uri.scheme.equals("https", true) || uri.scheme.equals("http", true))
                && uri.host != null && uri.userInfo == null
        }
    }

    private fun source(url: String): Any? {
        remoteUrl(url)?.let { return it }
        // The app also supports absolute local thumbnails, e.g. for local playback.
        val file = if (url.startsWith("file:", ignoreCase = true)) {
            runCatching { File(URI(url)) }.getOrNull()
        } else File(url).takeIf { it.isAbsolute && !url.startsWith("\\\\") }
        // Only app-managed files are eligible for publication to the system media service.
        val root = Paths.dir.toPath().toRealPath()
        return file?.toPath()?.toRealPath()?.takeIf { it.startsWith(root) && Files.isRegularFile(it) }?.toFile()
    }

    fun cached(url: String, directory: File = this.directory): File? {
        if (url.isBlank() || url.length > 8192) return null
        return directory.resolve(cacheName(url)).takeIf { it.isFile && it.length() > 0 }
    }

    suspend fun get(url: String, offline: Boolean, directory: File = this.directory): File? =
        withContext(Dispatchers.IO) {
            if (url.isBlank() || url.length > 8192) return@withContext null
            try {
                cached(url, directory)?.let { return@withContext it }
                val data = source(url) ?: return@withContext null
                val context = PlatformContext.INSTANCE
                val request = ImageRequest.Builder(context).data(data).size(SIZE)
                    .apply { if (offline) networkCachePolicy(CachePolicy.DISABLED) }.build()
                val art = SingletonImageLoader.get(context).execute(request).image ?: return@withContext null
                val bytes = Image.makeFromBitmap(art.toBitmap()).use { bitmap ->
                    bitmap.encodeToData(EncodedImageFormat.PNG)?.use { it.bytes }
                } ?: return@withContext null
                ensureActive()
                directory.mkdirs()
                val target = directory.resolve(cacheName(url)).toPath()
                val temporary = Files.createTempFile(directory.toPath(), "cover-", ".tmp")
                try {
                    Files.write(temporary, bytes)
                    try {
                        Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                    } catch (_: AtomicMoveNotSupportedException) {
                        Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING)
                    }
                } finally {
                    Files.deleteIfExists(temporary)
                }
                directory.listFiles { file -> file.name.endsWith(".png") && file.isFile }
                    ?.filterNot { it.toPath() == target }?.sortedByDescending { it.lastModified() }
                    ?.drop(MAX_FILES - 1)?.forEach { it.delete() }
                target.toFile()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // OS media controls should still work when an image fails or the cache cannot be written.
                null
            }
        }
}