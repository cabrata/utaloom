package com.utaloom.playback

import com.utaloom.data.Paths
import com.utaloom.data.Stores
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import kotlin.math.ln

internal data class Headphone(val model: String, val measurement: String, val path: String)

internal object AutoEq {
    private const val root = "https://raw.githubusercontent.com/jaakkopasanen/AutoEq/master/results/"
    private val http = OkHttpClient.Builder().callTimeout(25, TimeUnit.SECONDS).build()
    private val entry = Regex("""^- \[(.+?)]\(\./(.+)\) by (.+)$""")
    private val gain = Regex("""ON PK Fc ([\d.]+) Hz Gain ([-+\d.]+) dB""")

    fun parseIndex(text: String) = text.lineSequence().mapNotNull { line ->
        val (name, path, source) = entry.matchEntire(line)?.destructured ?: return@mapNotNull null
        if (".." in path || !path.contains('/')) null else Headphone(name, source, path)
    }.toList()

    private fun fetch(path: String, maxBytes: Int): String {
        check(!Stores.settings.value.offlineMode)
        return http.newCall(Request.Builder().url(root + path).build()).execute().use { response ->
            check(response.isSuccessful)
            val bytes = response.body.byteStream().readNBytes(maxBytes + 1)
            check(bytes.size <= maxBytes)
            bytes.toString(Charsets.UTF_8)
        }
    }

    suspend fun index() = runInterruptible(Dispatchers.IO) {
        val cache = Paths.dir.resolve("autoeq-index.md")
        val previous = runCatching { parseIndex(cache.readText()) }.getOrNull().orEmpty()
        if (previous.isNotEmpty() && (Stores.settings.value.offlineMode ||
                System.currentTimeMillis() - cache.lastModified() < TimeUnit.DAYS.toMillis(7))) return@runInterruptible previous
        try {
            val text = fetch("INDEX.md", 4_000_000)
            val parsed = parseIndex(text)
            check(parsed.isNotEmpty())
            runCatching { cache.writeText(text) }
            parsed
        } catch (e: Exception) {
            previous.ifEmpty { throw e }
        }
    }

    suspend fun profile(device: Headphone) = runInterruptible(Dispatchers.IO) {
        val file = device.path.substringAfterLast('/') + "%20FixedBandEQ.txt"
        parsePreset(device.model, fetch(device.path + "/" + file, 16_384), AudioEffects.bandFreqs)
    }

    // libVLC can use different center frequencies. Interpolate gain on a logarithmic axis.
    fun parsePreset(name: String, text: String, frequencies: List<Float>): EqualizerPreset {
        val preamp = text.substringAfter("Preamp: ").substringBefore(" dB").toFloat()
        val bands = gain.findAll(text).map { it.groupValues[1].toFloat() to it.groupValues[2].toFloat() }.toList()
        require(preamp.isFinite() && bands.size == 10 && bands.zipWithNext().all { it.first.first < it.second.first })
        require(bands.all { it.first in 1f..24000f && it.second.isFinite() })
        val values = frequencies.map { hz ->
            val right = bands.indexOfFirst { it.first >= hz }
            when (right) {
                -1 -> bands.last().second
                0 -> bands.first().second
                else -> {
                    val (a, x) = bands[right - 1]
                    val (b, y) = bands[right]
                    x + (y - x) * ln(hz / a) / ln(b / a)
                }
            }.coerceIn(-20f, 20f)
        }
        return EqualizerPreset("AutoEq · $name", preamp.coerceIn(-20f, 20f), values)
    }
}
