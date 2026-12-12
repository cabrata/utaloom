package com.utaloom.data

import com.utaloom.innertube.YouTube
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.net.URLClassLoader
import java.nio.file.Files
import java.util.concurrent.TimeUnit

class SavedAccountsTest {
    @Test
    fun roundtripKeepsProfilesAndAuthUserWithoutExposingCredentialsInDiagnostics() {
        val accounts = listOf(firstSavedAccount, secondSavedAccount)
        assertEquals(accounts, decodeSavedAccounts(encodeSavedAccounts(accounts)))
        assertEquals(firstSavedAccount.id, firstSavedAccount.copy(cookie = "SAPISID=rotated").id)
        assertNotEquals(firstSavedAccount.id, secondSavedAccount.id)
        assertEquals(listOf(firstSavedAccount), decodeSavedAccounts(encodeSavedAccounts(listOf(firstSavedAccount)).replace("\"authUser\":2", "\"authUser\":2,\"futureField\":true")))
        assertFalse(firstSavedAccount.toString().contains(firstSavedAccount.cookie))
        assertFalse(firstSavedAccount.toString().contains(firstSavedAccount.visitorData))
        val failure = assertThrows(IllegalArgumentException::class.java) {
            decodeSavedAccounts("[{\"cookie\":\"SAPISID=malformed-private-value\",bad]")
        }
        assertFalse(failure.stackTraceToString().contains("malformed-private-value"))
    }

    @Test
    fun cookieValidationChecksHeaderControlsUtf8BytesAndNonemptySapValue() {
        listOf("SAPISID=ok", "__Secure-3PAPISID=ok", "other=1; SAPISID=ok; other=2").forEach {
            assertNull(savedAccountCookieError(it))
        }
        listOf("", " ", "SID=not-sap", "SAPISID= ", "SAPISID=", "XSAPISID=wrong-key", "SAPISID=ok\r\nInjected=header", "SAPISID=ok\t", "SAPISID=ok\u0000", "SAPISID=" + "é".repeat(8192)).forEach {
            assertNotNull(savedAccountCookieError(it))
        }
        assertNull(savedAccountCookieError("SAPISID=" + "x".repeat(16_384 - 8)))
        assertNotNull(savedAccountCookieError("SAPISID=" + "x".repeat(16_384 - 7)))
    }

    @Test
    fun invalidFieldsAndIdentityNeverReachSavedState() {
        val invalid = listOf(
            firstSavedAccount.copy(cookie = "SID=missing-sap"),
            firstSavedAccount.copy(authUser = -1),
            firstSavedAccount.copy(authUser = 100),
            firstSavedAccount.copy(visitorData = "v".repeat(4097)),
            firstSavedAccount.copy(dataSyncId = "d".repeat(4097)),
            firstSavedAccount.copy(name = "n".repeat(513)),
            firstSavedAccount.copy(email = "e".repeat(1025)),
            firstSavedAccount.copy(avatar = "a".repeat(4097)),
            firstSavedAccount.copy(name = "name\nprivate-value"),
            firstSavedAccount.copy(email = "email\tprivate-value"),
            firstSavedAccount.copy(dataSyncId = "", name = " ", email = " "),
        )
        invalid.forEach { account ->
            assertThrows(IllegalArgumentException::class.java) { validateSavedAccount(account) }
            assertThrows(IllegalArgumentException::class.java) { encodeSavedAccounts(listOf(account)) }
            val untrusted = Json.encodeToString(SavedAccount.serializer(), account)
            assertThrows(IllegalArgumentException::class.java) { decodeSavedAccounts("[$untrusted]") }
        }
        validateSavedAccount(firstSavedAccount.copy(authUser = 99, visitorData = "v".repeat(4096), name = "n".repeat(512), email = "e".repeat(1024), avatar = "a".repeat(4096)))
        assertThrows(IllegalArgumentException::class.java) { decodeSavedAccounts(" ".repeat(8 * 1024 * 1024 + 1)) }
    }

    @Test
    fun updatesKeepOrderAndMissingAvatarWhileRemovalTouchesOnlyRequestedIdentity() {
        val accounts = listOf(firstSavedAccount, secondSavedAccount)
        val rotated = firstSavedAccount.copy(cookie = "SAPISID=rotated", avatar = null)
        val result = upsertSavedAccount(accounts, rotated)
        assertEquals(listOf(rotated.copy(avatar = firstSavedAccount.avatar), secondSavedAccount), result)
        assertEquals(listOf(firstSavedAccount, secondSavedAccount), accounts)
        assertEquals(accounts + firstSavedAccount.copy(dataSyncId = "third-profile"), upsertSavedAccount(accounts, firstSavedAccount.copy(dataSyncId = "third-profile")))
        assertEquals(listOf(secondSavedAccount), removeSavedAccount(result, firstSavedAccount.id))
        assertEquals(accounts, removeSavedAccount(accounts, "missing"))
    }

    @Test
    fun portableBackupNeverContainsSavedOrActiveCredentialsOrSyncConsent() {
        val text = Backup.encode(savedLibrary, savedSettings(firstSavedAccount).copy(syncAccountLikes = true), savedQueue)
        listOf(firstSavedAccount.cookie, firstSavedAccount.visitorData, firstSavedAccount.dataSyncId, firstSavedAccount.email,
            "spotify-test-only", "lastfm-test-only", "lastfm-secret-test-only", "lastfm-session-test-only", "brainz-test-only",
            "savedAccounts", "syncAccountLikes").forEach { assertFalse(text.contains(it)) }
    }

    @Test
    fun duplicatesAndFullStoreRejectWithoutEvictingCredentialsButPermitUpdates() {
        assertThrows(IllegalArgumentException::class.java) { encodeSavedAccounts(listOf(firstSavedAccount, firstSavedAccount.copy(cookie = "SAPISID=rotated"))) }
        val full = (0 until 32).map { firstSavedAccount.copy(dataSyncId = "profile-$it") }
        assertEquals(full, decodeSavedAccounts(encodeSavedAccounts(full)))
        assertThrows(IllegalArgumentException::class.java) { upsertSavedAccount(full, secondSavedAccount) }
        assertEquals(32, upsertSavedAccount(full, full.first().copy(cookie = "SAPISID=updated")).size)
        val duplicate = Json.encodeToString(SavedAccount.serializer(), firstSavedAccount)
        assertThrows(IllegalArgumentException::class.java) { decodeSavedAccounts("[$duplicate,$duplicate]") }
    }

    @Test
    fun currentAccountConversionRejectsInvalidLoginAndKeepsLegacyMetadataIdentity() {
        assertNull(Settings().toSavedAccountOrNull())
        assertNull(Settings(cookie = "SAPISID=test-only").toSavedAccountOrNull())
        assertNull(savedSettings(firstSavedAccount).copy(authUser = 100).toSavedAccountOrNull())
        assertNull(savedSettings(firstSavedAccount).copy(cookie = "SAPISID=bad\nvalue").toSavedAccountOrNull())
        assertEquals(firstSavedAccount, savedSettings(firstSavedAccount).toSavedAccountOrNull())
        val legacy = firstSavedAccount.copy(dataSyncId = "")
        assertEquals(legacy, savedSettings(legacy).toSavedAccountOrNull())
        assertEquals(legacy.id, legacy.copy(cookie = "SAPISID=renewed").id)
    }

    @Test
    fun switchingRemovalAndSignoutSurviveRestartsWithoutChangingLocalData() {
        val home = Files.createTempDirectory("utaloom-saved-accounts").toFile()
        try {
            listOf("switch", "restart-signout", "reactivate-remove", "removed-restart").forEach { runChild(home, it) }
        } finally { home.deleteRecursively() }
    }

    @Test
    fun diskFailuresKeepCredentialsAndAllowRetryWithoutDelayedSavedAccountWrites() {
        listOf("settings-failure", "credential-failure", "full-store").forEach { phase ->
            val home = Files.createTempDirectory("utaloom-saved-accounts-failure").toFile()
            try { runChild(home, phase) } finally { home.deleteRecursively() }
        }
    }

    @Test
    fun unreadableAndOversizedCredentialFilesAreNeverReplacedWithEmptyStore() {
        listOf("corrupt", "oversized", "invalid-utf8").forEach { phase ->
            val home = Files.createTempDirectory("utaloom-saved-accounts-load").toFile()
            try { runChild(home, phase) } finally { home.deleteRecursively() }
        }
    }

    private fun runChild(home: File, phase: String) {
        val java = File(System.getProperty("java.home"), "bin/java.exe").takeIf { it.exists() }
            ?: File(System.getProperty("java.home"), "bin/java")
        // Same worker-classloader handling as AccountSyncPersistenceTest.
        val urls = generateSequence(javaClass.classLoader) { it.parent }.filterIsInstance<URLClassLoader>()
            .flatMap { it.getURLs().asSequence() }.filter { it.protocol == "file" }.map { File(it.toURI()).path }.toList()
        val classpath = (System.getProperty("java.class.path").split(File.pathSeparator) + urls).distinct().joinToString(File.pathSeparator)
        val process = ProcessBuilder(java.absolutePath, "-Djava.awt.headless=true", "-Duser.home=${home.absolutePath}", "-cp", classpath,
            "com.utaloom.data.SavedAccountsTestKt", phase).redirectErrorStream(true).apply {
            environment()["APPDATA"] = home.absolutePath
            environment()["XDG_DATA_HOME"] = home.absolutePath
            environment()["HOME"] = home.absolutePath
        }.start()
        val completed = process.waitFor(30, TimeUnit.SECONDS)
        if (!completed) process.destroyForcibly()
        assertTrue("Child check timed out: $phase", completed)
        assertEquals("Child check failed: $phase\n${process.inputStream.bufferedReader().readText()}", 0, process.exitValue())
    }
}

private val firstSavedAccount = SavedAccount("SAPISID=first-test-only", "first-visitor", "first-profile", 2, "First account", "first@example.test", "https://example.test/first.jpg")
private val secondSavedAccount = SavedAccount("SAPISID=second-test-only", "second-visitor", "second-profile", 7, "Second account", "second@example.test", "https://example.test/second.jpg")
private val savedSong = Song("abcdefghijk", "Keep local song", listOf("Local artist"))
private val savedLibrary = LibraryState(
    liked = listOf(savedSong), history = listOf(savedSong), playlists = listOf(LocalPlaylist("LP1", "Keep playlist", listOf(savedSong))),
    savedAlbums = listOf(SavedRef("MPRE1", "Keep album")), savedArtists = listOf(SavedRef("UC1", "Keep artist")),
    downloaded = mapOf(savedSong.id to "test-only-managed-file"), downloadedSongs = mapOf(savedSong.id to savedSong),
    searchHistory = listOf("Keep search"), playCounts = mapOf(savedSong.id to 4), listenedMsBySong = mapOf(savedSong.id to 1234L),
)
private val savedQueue = PersistedQueue(songs = listOf(savedSong), positionMs = 4567, title = "Keep queue", shuffle = true, originalOrder = listOf(savedSong))

private fun savedSettings(account: SavedAccount) = Settings(
    cookie = account.cookie, visitorData = account.visitorData, dataSyncId = account.dataSyncId, authUser = account.authUser,
    accountName = account.name, accountEmail = account.email, accountAvatar = account.avatar,
    volume = 37, useLoginForBrowse = false, spotifySpDc = "spotify-test-only", lastFmApiKey = "lastfm-test-only",
    lastFmSecret = "lastfm-secret-test-only", lastFmSessionKey = "lastfm-session-test-only", listenBrainzToken = "brainz-test-only",
)

private fun signedOutSettings() = savedSettings(secondSavedAccount).copy(
    cookie = null, visitorData = null, dataSyncId = null, accountName = null, accountEmail = null, accountAvatar = null,
)

private fun installSavedAccount(account: SavedAccount) {
    Stores.settings.update { savedSettings(account) }
    YouTube.extractionTransport().innerTube.replaceSession(account.cookie, account.visitorData, account.dataSyncId, account.authUser.toString(), false)
}

private fun checkSavedSession(account: SavedAccount?) {
    check(YouTube.cookie == account?.cookie)
    check(YouTube.visitorData == account?.visitorData)
    check(YouTube.dataSyncId == account?.dataSyncId)
    check(YouTube.authUser == (account?.authUser ?: secondSavedAccount.authUser).toString())
    check(Stores.settings.value == (account?.let(::savedSettings) ?: signedOutSettings()))
    check(Stores.library.value == savedLibrary)
    check(Stores.queue.value == savedQueue)
}

private fun blockFile(file: File) {
    check(file.delete())
    check(file.mkdir())
    file.resolve("keep.txt").writeText("Keep existing data")
}

/** Child processes isolate global stores from other tests and never use a real login or network. */
fun main(args: Array<String>) {
    YouTube.offlineMode = true
    val credentials = Paths.dir.resolve("saved-accounts.json")
    val settingsFile = Paths.dir.resolve("settings.json")
    fun seed() {
        Stores.library.update { savedLibrary }
        Stores.queue.update { savedQueue }
        installSavedAccount(secondSavedAccount)
        check(SavedAccounts.saveCurrent())
        Stores.flushAll()
    }
    when (args.single()) {
        "switch" -> {
            seed()
            installSavedAccount(firstSavedAccount)
            AccountSync.setLikeSync(true)
            check(Stores.settings.value.syncAccountLikes)
            check(!SavedAccounts.activate(secondSavedAccount.copy(cookie = "SAPISID=forged")))
            check(Stores.settings.value.syncAccountLikes)
            Stores.settings.update { it.copy(accountName = "invalid\nname") }
            check(runCatching { SavedAccounts.activate(secondSavedAccount) }.isFailure)
            check(Stores.settings.value.cookie == firstSavedAccount.cookie && Stores.settings.value.syncAccountLikes)
            Stores.settings.update { it.copy(accountName = firstSavedAccount.name) }
            AccountSync.enqueueLike(savedSong, true, Stores.settings.value)
            check(AccountSync.state.value.pending == 1 && !AccountSync.state.value.writing)
            check(SavedAccounts.activate(secondSavedAccount))
            checkSavedSession(secondSavedAccount)
            check(SavedAccounts.state.value == listOf(secondSavedAccount, firstSavedAccount))
            val pending = Json.decodeFromString(PendingAccountLikes.serializer(), Paths.dir.resolve("account-sync-pending.json").readText())
            check(pending.consentedAccount == null && pending.changes.single().account == accountSyncFingerprint(savedSettings(firstSavedAccount)))
            Stores.flushAll()
        }
        "restart-signout" -> {
            installSavedAccount(Stores.settings.value.toSavedAccountOrNull()!!)
            checkSavedSession(secondSavedAccount)
            check(SavedAccounts.state.value == listOf(secondSavedAccount, firstSavedAccount))
            check(AccountSync.state.value.pending == 0 && AccountSync.state.value.otherAccountPending == 1)
            check(!AccountSync.state.value.writing)
            check(SavedAccounts.remove(firstSavedAccount.id))
            checkSavedSession(secondSavedAccount)
            check(SavedAccounts.state.value == listOf(secondSavedAccount))
            SavedAccounts.signOut()
            checkSavedSession(null)
            check(SavedAccounts.state.value == listOf(secondSavedAccount))
            Stores.flushAll()
        }
        "reactivate-remove" -> {
            check(Stores.settings.value == signedOutSettings())
            check(SavedAccounts.state.value == listOf(secondSavedAccount))
            check(SavedAccounts.activate(secondSavedAccount))
            checkSavedSession(secondSavedAccount)
            check(SavedAccounts.remove(secondSavedAccount.id))
            checkSavedSession(null)
            check(SavedAccounts.state.value.isEmpty())
            check(!SavedAccounts.remove(secondSavedAccount.id))
            check(!SavedAccounts.activate(secondSavedAccount))
            check(decodeSavedAccounts(credentials.readText()).isEmpty())
            Stores.flushAll()
        }
        "removed-restart" -> {
            check(Stores.settings.value == signedOutSettings())
            check(Stores.library.value == savedLibrary && Stores.queue.value == savedQueue)
            check(SavedAccounts.state.value.isEmpty() && !SavedAccounts.loadFailed)
            check(!SavedAccounts.saveCurrent())
            check(!AccountSync.state.value.writing)
        }
        "settings-failure" -> {
            seed()
            AccountSync.setLikeSync(true)
            check(Stores.settings.value.syncAccountLikes)
            blockFile(settingsFile)
            check(runCatching { SavedAccounts.remove(secondSavedAccount.id) }.isFailure)
            checkSavedSession(secondSavedAccount)
            check(SavedAccounts.state.value == listOf(secondSavedAccount))
            check(decodeSavedAccounts(credentials.readText()) == listOf(secondSavedAccount))
            check(runCatching { SavedAccounts.signOut() }.isFailure)
            checkSavedSession(secondSavedAccount)
            check(settingsFile.resolve("keep.txt").readText() == "Keep existing data")
            check(settingsFile.deleteRecursively())
            Stores.settings.flush()
            SavedAccounts.signOut()
            checkSavedSession(null)
        }
        "credential-failure" -> {
            seed()
            installSavedAccount(firstSavedAccount)
            blockFile(credentials)
            check(runCatching { SavedAccounts.saveCurrent() }.isFailure)
            check(SavedAccounts.state.value == listOf(secondSavedAccount))
            check(runCatching { SavedAccounts.activate(secondSavedAccount) }.isFailure)
            check(runCatching { SavedAccounts.remove(secondSavedAccount.id) }.isFailure)
            checkSavedSession(firstSavedAccount)
            check(credentials.resolve("keep.txt").readText() == "Keep existing data")
            check(SavedAccounts.state.value == listOf(secondSavedAccount))
            check(credentials.deleteRecursively())
            credentials.writeText(encodeSavedAccounts(listOf(secondSavedAccount)))
            check(SavedAccounts.saveCurrent())
            check(decodeSavedAccounts(credentials.readText()) == listOf(secondSavedAccount, firstSavedAccount))
        }
        "full-store" -> {
            val full = (0 until 32).map { secondSavedAccount.copy(dataSyncId = "full-profile-$it") }
            credentials.writeText(encodeSavedAccounts(full))
            installSavedAccount(firstSavedAccount)
            check(SavedAccounts.state.value == full)
            check(runCatching { SavedAccounts.activate(full.first()) }.isFailure)
            check(runCatching { SavedAccounts.saveCurrent() }.isFailure)
            check(Stores.settings.value == savedSettings(firstSavedAccount))
            check(YouTube.cookie == firstSavedAccount.cookie)
            check(decodeSavedAccounts(credentials.readText()) == full)
        }
        "corrupt", "oversized", "invalid-utf8" -> {
            val contents = when (args.single()) {
                "corrupt" -> "[{\"cookie\":\"SAPISID=preserve-corrupt-test-only\",".toByteArray()
                "oversized" -> ByteArray(8 * 1024 * 1024 + 1) { ' '.code.toByte() }
                else -> byteArrayOf(0xC3.toByte(), 0x28)
            }
            credentials.writeBytes(contents)
            installSavedAccount(secondSavedAccount)
            check(SavedAccounts.loadFailed && SavedAccounts.state.value.isEmpty())
            check(runCatching { SavedAccounts.saveCurrent() }.isFailure)
            check(runCatching { SavedAccounts.remove(secondSavedAccount.id) }.isFailure)
            check(runCatching { SavedAccounts.activate(secondSavedAccount) }.isFailure)
            check(credentials.readBytes().contentEquals(contents))
            check(Stores.settings.value == savedSettings(secondSavedAccount))
            SavedAccounts.signOut()
            check(Stores.settings.value == signedOutSettings())
            check(credentials.readBytes().contentEquals(contents))
        }
        else -> error("Unknown saved account check phase")
    }
    AccountSync.stop()
}
