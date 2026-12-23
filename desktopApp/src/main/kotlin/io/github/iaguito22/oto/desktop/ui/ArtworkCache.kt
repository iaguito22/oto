package io.github.iaguito22.oto.desktop.ui

import io.github.iaguito22.oto.playback.videoArtwork

/** LRU limitada por memoria estimada y por entradas; las vistas mantienen sus propias referencias. */
internal class ArtworkCache<V>(private var maxBytes:Long,private var maxEntries:Int=96,private val sizeOf:(V)->Long) {
    private val entries=LinkedHashMap<String,V>(16,.75f,true)
    private var bytes=0L

    @Synchronized fun get(key:String):V?=entries[key]
    @Synchronized fun put(key:String,value:V) {
        entries.remove(key)?.let { bytes-=sizeOf(it) }
        val weight=sizeOf(value)
        if(weight<=maxBytes) { entries[key]=value;bytes+=weight }
        trim()
    }
    @Synchronized fun resize(limit:Long,entryLimit:Int=96) { require(limit>0 && entryLimit>0);maxBytes=limit;maxEntries=entryLimit;trim() }
    @Synchronized fun clear() { entries.clear();bytes=0L }
    private fun trim() {
        val iterator=entries.entries.iterator()
        while((bytes>maxBytes || entries.size>maxEntries) && iterator.hasNext()) {
            bytes-=sizeOf(iterator.next().value);iterator.remove()
        }
    }
}

internal fun artworkSize(pixels:Int):Int = when {
    pixels<=64 -> 64
    pixels<=128 -> 128
    pixels<=256 -> 256
    else -> 544
}

private val SIZE_PARAM = Regex("=w\\d+-h\\d+")

internal fun artworkUrl(url:String,size:Int):String =
    url.replace(SIZE_PARAM,"=w$size-h$size")

/** La misma carátula a cualquier tamaño da la misma clave. */
internal fun artworkKey(url:String):String = videoArtwork(url,big=true) ?: url.replace(SIZE_PARAM,"")

/** URLs a probar en orden: en las de vídeo, la nítida y, si no existe, la original. */
internal fun artworkCandidates(url:String,size:Int):List<String> =
    videoArtwork(url,big=size>=544)?.let { listOf(it,url) } ?: listOf(artworkUrl(url,size))

/** Lado corto al tamaño pedido: una carátula 16:9 conserva la misma altura que una cuadrada. */
internal fun artworkScaledSize(width:Int,height:Int,target:Int):Pair<Int,Int>? {
    val scale=target.toFloat()/minOf(width,height)
    if(scale>=.8f) return null
    return (width*scale).toInt().coerceAtLeast(1) to (height*scale).toInt().coerceAtLeast(1)
}
