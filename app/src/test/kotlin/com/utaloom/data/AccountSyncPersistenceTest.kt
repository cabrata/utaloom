package com.utaloom.data

import com.utaloom.innertube.YouTube
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.URLClassLoader
import java.util.concurrent.TimeUnit

/** Child JVMs isolate singleton stores and prove process restarts never upload pending intent. */
class AccountSyncPersistenceTest {
    @Test
    fun pendingIntentSurvivesRestartAndStaysPartitionedFromAnotherLogin() {
        val home = java.nio.file.Files.createTempDirectory("utaloom-account-sync-test").toFile()
        try {
            listOf("enqueue", "restart", "other-account").forEach { phase ->
                val java = File(System.getProperty("java.home"), "bin/java.exe").takeIf { it.exists() }
                    ?: File(System.getProperty("java.home"), "bin/java")
                // Gradle uses a worker classloader, whose URLs are not necessarily in java.class.path.
                val urls = generateSequence(javaClass.classLoader) { it.parent }.filterIsInstance<URLClassLoader>()
                    .flatMap { it.getURLs().asSequence() }.filter { it.protocol == "file" }.map { File(it.toURI()).path }.toList()
                val classpath = (System.getProperty("java.class.path").split(File.pathSeparator) + urls).distinct().joinToString(File.pathSeparator)
                val process = ProcessBuilder(java.absolutePath, "-Djava.awt.headless=true", "-Duser.home=${home.absolutePath}", "-cp", classpath,
                    "com.utaloom.data.AccountSyncPersistenceTestKt", phase).redirectErrorStream(true).apply {
                    environment()["APPDATA"] = home.absolutePath
                    environment()["XDG_DATA_HOME"] = home.absolutePath
                    environment()["HOME"] = home.absolutePath
                }.start()
                val completed = process.waitFor(30, TimeUnit.SECONDS)
                if (!completed) process.destroyForcibly()
                assertTrue("Child check timed out: $phase", completed)
                assertEquals("Child check failed: $phase\n${process.inputStream.bufferedReader().readText()}", 0, process.exitValue())
            }
        } finally { home.deleteRecursively() }
    }
}

fun main(args: Array<String>) {
    val cookie = "SAPISID=test-only-cookie; __Secure-3PAPISID=test-only-cookie"
    val song = Song("abcdefghijk", "Persisted like", listOf("Artist"))
    YouTube.cookie = cookie
    YouTube.dataSyncId = null
    YouTube.authUser = "0"
    YouTube.offlineMode = true
    when (args.single()) {
        "enqueue" -> {
            Stores.settings.update { it.copy(cookie = cookie, syncAccountLikes = false, offlineMode = false) }
            AccountSync.setLikeSync(true)
            check(Stores.settings.value.syncAccountLikes)
            Stores.settings.update { it.copy(offlineMode = true) }
            val account = Stores.settings.value
            Stores.library.update { it.copy(liked = listOf(song)) }
            AccountSync.enqueueLike(song, true, account)
            check(AccountSync.state.value.pending == 1)
            check(!AccountSync.state.value.writing)
            AccountSync.stop()
            Stores.flushAll()
            val queue = Paths.dir.resolve("account-sync-pending.json").readText()
            check(!queue.contains("test-only-cookie"))
        }
        "restart" -> {
            check(Stores.settings.value.syncAccountLikes)
            check(Stores.library.value.liked == listOf(song))
            check(AccountSync.state.value.pending == 1)
            check(!AccountSync.state.value.writing)
            check(AccountSync.state.value.writeStatus == null)
            AccountSync.stop()
        }
        "other-account" -> {
            val other = "SAPISID=another-test-cookie"
            YouTube.cookie = other
            Stores.settings.update { it.copy(cookie = other, syncAccountLikes = true) }
            check(AccountSync.state.value.pending == 0)
            check(AccountSync.state.value.otherAccountPending == 1)
            check(!Stores.settings.value.syncAccountLikes)
            check(!AccountSync.state.value.writing)
            check(Stores.library.value.liked == listOf(song))
            AccountSync.stop()
            check(!Paths.dir.resolve("account-sync-pending.json").readText().contains("another-test-cookie"))
        }
        else -> error("Unknown check phase")
    }
}
