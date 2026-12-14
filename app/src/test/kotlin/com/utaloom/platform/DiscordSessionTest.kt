package com.utaloom.platform

import com.utaloom.data.Song
import com.utaloom.playback.PlayerState
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class DiscordSessionTest {
    private val first = Song("AAAAAAAAAAA", "WHITE KEYS", listOf("Dominic Fike"), duration = 144)
    private val next = Song("BBBBBBBBBBB", "Pumped Up Kicks", listOf("Foster The People"), duration = 238)
    private val playing = PlayerState(queue = listOf(first, next), index = 0, isPlaying = true)

    @Test
    fun defaultApplicationIdUsedWhenUnconfigured() {
        assertEquals(DEFAULT_DISCORD_APPLICATION_ID, effectiveDiscordApplicationId(""))
        assertEquals(DEFAULT_DISCORD_APPLICATION_ID, effectiveDiscordApplicationId("   "))
        assertEquals("1581908501893095536", DEFAULT_DISCORD_APPLICATION_ID)
        assertEquals("999", effectiveDiscordApplicationId(" 999 "))
    }

    @Test
    fun trackChangeReplacesActivityAndLinkWithoutResendingOnProgress() = runBlocking {
        val discord = FakeDiscord()
        val session = DiscordSession(discord)
        session.handshake("123")
        session.update(playing, nowMs = 0, epochNow = 1000)
        discord.enqueue(DiscordOpcode.PING, """{"id":42}""")
        for (second in 1L..60L) {
            session.update(playing.copy(positionMs = second * 1000), second * 1000, 1000 + second)
        }
        assertEquals(listOf("""{"id":42}"""), discord.pongs)
        assertEquals(1, discord.activities.size)
        assertEquals(first.title, discord.activities.first().jsonObject["details"]?.jsonPrimitive?.content)

        val changed = playing.copy(index = 1)
        session.update(changed.copy(isPlaying = false, isBuffering = true), 61_000, 1061)
        session.update(changed, 61_250, 1061)
        assertEquals(2, discord.activities.size)
        val current = discord.activities.last().jsonObject
        assertEquals(next.title, current["details"]?.jsonPrimitive?.content)
        assertEquals(next.artistText, current["state"]?.jsonPrimitive?.content)
        assertEquals(1299L, current["timestamps"]?.jsonObject?.get("end")?.jsonPrimitive?.long)
        val buttons = current.getValue("buttons").jsonArray
        assertEquals("https://music.youtube.com/watch?v=${next.id}", buttons[0].jsonObject["url"]?.jsonPrimitive?.content)
        assertEquals("Get Utaloom", buttons[1].jsonObject["label"]?.jsonPrimitive?.content)
    }

    @Test
    fun seekPauseResumeAndLongBufferingUpdateOnceEach() = runBlocking {
        val discord = FakeDiscord()
        val session = DiscordSession(discord)
        session.update(playing, 0, 1000)
        val seek = playing.copy(positionMs = 45_000, positionRevision = 1)
        session.update(seek, 2000, 1002)
        assertEquals(957L, discord.activities.last().jsonObject["timestamps"]?.jsonObject?.get("start")?.jsonPrimitive?.long)
        session.update(seek.copy(isPlaying = false), 4000, 1004)
        session.update(seek.copy(isPlaying = false), 6000, 1006)
        session.update(seek, 8000, 1008)
        session.update(seek.copy(isBuffering = true), 9000, 1009)
        session.update(seek.copy(isBuffering = true), 10_000, 1010)
        session.update(seek.copy(error = "Playback failed"), 11_000, 1011)
        assertEquals(listOf(false, false, true, false, true), discord.activities.map { it == JsonNull })
    }

    @Test
    fun unrelatedReplyCannotConfirmRejectedChangeAndReconnectResendsCurrentTrack() = runBlocking {
        val discord = FakeDiscord()
        val session = DiscordSession(discord)
        session.update(playing)
        val changed = playing.copy(index = 1)
        discord.reject = true
        val error = runCatching { session.update(changed) }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
        discord.reject = false
        session.update(changed)
        assertEquals(3, discord.activities.size)
        assertEquals(next.title, discord.activities.last().jsonObject["details"]?.jsonPrimitive?.content)

        discord.enqueue(DiscordOpcode.CLOSE, "{}")
        assertTrue(runCatching { session.update(changed) }.exceptionOrNull() is IllegalStateException)
        val reconnected = FakeDiscord()
        DiscordSession(reconnected).update(changed)
        assertEquals(next.title, reconnected.activities.single().jsonObject["details"]?.jsonPrimitive?.content)
    }

    private class FakeDiscord : DiscordTransport {
        private val frames = ArrayDeque<ByteBuffer>()
        val activities = mutableListOf<JsonElement>()
        val pongs = mutableListOf<String>()
        var reject = false

        fun enqueue(opcode: DiscordOpcode, payload: String) {
            frames.addLast(encodeDiscordFrame(opcode, payload))
        }

        override suspend fun writeFrame(opcode: DiscordOpcode, payload: String) {
            when (opcode) {
                DiscordOpcode.HANDSHAKE -> enqueue(DiscordOpcode.FRAME, """{"evt":"READY"}""")
                DiscordOpcode.PING -> enqueue(DiscordOpcode.PONG, payload)
                DiscordOpcode.PONG -> pongs.add(payload)
                DiscordOpcode.FRAME -> {
                    val request = Json.parseToJsonElement(payload).jsonObject
                    activities.add(request.getValue("args").jsonObject.getValue("activity"))
                    val nonce = request.getValue("nonce")
                    if (reject) {
                        enqueue(DiscordOpcode.FRAME, """{"cmd":"SET_ACTIVITY","nonce":"older"}""")
                        enqueue(DiscordOpcode.FRAME, """{"cmd":"SET_ACTIVITY","nonce":$nonce,"evt":"ERROR"}""")
                    } else {
                        enqueue(DiscordOpcode.FRAME, """{"cmd":"SET_ACTIVITY","nonce":$nonce,"evt":null}""")
                    }
                }
                DiscordOpcode.CLOSE -> error("Unexpected close")
            }
        }

        override fun read(buffer: ByteBuffer): Int {
            val frame = frames.firstOrNull() ?: return 0
            // Fragment both the header and body as a real pipe can.
            val n = minOf(3, buffer.remaining(), frame.remaining())
            repeat(n) { buffer.put(frame.get()) }
            if (!frame.hasRemaining()) frames.removeFirst()
            return n
        }

        override fun close() = Unit
    }
}
