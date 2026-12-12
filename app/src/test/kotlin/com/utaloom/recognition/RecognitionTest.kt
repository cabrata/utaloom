package com.utaloom.recognition

import com.utaloom.data.Settings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.CRC32
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.TargetDataLine

/** No physical microphone or network. TargetDataLine is an in-memory proxy in every test. */
class RecognitionTest {
    @Test fun `signature header duration crc deterministic and packets aligned`() {
        val pcm = ByteArray(64_000).also { Random(12345).nextBytes(it) }
        val signature = VibraSignature.fromI16(pcm)
        assertEquals(signature, VibraSignature.fromI16(pcm))
        val bytes = Base64.getDecoder().decode(signature.substringAfter(','))
        val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0xcafe2580.toInt(), header.getInt(0))
        assertEquals(0x94119c00.toInt(), header.getInt(12))
        assertEquals(bytes.size - 48, header.getInt(8))
        assertEquals(3 shl 27, header.getInt(28))
        assertEquals(32_000 + 3840, header.getInt(40))
        assertEquals((15 shl 19) + 0x40000, header.getInt(44))
        assertEquals(0x40000000, header.getInt(48))
        assertEquals(bytes.size - 48, header.getInt(52))
        val crc = CRC32().apply { update(bytes, 8, bytes.size - 8) }
        assertEquals(crc.value, header.getInt(4).toLong() and 0xffffffffL)
        var offset = 56
        var bands = 0
        var previousTag = 0
        while (offset < bytes.size) {
            val tag = header.getInt(offset)
            assertTrue(tag in 0x60030040..0x60030043)
            assertTrue(tag > previousTag)
            previousTag = tag
            val size = header.getInt(offset + 4)
            assertTrue(size > 0 && offset + 8 + size <= bytes.size)
            var peakOffset = offset + 8
            val end = peakOffset + size
            while (peakOffset < end) {
                if ((bytes[peakOffset].toInt() and 255) == 255) peakOffset += 5
                assertTrue(peakOffset + 5 <= end)
                peakOffset += 5
            }
            assertEquals(end, peakOffset)
            val padding = (4 - size % 4) % 4
            repeat(padding) { assertEquals(0, bytes[end + it].toInt()) }
            offset = end + padding
            bands++
        }
        assertEquals(bytes.size, offset)
        assertTrue("Seeded PCM must exercise peak packets", bands > 0)
    }

    @Test fun `signature rejects empty odd and oversized PCM and checks cancellation during FFT`() {
        for (pcm in listOf(byteArrayOf(), byteArrayOf(1), ByteArray(VibraSignature.MAX_PCM_BYTES + 2))) {
            assertTrue(runCatching { VibraSignature.fromI16(pcm) }.exceptionOrNull() is IllegalArgumentException)
        }
        var checks = 0
        val failure = runCatching {
            VibraSignature.fromI16(ByteArray(16_000)) {
                if (++checks == 8) throw kotlinx.coroutines.CancellationException("test cancel")
            }
        }.exceptionOrNull()
        assertTrue(failure is kotlinx.coroutines.CancellationException)
        assertEquals(8, checks)
        assertEquals(56, Base64.getDecoder().decode(VibraSignature.fromI16(ByteArray(32_000)).substringAfter(',')).size)
    }

    @Test fun `Shazam request uses fingerprint only bounded duration and neutral location`() {
        val signature = VibraSignature.fromI16(ByteArray(256))
        val body = ShazamClient.requestBody(signature, 12_000, 1234)
        assertTrue(body.contains(signature))
        assertTrue(body.contains("\"samplems\":12000"))
        assertTrue(body.contains("\"timezone\":\"UTC\""))
        assertTrue(body.contains("\"latitude\":0"))
        assertFalse(body.contains("audio/wav"))
        assertFalse(body.contains("cookie", true))
        assertTrue(runCatching { ShazamClient.requestBody(signature, 12_001) }.isFailure)
        assertTrue(runCatching { ShazamClient.requestBody("raw audio", 1000) }.isFailure)
    }

    @Test fun `Shazam response keeps real metadata rejects malformed and unsafe links`() {
        val result = ShazamClient.parseResponse("""{"tagid":"tag","track":{"key":"123","title":"Returned title","subtitle":"Returned artist","url":"https://www.shazam.com/track/123","images":{"coverart":"https://images.example.test/cover.jpg"},"unknown":"ignored"}}""")
        assertEquals("123", result.trackId)
        assertEquals("Returned title Returned artist", result.searchQuery)
        assertEquals("https://images.example.test/cover.jpg", result.coverArtUrl)
        assertEquals("https://www.shazam.com/track/123", result.shazamUrl)
        for (body in listOf("[]", "not json", """{"track":[]} """, """{"track":{"title":"","subtitle":"artist"}}""", """{"track":{"title":1,"subtitle":"artist"}}""", """{"track":{"title":"title"}}""")) {
            assertTrue("Malformed response: $body", runCatching { ShazamClient.parseResponse(body) }.exceptionOrNull() is InvalidRecognitionResponse)
        }
        assertTrue(runCatching { ShazamClient.parseResponse("{\"track\":null}") }.exceptionOrNull() is NoRecognitionMatch)
        val unsafe = ShazamClient.parseResponse("""{"track":{"title":"title","subtitle":"artist","url":"https://shazam.com.evil.test/track","images":{"coverart":"file:///secret"}}}""")
        assertNull(unsafe.shazamUrl)
        assertNull(unsafe.coverArtUrl)
        assertTrue(runCatching { ShazamClient.parseResponse(" ".repeat(ShazamClient.MAX_RESPONSE_BYTES + 1)) }.exceptionOrNull() is InvalidRecognitionResponse)
    }

    @Test fun `construction no consent and offline never access microphone or network`() = runBlocking {
        val settings = MutableStateFlow(Settings())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var opened = 0
        var posts = 0
        val controller = RecognitionController(scope, settings, { opened++; MicrophoneRecorder { error("Must not open hardware") } }, { _, _, _ -> posts++; error("Must not send") })
        try {
            assertEquals(RecognitionPhase.READY, controller.state.value.phase)
            assertEquals(MicrophoneStatus.NOT_CHECKED, controller.state.value.microphone)
            assertFalse(controller.start(false))
            settings.value = settings.value.copy(offlineMode = true)
            assertFalse(controller.start(true))
            assertEquals(0, opened)
            assertEquals(0, posts)
        } finally { controller.close(); scope.cancel() }
    }

    @Test fun `cancel immediately closes blocked line no send no late state`() = runBlocking {
        val source = FakeLine(blockRead = true)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var posts = 0
        val controller = RecognitionController(scope, MutableStateFlow(Settings()), { MicrophoneRecorder { source.line } }, { _, _, _ -> posts++; error("Must not send") })
        try {
            assertTrue(controller.start(true))
            assertTrue(source.readStarted.await(3, TimeUnit.SECONDS))
            controller.cancel()
            assertTrue(source.closed.get())
            assertEquals(RecognitionPhase.CANCELLED, controller.state.value.phase)
            delay(100)
            assertEquals(RecognitionPhase.CANCELLED, controller.state.value.phase)
            assertEquals(0, posts)
            assertTrue(source.pcm?.all { it == 0.toByte() } ?: false)
        } finally { controller.close(); scope.cancel() }
    }

    @Test fun `offline live cancellation closes capture and suppresses network`() = runBlocking {
        val source = FakeLine(blockRead = true)
        val settings = MutableStateFlow(Settings())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var posts = 0
        val controller = RecognitionController(scope, settings, { MicrophoneRecorder { source.line } }, { _, _, _ -> posts++; error("Must not send") })
        try {
            controller.start(true)
            assertTrue(source.readStarted.await(3, TimeUnit.SECONDS))
            settings.value = settings.value.copy(offlineMode = true)
            withTimeout(3000) { controller.state.first { it.phase == RecognitionPhase.CANCELLED } }
            assertTrue(source.closed.get())
            assertEquals(0, posts)
        } finally { controller.close(); scope.cancel() }
    }

    @Test fun `late response after offline cannot publish match or enter history`() = runBlocking {
        val source = FakeLine()
        val settings = MutableStateFlow(Settings())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val completed = CompletableDeferred<Unit>()
        val controller = RecognitionController(scope, settings, { MicrophoneRecorder { source.line } }, { _, _, _ ->
            entered.complete(Unit)
            withContext(NonCancellable) { release.await(); completed.complete(Unit) }
            RecognitionResult("late", "Late title", "Late artist")
        })
        try {
            controller.start(true)
            withTimeout(5000) { entered.await() }
            assertTrue(source.closed.get())
            settings.value = settings.value.copy(offlineMode = true)
            withTimeout(3000) { controller.state.first { it.phase == RecognitionPhase.CANCELLED } }
            release.complete(Unit)
            completed.await()
            delay(100)
            assertEquals(RecognitionPhase.CANCELLED, controller.state.value.phase)
            assertNull(controller.state.value.result)
            assertTrue(controller.state.value.history.isEmpty())
        } finally { release.complete(Unit); controller.close(); scope.cancel() }
    }

    @Test fun `success receives only signature closes mic clears PCM and bounded local history`() = runBlocking {
        val source = FakeLine()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val expected = RecognitionResult("id", "Returned title", "Returned artist")
        val controller = RecognitionController(scope, MutableStateFlow(Settings()), { MicrophoneRecorder { source.line } }, { signature, duration, checkAllowed ->
            checkAllowed()
            assertTrue(source.closed.get())
            assertTrue(source.pcm!!.all { it == 0.toByte() })
            assertTrue(signature.startsWith("data:audio/vnd.shazam.sig;base64,"))
            assertEquals(12_000L, duration)
            expected
        })
        try {
            controller.start(true)
            val state = withTimeout(5000) { controller.state.first { it.phase == RecognitionPhase.MATCH } }
            assertEquals(expected, state.result)
            assertEquals(listOf(expected), state.history)
            assertEquals(VibraSignature.MAX_PCM_BYTES, source.bytesRead.get())
            controller.clearHistory()
            assertTrue(controller.state.value.history.isEmpty())
            assertNull(controller.state.value.result)
            controller.close()
            assertFalse(controller.start(true))
        } finally { controller.close(); scope.cancel() }
    }

    @Test fun `microphone denied and unavailable remain honest errors without send`() = runBlocking {
        for ((failure, status) in listOf(SecurityException("test") to MicrophoneStatus.DENIED, LineUnavailableException("test") to MicrophoneStatus.UNAVAILABLE)) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            var posts = 0
            val controller = RecognitionController(scope, MutableStateFlow(Settings()), { MicrophoneRecorder { throw failure } }, { _, _, _ -> posts++; error("Must not send") })
            try {
                controller.start(true)
                val state = withTimeout(3000) { controller.state.first { it.phase == RecognitionPhase.ERROR } }
                assertEquals(status, state.microphone)
                assertEquals(0, posts)
            } finally { controller.close(); scope.cancel() }
        }
    }

    private class FakeLine(private val blockRead: Boolean = false) {
        val closed = AtomicBoolean(false)
        val readStarted = CountDownLatch(1)
        private val unblock = CountDownLatch(1)
        val bytesRead = AtomicInteger()
        @Volatile var pcm: ByteArray? = null
        val line = Proxy.newProxyInstance(TargetDataLine::class.java.classLoader, arrayOf(TargetDataLine::class.java)) { _, method, args ->
            when (method.name) {
                "open", "start", "stop", "flush", "drain", "addLineListener", "removeLineListener" -> null
                "close" -> { closed.set(true); unblock.countDown(); null }
                "getFormat" -> MicrophoneRecorder.FORMAT
                "isOpen", "isRunning", "isActive" -> !closed.get()
                "read" -> {
                    val buffer = args!![0] as ByteArray
                    pcm = buffer
                    val offset = args[1] as Int
                    val size = args[2] as Int
                    buffer.fill(7.toByte(), offset, offset + size)
                    readStarted.countDown()
                    if (blockRead) {
                        check(unblock.await(4, TimeUnit.SECONDS))
                        0
                    } else { bytesRead.addAndGet(size); size }
                }
                else -> when (method.returnType) {
                    java.lang.Boolean.TYPE -> false
                    java.lang.Integer.TYPE -> 0
                    java.lang.Long.TYPE -> 0L
                    java.lang.Float.TYPE -> 0f
                    else -> null
                }
            }
        } as TargetDataLine
    }
}
