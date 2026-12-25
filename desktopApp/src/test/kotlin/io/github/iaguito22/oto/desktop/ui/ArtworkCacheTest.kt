package io.github.iaguito22.oto.desktop.ui

import org.junit.Assert.*
import org.junit.Test

class ArtworkCacheTest {
    @Test fun evictsByMemoryAndRecencyAndShrinksImmediately() {
        val cache=ArtworkCache<String>(10) { it.length.toLong() }
        cache.put("a","aaaa");cache.put("b","bbbb")
        assertEquals("aaaa",cache.get("a"))
        cache.put("c","cccc")
        assertNull(cache.get("b"));assertNotNull(cache.get("a"))
        cache.resize(4)
        assertNull(cache.get("c"));assertEquals("aaaa",cache.get("a"))
        cache.put("huge","0123456789")
        assertNull(cache.get("huge"));assertNotNull(cache.get("a"))
        cache.put("a","a");cache.put("d","ddd")
        assertEquals("a",cache.get("a"));assertEquals("ddd",cache.get("d"))
    }
    @Test fun thumbnailsRespectPhysicalPixelsAndPreserveUrlOptions() {
        assertEquals(64,artworkSize(55));assertEquals(128,artworkSize(114))
        assertEquals(256,artworkSize(228));assertEquals(544,artworkSize(480))
        assertEquals("https://example.test/cover=w128-h128-l90-rj",artworkUrl("https://example.test/cover=w544-h544-l90-rj",128))
        assertEquals("https://example.test/cover.jpg",artworkUrl("https://example.test/cover.jpg",128))
    }
    @Test fun artistAvatarsResizeSquareParameterWithoutBreakingOtherUrls() {
        val avatar="https://yt3.ggpht.com/abc123=s800-c-k-c0x00ffffff-no-rj"
        val small="https://yt3.ggpht.com/abc123=s64-c-k-c0x00ffffff-no-rj"
        assertEquals(small,artworkUrl(avatar,64))
        assertEquals(listOf(small),artworkCandidates(avatar,64))
        assertEquals(artworkKey(avatar),artworkKey(small))
        assertEquals("https://yt3.ggpht.com/abc123=s64",artworkUrl("https://yt3.ggpht.com/abc123=s800",64))
        assertEquals("https://yt3.ggpht.com/abc123=s64?sqp=1",artworkUrl("https://yt3.ggpht.com/abc123=s800?sqp=1",64))
        assertEquals("https://example.test/cover=s800foo",artworkUrl("https://example.test/cover=s800foo",64))
        assertEquals("https://example.test/page?v=s800",artworkUrl("https://example.test/page?v=s800",64))
        assertEquals("https://example.test/page?v=w544-h544",artworkUrl("https://example.test/page?v=w544-h544",64))
    }
    @Test fun videoThumbnailsAskForTheSharpVersionAndFallBack() {
        val small="https://i.ytimg.com/vi/r0WTNZAthHM/hqdefault.jpg?sqp=-oaymwEWCJADEOEBIAQqCggAEOADGC0guwJIWg&rs=AMzJL3lQb2F9"
        assertEquals(listOf("https://i.ytimg.com/vi/r0WTNZAthHM/maxresdefault.jpg",small),artworkCandidates(small,544))
        assertEquals(listOf("https://i.ytimg.com/vi/r0WTNZAthHM/mqdefault.jpg",small),artworkCandidates(small,128))
        assertEquals(listOf("https://lh3.googleusercontent.com/x=w128-h128"),artworkCandidates("https://lh3.googleusercontent.com/x=w544-h544",128))
    }
    @Test fun wideArtworkKeepsTheHeightOfASquareCover() {
        assertEquals(967 to 544,artworkScaledSize(1280,720,544))
        assertEquals(544 to 544,artworkScaledSize(1200,1200,544))
        assertNull(artworkScaledSize(544,544,544))
        assertNull(artworkScaledSize(400,225,544))
    }
}
