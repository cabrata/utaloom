package com.utaloom.playback

import com.utaloom.data.Library
import com.utaloom.data.Paths
import com.utaloom.data.Song
import com.utaloom.data.Stores
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class DownloadsPolicyTest {
    private val songs = listOf(
        Song("POLICYTEST1", "Policy test one", listOf("Test")),
        Song("POLICYTEST2", "Policy test two", listOf("Test")),
        Song("POLICYTEST3", "Policy test three", listOf("Test")),
    )

    @Test
    fun offlineRejectsNewTasksWithoutChangingActiveState() = isolated {
        Stores.settings.update { it.copy(offlineMode = true) }
        Downloads.download(songs)
        assertTrue(Downloads.activeDownloads.value.isEmpty())
        assertTrue(Downloads.activeSongs.value.isEmpty())
        assertTrue(Downloads.progress.value.isEmpty())
        assertEquals(songs.map { it.id }.toSet(), Downloads.errors.value.keys)
    }

    @Test
    fun queuedCancellationRemovesEveryPublicActiveStateImmediately() = isolated {
        // Hold the worker lock so no resolver or HTTP request can start in this test.
        synchronized(Downloads) {
            Stores.settings.update { it.copy(offlineMode = false) }
            Downloads.download(songs + songs.first())
            assertEquals(3, Downloads.activeDownloads.value.size)
            assertEquals(songs.first(), Downloads.activeSongs.value[songs.first().id])
            assertTrue(Downloads.activeDownloads.value.getValue(songs.first().id).queued)
            Downloads.cancel(songs.first().id)
            assertFalse(songs.first().id in Downloads.activeDownloads.value)
            assertFalse(songs.first().id in Downloads.activeSongs.value)
            assertFalse(songs.first().id in Downloads.progress.value)
            Downloads.download(listOf(songs.first()))
            assertEquals(3, Downloads.activeDownloads.value.size)
            Downloads.cancelAll()
            assertTrue(Downloads.activeDownloads.value.isEmpty())
            assertTrue(Downloads.activeSongs.value.isEmpty())
            assertTrue(Downloads.progress.value.isEmpty())
        }
    }

    @Test
    fun applyingOfflinePreferenceCancelsQueuedWorkSynchronously() = isolated {
        synchronized(Downloads) {
            Stores.settings.update { it.copy(offlineMode = false) }
            Downloads.download(songs)
            Stores.settings.update { it.copy(offlineMode = true) }
            assertTrue(Downloads.applyDownloadPreferences())
            assertTrue(Downloads.activeDownloads.value.isEmpty())
            assertTrue(Downloads.activeSongs.value.isEmpty())
            assertTrue(Downloads.progress.value.isEmpty())
        }
    }

    @Test
    fun downloadedFileRequiresManagedNonemptyMusicAndRemovalPreservesOtherLibraryData() = isolated {
        val song = songs.first()
        val file = Paths.downloads.resolve("${song.id}.webm")
        check(!file.exists()) { "Test download already exists" }
        val library = Stores.library.value
        try {
            Library.setDownloaded(song.id, file.absolutePath, song)
            assertNull(Downloads.downloadedFile(song.id))
            file.writeBytes(byteArrayOf())
            assertNull(Downloads.downloadedFile(song.id))
            file.writeText("test music")
            assertEquals(file, Downloads.downloadedFile(song.id))
            Downloads.delete(song.id)
            await { song.id !in Stores.library.value.downloaded }
            assertFalse(file.exists())
            assertEquals(library.liked, Stores.library.value.liked)
            assertEquals(library.playlists, Stores.library.value.playlists)
            assertEquals(library.history, Stores.library.value.history)
        } finally {
            file.delete()
            Stores.library.update { library }
        }
    }

    @Test
    fun removalOfUnrelatedPathKeepsFileAndLibraryEntry() = isolated {
        val outside = java.nio.file.Files.createTempFile("utaloom-unrelated-download", ".webm").toFile()
        val library = Stores.library.value
        val song = songs.last()
        try {
            outside.writeText("keep music")
            Library.setDownloaded(song.id, outside.absolutePath, song)
            assertNull(Downloads.downloadedFile(song.id))
            Downloads.delete(song.id)
            await { song.id in Downloads.errors.value }
            assertEquals("keep music", outside.readText())
            assertEquals(outside.absolutePath, Stores.library.value.downloaded[song.id])
        } finally {
            outside.delete()
            Stores.library.update { library }
        }
    }

    @Test
    fun bulkRemovalOnlyDeletesRegisteredMusicAndStorageUsesRealFolder() = isolated {
        val library = Stores.library.value
        val first = Paths.downloads.resolve("${songs[0].id}.webm")
        val second = Paths.downloads.resolve("${songs[1].id}.m4a")
        val unrelated = java.nio.file.Files.createTempFile(Paths.downloads.toPath(), "keep-unregistered-", ".txt").toFile()
        check(!first.exists() && !second.exists()) { "Test downloads already exist" }
        try {
            first.writeText("first")
            second.writeText("second")
            unrelated.writeText("keep me")
            Stores.library.update { it.copy(downloaded = mapOf(songs[0].id to first.absolutePath, songs[1].id to second.absolutePath),
                downloadedSongs = songs.take(2).associateBy { song -> song.id }) }
            val summary = runBlocking { Downloads.storageSummary() }
            assertEquals(Paths.downloads.absolutePath, summary.directory)
            assertEquals(2, summary.downloadedCount)
            assertEquals(first.length() + second.length(), summary.downloadedBytes)
            assertTrue(summary.folderBytes >= summary.downloadedBytes + unrelated.length())
            assertTrue(summary.totalBytes > 0)
            Downloads.deleteAll()
            await { !Downloads.removingAll.value }
            assertTrue(Stores.library.value.downloaded.isEmpty())
            assertTrue(Stores.library.value.downloadedSongs.isEmpty())
            assertFalse(first.exists())
            assertFalse(second.exists())
            assertEquals("keep me", unrelated.readText())
            assertEquals(library.liked, Stores.library.value.liked)
            assertEquals(library.playlists, Stores.library.value.playlists)
        } finally {
            first.delete(); second.delete(); unrelated.delete()
            Stores.library.update { library }
        }
    }

    private fun await(predicate: () -> Boolean) = runBlocking {
        withTimeout(5_000) { while (!predicate()) delay(10) }
    }

    private fun isolated(block: () -> Unit) {
        val previous = Stores.settings.value
        Downloads.cancelAll()
        Downloads.clearErrors()
        try { block() }
        finally {
            Downloads.cancelAll()
            Downloads.clearErrors()
            Stores.settings.update { previous }
        }
    }
}
