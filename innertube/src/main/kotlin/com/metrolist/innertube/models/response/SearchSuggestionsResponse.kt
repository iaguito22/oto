package com.metrolist.innertube.models.response

import com.metrolist.innertube.models.MusicResponsiveListItemRenderer
import com.metrolist.innertube.models.YTItem
import com.metrolist.innertube.pages.SearchSuggestionPage
import kotlinx.serialization.Serializable

/**
 * Lo que sale al escribir en el buscador. Los textos sugeridos no se leen: Oto solo enseña lo que se puede poner.
 * YouTube contesta de dos formas a la misma pregunta: por secciones o, a veces, con todo en un estante.
 */
@Serializable
data class SearchSuggestionsResponse(
    val contents: List<Content>? = null,
) {
    @Serializable
    data class Content(
        val searchSuggestionsSectionRenderer: Section? = null,
        val sectionListRenderer: Shelves? = null,
    )

    @Serializable
    data class Shelves(
        val contents: List<Shelf>? = null,
    )

    @Serializable
    data class Shelf(
        val musicShelfRenderer: Section? = null,
    )

    @Serializable
    data class Section(
        val contents: List<Item>? = null,
    )

    @Serializable
    data class Item(
        val musicResponsiveListItemRenderer: MusicResponsiveListItemRenderer? = null,
    )

    fun items(): List<YTItem> =
        contents.orEmpty()
            .flatMap { c -> listOfNotNull(c.searchSuggestionsSectionRenderer) + c.sectionListRenderer?.contents.orEmpty().mapNotNull { it.musicShelfRenderer } }
            .flatMap { it.contents.orEmpty() }
            .mapNotNull { it.musicResponsiveListItemRenderer?.let(SearchSuggestionPage::fromMusicResponsiveListItemRenderer) }
            .distinctBy { it.id }
}
