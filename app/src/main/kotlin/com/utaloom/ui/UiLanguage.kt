package com.utaloom.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.serialization.json.Json

internal val LocalUiLanguage = staticCompositionLocalOf { "en" }

// Keys are the English defaults. Translate at the point of display, never in stored IDs or service queries.
private val indonesian by lazy {
    val resource = checkNotNull(object {}.javaClass.getResourceAsStream("/i18n/id.json"))
    resource.bufferedReader().use { Json.decodeFromString<Map<String, String>>(it.readText()) }
}

private val count = Regex("""^(\d+) (songs?|tracks?|plays|minutes?|days?|artists?|downloads?|albums?|playlists?)(.*)$""")
private val units = mapOf("song" to "lagu", "track" to "lagu", "play" to "pemutaran", "minute" to "menit",
    "day" to "hari", "artist" to "artis", "download" to "unduhan", "album" to "album", "playlist" to "playlist")

internal fun translateUi(text: String, language: String): String {
    if (language != "id" || text.isEmpty()) return text
    indonesian[text]?.let { return it }
    if ('\n' in text) return text.lines().joinToString("\n") { translateUi(it, language) }
    count.matchEntire(text)?.let {
        val (number, unit, rest) = it.destructured
        return "$number ${units[unit.removeSuffix("s")] ?: unit}$rest"
    }
    for (separator in listOf(": ", " · ", " • ", " (")) {
        val at = text.indexOf(separator)
        if (at > 0) {
            val key = text.substring(0, at)
            val value = text.substring(at + separator.length)
            return (indonesian[key] ?: key) + separator + (indonesian[value] ?: value)
        }
    }
    return text
}

@Composable
internal fun tr(text: String): String = translateUi(text, LocalUiLanguage.current)

private val placeholder = Regex("""\{(\d+)}""")

@Composable
internal fun tr(template: String, vararg arguments: Any?): String =
    placeholder.replace(tr(template)) { arguments[it.groupValues[1].toInt()].toString() }
