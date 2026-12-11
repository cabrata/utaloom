package com.utaloom.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.serialization.json.Json

class AccountSyncTest {
    private val first = Song("abcdefghijk", "Local title", listOf("Artist"))
    private val second = Song("lmnopqrstuv", "Remote title", listOf("Other artist"))
    private val third = Song("1234567890_", "Third title", listOf("Artist"))

    @Test
    fun writeConsentDefaultsOffAndFingerprintsDoNotContainCredentials() {
        assertFalse(Settings().syncAccountLikes)
        assertNull(accountSyncFingerprint(Settings(cookie = "")))
        val settings = Settings(cookie = "SAPISID=private-cookie", accountEmail = "person@example.test")
        val fingerprint = accountSyncFingerprint(settings)!!
        assertTrue(fingerprint.matches(Regex("[a-f0-9]{64}")))
        assertFalse(fingerprint.contains("private-cookie"))
        assertEquals(fingerprint, accountSyncFingerprint(settings.copy(volume = 10, syncAccountLikes = true)))
        assertNotEquals(fingerprint, accountSyncFingerprint(settings.copy(cookie = "SAPISID=rotated")))
        assertNotEquals(fingerprint, accountSyncFingerprint(settings.copy(dataSyncId = "other-profile")))
        assertNotEquals(fingerprint, accountSyncFingerprint(settings.copy(accountEmail = "other@example.test")))
        assertNotEquals(fingerprint, accountSyncFingerprint(settings, "1"))
    }

    @Test
    fun pendingChangesCoalesceOnlyWithinOneAccount() {
        val initial = PendingAccountLike("account-a", first.id, true, "1")
        val other = initial.copy(account = "account-b", revision = "2")
        val unlike = initial.copy(desired = false, revision = "3")
        val queue = PendingAccountLikes().enqueue(initial).enqueue(other).enqueue(unlike)
        assertEquals(listOf(other, unlike), queue.changes)
        assertEquals(listOf(other), queue.acknowledge(unlike).changes)
    }

    @Test
    fun persistedQueueKeepsAccountSpecificConsentAndContainsNoRawCredentials() {
        val account = accountSyncFingerprint(Settings(cookie = "SAPISID=private-cookie"))!!
        val change = PendingAccountLike(account, first.id, true, "revision")
        val queue = PendingAccountLikes(consentedAccount = account).enqueue(change)
        val text = Json.encodeToString(PendingAccountLikes.serializer(), queue)
        assertFalse(text.contains("SAPISID"))
        assertFalse(text.contains("private-cookie"))
        assertEquals(queue, Json.decodeFromString(PendingAccountLikes.serializer(), text))
        assertEquals(account, queue.acknowledge(change).consentedAccount)
    }

    @Test
    fun fullQueueRejectsNewIntentWithoutEvictingAnyAccountAndAllowsExistingSongUpdates() {
        val entries = (0 until MAX_PENDING_ACCOUNT_LIKES).map { PendingAccountLike("account", "song-$it", true, it.toString()) }
        val full = PendingAccountLikes(entries)
        try {
            full.enqueue(PendingAccountLike("other-account", first.id, false, "new"))
            throw AssertionError("Full queue silently accepted new intent")
        } catch (_: IllegalStateException) { }
        assertEquals(entries, full.changes)
        val updated = entries.first().copy(desired = false, revision = "replacement")
        val result = full.enqueue(updated)
        assertEquals(MAX_PENDING_ACCOUNT_LIKES, result.changes.size)
        assertEquals(updated, result.changes.last())
        assertEquals(entries.drop(1), result.changes.dropLast(1))
    }

    @Test
    fun oldLikeResponseCannotAcknowledgeNewerLikeUnlikeLikeSequence() {
        val initial = PendingAccountLike("account", first.id, true, "first")
        val newer = initial.copy(revision = "newer")
        val queue = PendingAccountLikes().enqueue(initial).enqueue(initial.copy(desired = false, revision = "unlike")).enqueue(newer)
        assertEquals(listOf(newer), queue.acknowledge(initial).changes)
    }

    @Test
    fun remoteImportAddsOnlyMissingSongsAndPreservesLocalMetadataAndAllOtherData() {
        val local = LibraryState(liked = listOf(first), history = listOf(third),
            playlists = listOf(LocalPlaylist("LP1", "Keep me", listOf(third))), downloaded = mapOf(first.id to "local-file"))
        val result = mergeAccountLikes(local, listOf(first.copy(title = "Remote rename"), second, second), setOf(first.id), emptySet())
        assertEquals(local.copy(liked = listOf(first, second)), result)
        assertEquals(local, mergeAccountLikes(local, emptyList(), setOf(first.id), emptySet()))
    }

    @Test
    fun likesRemovedWhileReadingAndPendingUnlikesAreNotReadded() {
        val local = LibraryState(liked = listOf(third))
        val result = mergeAccountLikes(local, listOf(first, second, third), setOf(first.id), setOf(second.id))
        assertEquals(listOf(third), result.liked)
    }

    @Test
    fun invalidRemoteSongsCannotEnterLocalLikes() {
        val result = mergeAccountLikes(LibraryState(), listOf(first.copy(id = "invalid"), second.copy(title = " "), third), emptySet(), emptySet())
        assertEquals(listOf(third), result.liked)
    }

    @Test
    fun bookmarksMergeWithoutDeletingOrReplacingLocalCollections() {
        val playlist = SavedRef("PL1", "Local playlist")
        val album = SavedRef("MPRE1", "Local album", playlistId = "OLA1")
        val artist = SavedRef("UC1", "Local artist")
        val local = LibraryState(savedPlaylists = listOf(playlist), savedAlbums = listOf(album), savedArtists = listOf(artist), liked = listOf(first))
        val nextPlaylist = SavedRef("PL2", "New playlist")
        val nextAlbum = SavedRef("MPRE2", "New album", playlistId = "OLA2")
        val nextArtist = SavedRef("UC2", "New artist")
        val result = mergeAccountCollections(local, AccountCollections(
            listOf(playlist.copy(title = "Remote rename"), nextPlaylist, nextPlaylist, SavedRef("", "Bad")),
            listOf(nextAlbum), listOf(nextArtist, SavedRef("UC3", " ")),
        ))
        assertEquals(local.copy(savedPlaylists = listOf(playlist, nextPlaylist), savedAlbums = listOf(album, nextAlbum), savedArtists = listOf(artist, nextArtist)), result)
    }

    @Test
    fun paginationChecksSessionBeforeAndAfterEveryPage() = runBlocking {
        var guards = 0
        val requested = mutableListOf<String>()
        val result = readAccountSyncPages({ guards++ }, { AccountSyncPage(listOf(1, 2), "next") }, { token ->
            requested += token
            AccountSyncPage(listOf(3), null)
        })
        assertEquals(listOf(1, 2, 3), result)
        assertEquals(listOf("next"), requested)
        assertEquals(4, guards)
    }

    @Test
    fun accountSwitchDiscardsFetchResultBeforeItCanMerge() = runBlocking {
        var active = true
        var merged = false
        try {
            readAccountSyncPages({ if (!active) throw CancellationException() }, {
                active = false
                AccountSyncPage(listOf(first), null)
            }, { error("No continuation expected") })
            merged = true
        } catch (_: CancellationException) { }
        assertFalse(merged)
    }

    @Test
    fun partialFailureNeverReturnsPartialListForMerge() = runBlocking {
        var merged = false
        try {
            readAccountSyncPages({}, { AccountSyncPage(listOf(first), "page-2") }, { throw IllegalStateException("Fetch failed") })
            merged = true
        } catch (_: IllegalStateException) { }
        assertFalse(merged)
    }

    @Test
    fun repeatedContinuationStopsRatherThanClaimingImportComplete() = runBlocking {
        var requests = 0
        try {
            readAccountSyncPages({}, { AccountSyncPage(listOf(first), "repeated") }, {
                requests++
                AccountSyncPage(listOf(second), "repeated")
            })
            throw AssertionError("Repeated continuation was accepted")
        } catch (_: IllegalStateException) { }
        assertEquals(1, requests)
    }

    @Test
    fun paginationHasFiniteRequestBound() = runBlocking {
        var requests = 0
        try {
            readAccountSyncPages({}, { AccountSyncPage(emptyList<Int>(), "0") }, {
                requests++
                AccountSyncPage(emptyList(), requests.toString())
            })
            throw AssertionError("Unbounded continuation was accepted")
        } catch (_: IllegalStateException) { }
        assertEquals(50, requests)
    }

    @Test
    fun cancellationNeverFetchesContinuationOrReturnsPartialList() = runBlocking {
        var continuationRequested = false
        try {
            readAccountSyncPages({}, { throw CancellationException() }, {
                continuationRequested = true
                AccountSyncPage(listOf(first), null)
            })
            throw AssertionError("Cancellation was swallowed")
        } catch (_: CancellationException) { }
        assertFalse(continuationRequested)
    }
}
