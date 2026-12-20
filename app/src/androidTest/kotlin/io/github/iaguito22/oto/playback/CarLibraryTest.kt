package io.github.iaguito22.oto.playback

import android.graphics.BitmapFactory
import androidx.media3.session.MediaConstants
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.iaguito22.oto.OtoApp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CarLibraryTest {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as OtoApp

    @Test fun losIconosDelCocheSeAbrenSinRed() {
        val uris = CarTile.entries.map { CarArtworkProvider.tileUri(app, it) }
        assertEquals(uris.size, uris.distinct().size)
        for (uri in uris) {
            val bitmap = app.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it) }
            assertNotNull(uri.toString(), bitmap)
            assertEquals(320, bitmap.width)
            assertEquals(bitmap.width, bitmap.height)
        }
    }

    @Test fun lasPestanasYLosModosConservanSusAcciones() = runBlocking {
        val library = Library(app.prefs, app, djGenres = { listOf("House") })
        val tabs = library.children(Library.ROOT)
        assertEquals(listOf(Library.MUSIC, Library.DJ_MENU, Library.DOWNLOADS, Library.RECENT), tabs.map { it.mediaId })
        assertEquals(4, tabs.mapNotNull { it.mediaMetadata.artworkUri }.distinct().size)
        val modes = library.children(Library.DJ_MENU)
        assertEquals(listOf("dj", "dj|adhd", "dj|g|House"), modes.map { it.mediaId })
        assertEquals(3, modes.mapNotNull { it.mediaMetadata.artworkUri }.distinct().size)
        assertEquals(listOf("Modos DJ", "Modos DJ", "Tus géneros"), modes.map {
            it.mediaMetadata.extras?.getString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE)
        })
    }
}
