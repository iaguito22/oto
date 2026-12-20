package io.github.iaguito22.oto.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoArtworkTest {
    private val small = "https://i.ytimg.com/vi/r0WTNZAthHM/hqdefault.jpg?sqp=-oaymwEWCJADEOEBIAQqCggAEOADGC0guwJIWg&rs=AMzJL3lQb2F9"

    @Test fun videoThumbnailsGetTheSharpVersion() {
        assertEquals("https://i.ytimg.com/vi/r0WTNZAthHM/maxresdefault.jpg", videoArtwork(small, big = true))
        assertEquals("https://i.ytimg.com/vi/r0WTNZAthHM/mqdefault.jpg", videoArtwork(small, big = false))
        assertEquals("https://i.ytimg.com/vi/r0WTNZAthHM/maxresdefault.jpg", videoArtwork("https://i9.ytimg.com/vi_webp/r0WTNZAthHM/sddefault.webp", big = true))
    }

    @Test fun albumCoversAreNotVideos() {
        assertNull(videoArtwork("https://lh3.googleusercontent.com/x=w544-h544-l90-rj", big = true))
        assertNull(videoArtwork("https://i.ytimg.com/pl_c/PL3ZvQKWIt0QpNSlniTh1umMoh3912s55N/studio_square_thumbnail.jpg", big = true))
    }
}
