package com.metrolist.innertube

import com.metrolist.innertube.models.ArtistItem
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.models.response.SearchSuggestionsResponse
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchSuggestionsTest {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val thumb = """"thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[{"url":"https://x/y","width":60,"height":60}]}}}"""
    private fun column(text: String) = """{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"$text"}]}}}"""
    private val text = """{"searchSuggestionRenderer":{"suggestion":{"runs":[{"text":"queen"}]}}}"""
    private val artist = """{"musicResponsiveListItemRenderer":{$thumb,"flexColumns":[${column("Queen")}],"navigationEndpoint":{"browseEndpoint":{"browseId":"UC1","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ARTIST"}}}}}}"""
    private val song = """{"musicResponsiveListItemRenderer":{$thumb,"flexColumns":[${column("Bohemian Rhapsody")}],"playlistItemData":{"videoId":"abc"}}}"""

    private fun check(body: String) {
        val items = json.decodeFromString<SearchSuggestionsResponse>(body).items()
        assertEquals(listOf("UC1", "abc"), items.map { it.id })
        assertTrue(items[0] is ArtistItem)
        assertTrue(items[1] is SongItem)
    }

    @Test fun porSecciones() = check("""{"contents":[{"searchSuggestionsSectionRenderer":{"contents":[$text]}},{"searchSuggestionsSectionRenderer":{"contents":[$artist,$song]}}]}""")

    @Test fun enUnEstante() = check("""{"contents":[{"sectionListRenderer":{"contents":[{"musicShelfRenderer":{"contents":[$text,$artist,$song]}}]}}]}""")

    @Test fun sinNada() = assertTrue(json.decodeFromString<SearchSuggestionsResponse>("{}").items().isEmpty())
}
