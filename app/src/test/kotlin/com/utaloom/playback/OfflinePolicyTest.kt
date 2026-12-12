package com.utaloom.playback

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class OfflinePolicyTest {
    @Test
    fun onlyVideoIdsCanNameDownloads() {
        assertTrue(validDownloadId("aB0_dE-1234"))
        listOf("", "short", "abcdefghijkl", "../abcdefgh", "abcdefghij/", "abcdefghij.", "abcdefghij\n", "ébcdefghijk").forEach {
            assertFalse(it, validDownloadId(it))
        }
    }

    @Test
    fun downloadQualityHasItsOwnValidatedHighDefault() {
        listOf("AUTO", "HIGH", "LOW", "HI_RES").forEach { assertEquals(it, normalizedDownloadQuality(it)) }
        listOf("", "high", "UNKNOWN", " HIGH").forEach { assertEquals("HIGH", normalizedDownloadQuality(it)) }
    }

    @Test
    fun staleWorkerCannotRemoveRestartedTask() {
        val previous = Any()
        val restarted = Any()
        val tasks = mutableMapOf("abcdefghijk" to previous)
        tasks.remove("abcdefghijk")
        tasks["abcdefghijk"] = restarted
        assertFalse(removeCurrentDownload(tasks, "abcdefghijk", previous))
        assertSame(restarted, tasks["abcdefghijk"])
        assertTrue(removeCurrentDownload(tasks, "abcdefghijk", restarted))
        assertTrue(tasks.isEmpty())
        assertFalse(removeCurrentDownload(tasks, "abcdefghijk", restarted))
    }

    @Test
    fun savedPathsCannotGrantAccessToUnrelatedFiles() {
        val root = Files.createTempDirectory("utaloom-download-paths").toFile()
        try {
            val downloads = root.resolve("downloads").apply { mkdir() }
            val valid = downloads.resolve("abcdefghijk.m4a").apply { writeText("music") }
            assertEquals(valid, managedDownloadFile(downloads, "abcdefghijk", valid.absolutePath))
            val flac = downloads.resolve("abcdefghijk.flac")
            assertEquals(flac, managedDownloadFile(downloads, "abcdefghijk", flac.absolutePath))
            listOf(root.resolve("abcdefghijk.m4a"), downloads.resolve("other.m4a"), downloads.resolve("abcdefghijk.part")).forEach {
                assertNull(managedDownloadFile(downloads, "abcdefghijk", it.absolutePath))
            }
            assertNull(managedDownloadFile(downloads, "../abcdefgh", valid.absolutePath))
            assertNull(managedDownloadFile(downloads, "abcdefghijk", "abcdefghijk.m4a"))
            assertNull(managedDownloadFile(downloads, "abcdefghijk", valid.absolutePath + '\u0000'))
            assertEquals("music", valid.readText())
        } finally { root.deleteRecursively() }
    }

    @Test
    fun removalDeletesOnlyManagedFileAndRejectsDirectoriesAndOutsidePaths() {
        val root = Files.createTempDirectory("utaloom-download-remove").toFile()
        try {
            val downloads = root.resolve("downloads").apply { mkdir() }
            val file = downloads.resolve("abcdefghijk.webm").apply { writeText("music") }
            val outside = root.resolve("abcdefghijk.webm").apply { writeText("keep me") }
            rejected { removeManagedDownload(downloads, "abcdefghijk", outside.absolutePath) }
            assertEquals("keep me", outside.readText())
            val directory = downloads.resolve("12345678901.webm").apply { mkdir() }
            directory.resolve("keep.txt").writeText("keep directory")
            rejected { removeManagedDownload(downloads, "12345678901", directory.absolutePath) }
            assertTrue(directory.resolve("keep.txt").isFile)
            removeManagedDownload(downloads, "abcdefghijk", file.absolutePath)
            assertFalse(file.exists())
            removeManagedDownload(downloads, "abcdefghijk", file.absolutePath) // Already missing is safe.
            assertTrue(outside.isFile)
        } finally { root.deleteRecursively() }
    }

    @Test
    fun linkedFileIsNeverDeletedWhenPlatformSupportsSymlinks() {
        val root = Files.createTempDirectory("utaloom-download-symlink").toFile()
        try {
            val downloads = root.resolve("downloads").apply { mkdir() }
            val outside = root.resolve("outside.webm").apply { writeText("keep me") }
            val link = downloads.resolve("abcdefghijk.webm")
            val created = try { Files.createSymbolicLink(link.toPath(), outside.toPath()); true }
            catch (_: java.io.IOException) { false }
            catch (_: UnsupportedOperationException) { false }
            if (created) {
                try {
                    assertNull(managedDownloadFile(downloads, "abcdefghijk", link.absolutePath))
                    rejected { removeManagedDownload(downloads, "abcdefghijk", link.absolutePath) }
                    assertEquals("keep me", outside.readText())
                } finally { Files.deleteIfExists(link.toPath()) }
            }
        } finally { root.deleteRecursively() }
    }

    @Test
    fun rangedResponsesMustMatchRequestedPositionAndDeclaredLength() {
        assertEquals(DownloadRange(0, 99, 100), checkedDownloadRange("bytes 0-99/100", 0, 1023))
        assertEquals(100L, checkedDownloadRange("bytes 0-99/*", 0, 1023).length)
        listOf(null, "bytes 1-99/100", "bytes 0-1024/2000", "bytes 0-99/99", "bytes 99-0/100", "bytes 0-99/overflow", "bytes 0-9223372036854775808/*").forEach { header ->
            rejected { checkedDownloadRange(header, 0, 1023) }
        }
    }

    private fun rejected(block: () -> Unit) {
        try { block(); fail("Unsafe input accepted") }
        catch (_: IllegalArgumentException) { }
        catch (_: IllegalStateException) { }
    }
}
