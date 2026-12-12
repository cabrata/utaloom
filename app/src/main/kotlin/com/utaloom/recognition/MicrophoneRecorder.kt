// SPDX-License-Identifier: GPL-3.0-only
package com.utaloom.recognition

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.TargetDataLine

internal enum class MicrophoneStatus { NOT_CHECKED, OPEN, CLOSED, UNAVAILABLE, DENIED }

internal class MicrophoneFailure(val status: MicrophoneStatus, message: String) : Exception(message)

/** Constructing this class neither checks nor opens any microphone. Each attempt owns one instance. */
internal class MicrophoneRecorder(
    private val lineFactory: () -> TargetDataLine = {
        val info = DataLine.Info(TargetDataLine::class.java, FORMAT)
        if (!AudioSystem.isLineSupported(info)) throw MicrophoneFailure(
            MicrophoneStatus.UNAVAILABLE,
            "No microphone supports 16kHz mono recording. Check your input device in system sound settings.",
        )
        AudioSystem.getLine(info) as TargetDataLine
    },
) {
    private val cancelled = AtomicBoolean(false)
    private val activeLine = AtomicReference<TargetDataLine?>()

    fun cancel() {
        cancelled.set(true)
        // Closing the line unblocks a native read; cancelling a coroutine alone does not.
        runCatching { activeLine.getAndSet(null)?.close() }
    }

    suspend fun record(onProgress: (Int) -> Unit): ByteArray = coroutineScope {
        val context = currentCoroutineContext()
        val capture = async(Dispatchers.IO) {
            var line: TargetDataLine? = null
            val pcm = ByteArray(VibraSignature.MAX_PCM_BYTES)
            var transferred = false
            fun checkActive() {
                context.ensureActive()
                if (cancelled.get()) throw kotlinx.coroutines.CancellationException("Recording cancelled")
            }
            try {
                checkActive()
                line = lineFactory()
                activeLine.set(line)
                checkActive()
                line.open(FORMAT, 8192)
                checkActive()
                if (!FORMAT.matches(line.format)) throw MicrophoneFailure(
                    MicrophoneStatus.UNAVAILABLE,
                    "Microphone did not provide 16kHz mono PCM. Select another system input device.",
                )
                line.start()
                checkActive()
                onProgress(0)
                var offset = 0
                var lastSecond = 0
                while (offset < pcm.size) {
                    checkActive()
                    val count = line.read(pcm, offset, minOf(4096, pcm.size - offset))
                    checkActive()
                    if (count <= 0 || count % 2 != 0) throw MicrophoneFailure(
                        MicrophoneStatus.UNAVAILABLE,
                        "Microphone stopped providing audio. Check your input device and try again.",
                    )
                    offset += count
                    val seconds = offset / (VibraSignature.REQUIRED_SAMPLE_RATE * 2)
                    if (seconds != lastSecond) {
                        lastSecond = seconds
                        onProgress(seconds)
                    }
                }
                checkActive()
                transferred = true
                pcm
            } catch (e: SecurityException) {
                throw MicrophoneFailure(
                    MicrophoneStatus.DENIED,
                    "Microphone access denied. Allow microphone access for this app in system privacy settings, then try again.",
                )
            } catch (e: LineUnavailableException) {
                throw MicrophoneFailure(
                    MicrophoneStatus.UNAVAILABLE,
                    "Microphone is unavailable or in use by another app. Check your input device and try again.",
                )
            } catch (e: IllegalArgumentException) {
                throw MicrophoneFailure(MicrophoneStatus.UNAVAILABLE, "Microphone does not support 16kHz mono recording.")
            } finally {
                activeLine.compareAndSet(line, null)
                // Close even if native open() returned after a cancellation already closed the reference.
                runCatching { line?.close() }
                if (!transferred) pcm.fill(0)
            }
        }
        try {
            withTimeout(15_000) { capture.await() }
        } finally {
            cancel()
        }
    }

    companion object {
        val FORMAT = AudioFormat(VibraSignature.REQUIRED_SAMPLE_RATE.toFloat(), 16, 1, true, false)
    }
}
