package io.github.iaguito22.oto.dj

/** Catálogo vacío para pruebas sin red. */
object EmptyCatalog : Catalog {
    override suspend fun artist(id: String): ArtistInfo? = null
    override suspend fun songs(info: ArtistInfo): List<Track> = emptyList()
    override suspend fun radio(id: String): List<Track> = emptyList()
    override suspend fun find(name: String): String? = null
}
