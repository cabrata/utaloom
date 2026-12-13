// SPDX-License-Identifier: GPL-3.0-only
package com.utaloom.recognition

import com.utaloom.data.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException

internal enum class RecognitionPhase { READY, RECORDING, PROCESSING, SENDING, MATCH, NO_MATCH, ERROR, CANCELLED }

internal data class RecognitionState(
    val phase: RecognitionPhase = RecognitionPhase.READY,
    val microphone: MicrophoneStatus = MicrophoneStatus.NOT_CHECKED,
    val recordedSeconds: Int = 0,
    val result: RecognitionResult? = null,
    val history: List<RecognitionResult> = emptyList(),
    val message: String? = null,
) {
    val busy get() = phase == RecognitionPhase.RECORDING || phase == RecognitionPhase.PROCESSING || phase == RecognitionPhase.SENDING
}

/** No device access or network until [start] receives explicit consent. */
internal class RecognitionController(
    private val scope: CoroutineScope,
    private val settings: StateFlow<Settings>,
    private val recorderFactory: () -> MicrophoneRecorder = { MicrophoneRecorder() },
    private val recognize: suspend (String, Long, () -> Unit) -> RecognitionResult = { signature, duration, checkAllowed ->
        ShazamClient().use { it.recognize(signature, duration, checkAllowed) }
    },
) : AutoCloseable {
    private var historyStore: com.utaloom.data.JsonStore<List<RecognitionResult>>? = null
    private val _state = MutableStateFlow(RecognitionState())

    fun useHistory(store: com.utaloom.data.JsonStore<List<RecognitionResult>>) {
        historyStore = store
        _state.value = _state.value.copy(history = store.value)
    }
    val state = _state.asStateFlow()
    private var active: Attempt? = null
    private var closed = false
    private val offlineJob = scope.launch {
        settings.map { it.offlineMode }.distinctUntilChanged().collect { offline ->
            if (offline) cancel("Offline mode enabled. Recording and recognition stopped.")
        }
    }

    private class Attempt(val recorder: MicrophoneRecorder) {
        @Volatile var cancelled = false
        var job: Job? = null
    }

    @Synchronized
    fun start(consent: Boolean): Boolean {
        if (closed || !scope.isActive || active != null) return false
        if (!consent || settings.value.offlineMode) {
            _state.value = _state.value.copy(
                phase = RecognitionPhase.ERROR,
                message = if (!consent) "Consent is required before recording." else "Turn off offline mode to identify music.",
            )
            return false
        }
        val attempt = Attempt(recorderFactory())
        active = attempt
        _state.value = _state.value.copy(
            phase = RecognitionPhase.RECORDING,
            microphone = MicrophoneStatus.NOT_CHECKED,
            recordedSeconds = 0,
            result = null,
            message = null,
        )
        attempt.job = scope.launch(start = CoroutineStart.LAZY) { runAttempt(attempt) }
        attempt.job!!.start()
        return true
    }

    @Synchronized
    fun cancel(message: String = "Recognition cancelled. Microphone closed.") {
        val attempt = active ?: return
        active = null
        attempt.cancelled = true
        // Native capture closes synchronously, even while line.read() is blocking.
        attempt.recorder.cancel()
        attempt.job?.cancel()
        _state.value = _state.value.copy(
            phase = RecognitionPhase.CANCELLED,
            microphone = MicrophoneStatus.CLOSED,
            message = message,
        )
    }

    @Synchronized
    fun clearHistory() {
        _state.value = _state.value.copy(history = emptyList(), result = null)
        historyStore?.update { emptyList() }
    }

    @Synchronized
    override fun close() {
        closed = true
        cancel()
        offlineJob.cancel()
    }

    private suspend fun runAttempt(attempt: Attempt) {
        try {
            withTimeout(35_000) {
                checkAllowed(attempt)
                val pcm = attempt.recorder.record { seconds ->
                    publish(attempt) { it.copy(microphone = MicrophoneStatus.OPEN, recordedSeconds = seconds) }
                }
                val signature = try {
                    publish(attempt) { it.copy(phase = RecognitionPhase.PROCESSING, microphone = MicrophoneStatus.CLOSED) }
                    withContext(Dispatchers.Default) {
                        val context = currentCoroutineContext()
                        VibraSignature.fromI16(pcm) { context.ensureActive(); checkAllowed(attempt) }
                    }
                } finally {
                    pcm.fill(0)
                }
                checkAllowed(attempt)
                publish(attempt) { it.copy(phase = RecognitionPhase.SENDING) }
                val result = recognize(signature, VibraSignature.MAX_SECONDS * 1000L) { checkAllowed(attempt) }
                currentCoroutineContext().ensureActive()
                checkAllowed(attempt)
                finish(attempt) {
                    it.copy(
                        phase = RecognitionPhase.MATCH,
                        result = result,
                        history = (listOf(result) + it.history.filterNot { old -> old.trackId == result.trackId && old.title == result.title && old.artist == result.artist }).take(20),
                        message = null,
                    )
                }
            }
        } catch (_: TimeoutCancellationException) {
            finish(attempt) { it.copy(phase = RecognitionPhase.ERROR, message = "Recognition timed out. Check your microphone and connection, then try again.") }
        } catch (e: CancellationException) {
            finish(attempt) { it.copy(phase = RecognitionPhase.CANCELLED, message = "Recognition stopped. Microphone closed.") }
            throw e
        } catch (e: Exception) {
            finish(attempt) {
                it.copy(
                    phase = if (e is NoRecognitionMatch) RecognitionPhase.NO_MATCH else RecognitionPhase.ERROR,
                    microphone = if (e is MicrophoneFailure) e.status else MicrophoneStatus.CLOSED,
                    message = when (e) {
                        is MicrophoneFailure, is NoRecognitionMatch, is InvalidRecognitionResponse, is ShazamServiceFailure -> e.message
                        is IOException -> "Could not reach Shazam. Check your connection and try again."
                        else -> "Recognition failed. Check your microphone and connection, then try again."
                    },
                )
            }
        } finally {
            attempt.recorder.cancel()
        }
    }

    @Synchronized
    private fun checkAllowed(attempt: Attempt) {
        if (closed || active !== attempt || attempt.cancelled || settings.value.offlineMode) throw CancellationException("Recognition stopped")
        attempt.job?.ensureActive()
    }

    @Synchronized
    private fun publish(attempt: Attempt, update: (RecognitionState) -> RecognitionState) {
        if (active === attempt && !attempt.cancelled && !settings.value.offlineMode) _state.value = update(_state.value)
    }

    @Synchronized
    private fun finish(attempt: Attempt, update: (RecognitionState) -> RecognitionState) {
        if (active !== attempt || attempt.cancelled) return
        active = null
        val next = if (settings.value.offlineMode) _state.value.copy(
            phase = RecognitionPhase.CANCELLED,
            message = "Offline mode enabled. Recording and recognition stopped.",
        ) else update(_state.value)
        if (next.history != _state.value.history) historyStore?.update { next.history }
        _state.value = next.let {
            if (it.microphone == MicrophoneStatus.OPEN || it.microphone == MicrophoneStatus.NOT_CHECKED) it.copy(microphone = MicrophoneStatus.CLOSED) else it
        }
    }
}
