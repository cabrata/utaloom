package com.utaloom.innertube

import com.utaloom.innertube.models.response.GetSearchSuggestionsResponse
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchSuggestionsTest {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val section = """
        {"contents":[{"searchSuggestionRenderer":{
            "suggestion":{"runs":[{"text":"daft","bold":true},{"text":" punk"}]},
            "navigationEndpoint":{}
        }}]}
    """.trimIndent()

    @Test fun readsDirectAndNestedSuggestionsWithoutAssumingSectionOrder() {
        val direct = """{"searchSuggestionsSectionRenderer":$section}"""
        val nested = """{"sectionListRenderer":{"contents":[{},{"musicShelfRenderer":$section}]}}"""
        for (layout in listOf(direct, nested)) {
            val response = json.decodeFromString<GetSearchSuggestionsResponse>(
                """{"contents":[{"trackingParams":"ignore"},$layout]}"""
            )
            val runs = response.items.single().searchSuggestionRenderer!!.suggestion.runs!!
            assertEquals("daft punk", runs.joinToString("") { it.text })
        }
    }
}
