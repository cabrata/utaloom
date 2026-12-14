package com.utaloom.innertube.models.response

import com.utaloom.innertube.models.SearchSuggestionsSectionRenderer
import kotlinx.serialization.Serializable

@Serializable
data class GetSearchSuggestionsResponse(
    val contents: List<Content>?,
) {
    @Serializable
    data class Content(
        val searchSuggestionsSectionRenderer: SearchSuggestionsSectionRenderer? = null,
        val sectionListRenderer: SectionList? = null,
    )

    @Serializable
    data class SectionList(val contents: List<Shelf> = emptyList())

    @Serializable
    data class Shelf(val musicShelfRenderer: SearchSuggestionsSectionRenderer? = null)

    // WEB_REMIX returns either direct sections or shelves nested in a section list.
    val items: List<SearchSuggestionsSectionRenderer.Content>
        get() = contents.orEmpty().flatMap { section ->
            section.searchSuggestionsSectionRenderer?.contents
                ?: section.sectionListRenderer?.contents.orEmpty().flatMap { it.musicShelfRenderer?.contents.orEmpty() }
        }
}
