package io.github.iaguito22.oto.importer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YouTubeLinkTest {
    private val video = "dQw4w9WgXcQ"
    private val list = "PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf"

    @Test fun playlistLinksFromBothSites() {
        for (l in listOf(
            "https://music.youtube.com/playlist?list=$list",
            "https://www.youtube.com/playlist?list=$list&si=abc",
            "youtube.com/playlist?list=$list",
            "https://m.youtube.com/playlist?list=$list",
            "https://music.youtube.com/browse/VL$list",
            "  https://music.youtube.com/playlist?list=$list  ",
        )) assertEquals(l, YouTubeLink(null, list), YouTubeLink.parse(l))
    }

    @Test fun albumsShareAsPlaylists() {
        val album = "OLAK5uy_kRWX0Mg0qbs9ZMvC1kOTzXaw2-6JSbmlk"
        assertEquals(YouTubeLink(null, album), YouTubeLink.parse("https://music.youtube.com/playlist?list=$album"))
    }

    @Test fun songLinks() {
        for (l in listOf(
            "https://music.youtube.com/watch?v=$video",
            "https://www.youtube.com/watch?v=$video&t=42s",
            "https://youtu.be/$video?si=xyz",
            "https://www.youtube.com/shorts/$video",
            "https://www.youtube.com/embed/$video",
        )) assertEquals(l, YouTubeLink(video, null), YouTubeLink.parse(l))
    }

    @Test fun songSharedFromAListKeepsBoth() {
        assertEquals(YouTubeLink(video, list), YouTubeLink.parse("https://music.youtube.com/watch?v=$video&list=$list"))
    }

    @Test fun automaticMixesAreNotLists() {
        assertEquals(YouTubeLink(video, null), YouTubeLink.parse("https://music.youtube.com/watch?v=$video&list=RDAMVM$video"))
        assertNull(YouTubeLink.parse("https://music.youtube.com/playlist?list=RDMMabc"))
    }

    @Test fun officialYouTubeMusicListsStartWithRdToo() {
        val official = "RDCLAK5uy_kmPRjHDECIcuVwnKsx2Ng7fyNgFKWNJFs"
        assertEquals(YouTubeLink(null, official), YouTubeLink.parse("https://music.youtube.com/playlist?list=$official"))
    }

    @Test fun anythingElseIsAQuery() {
        for (q in listOf(
            "", "daft punk", "youtube", "youtube.com", "https://music.youtube.com/",
            "https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M",
            "https://evil.com/watch?v=$video", "https://youtube.com.evil.com/watch?v=$video",
            "https://www.youtube.com/watch?v=short", "https://music.youtube.com/channel/UC123",
            "youtube.com/watch?v=$video y algo más",
        )) assertNull(q, YouTubeLink.parse(q))
    }
}
