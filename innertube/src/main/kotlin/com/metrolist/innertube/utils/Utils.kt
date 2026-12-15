package com.metrolist.innertube.utils

import com.metrolist.innertube.YouTube
import com.metrolist.innertube.pages.LibraryPage
import com.metrolist.innertube.pages.PlaylistPage
import java.security.MessageDigest

@JvmName("completedLibrary")
suspend fun Result<PlaylistPage>.completed(): Result<PlaylistPage> = runCatching {
    val page = getOrThrow()
    val songs = page.songs.toMutableList()
    var continuation = page.songsContinuation
    val seenContinuations = mutableSetOf<String>()
    var requestCount = 0

    while (continuation != null) {
        check(requestCount++ < 50) { "Playlist pagination exceeded 50 requests" }
        check(seenContinuations.add(continuation)) { "Playlist pagination repeated a continuation" }

        val continuationPage = YouTube.playlistContinuation(continuation).getOrThrow()
        songs += continuationPage.songs
        continuation = continuationPage.continuation
    }
    PlaylistPage(
        playlist = page.playlist,
        songs = songs,
        songsContinuation = null,
        continuation = page.continuation
    )
}

@JvmName("completedPlaylist")
suspend fun Result<LibraryPage>.completed(): Result<LibraryPage> = runCatching {
    val page = getOrThrow()
    val items = page.items.toMutableList()
    var continuation = page.continuation
    val seenContinuations = mutableSetOf<String>()
    var requestCount = 0

    while (continuation != null) {
        check(requestCount++ < 50) { "Library pagination exceeded 50 requests" }
        check(seenContinuations.add(continuation)) { "Library pagination repeated a continuation" }

        val continuationPage = YouTube.libraryContinuation(continuation, isUploaded = page.isUploaded).getOrThrow()
        items += continuationPage.items
        continuation = continuationPage.continuation
    }
    page.copy(items = items, continuation = null)
}

fun ByteArray.toHex(): String = joinToString(separator = "") { eachByte -> "%02x".format(eachByte) }

fun sha1(str: String): String = MessageDigest.getInstance("SHA-1").digest(str.toByteArray()).toHex()

fun parseCookieString(cookie: String): Map<String, String> =
    cookie.split("; ")
        .filter { it.isNotEmpty() }
        .mapNotNull { part ->
            val splitIndex = part.indexOf('=')
            if (splitIndex == -1) null
            else part.substring(0, splitIndex) to part.substring(splitIndex + 1)
        }
        .toMap()

fun String.parseTime(): Int? {
    // YouTube Music returns duration with locale-dependent separators
    // (":" en-US, "." some locales, "," EU). Accept all without Regex or exceptions.
    val len = length
    if (len < 3) return null
    var p0 = 0
    var p1 = 0
    var p2 = 0
    var part = 0
    var digits = 0
    for (i in 0 until len) {
        val c = this[i]
        when {
            c in '0'..'9' -> {
                val d = c - '0'
                digits++
                if (digits > 6) return null
                when (part) {
                    0 -> p0 = p0 * 10 + d
                    1 -> p1 = p1 * 10 + d
                    else -> p2 = p2 * 10 + d
                }
            }
            c == ':' || c == '.' || c == ',' -> {
                if (digits == 0 || part >= 2) return null
                part++
                digits = 0
            }
            else -> return null
        }
    }
    if (digits == 0) return null
    return when (part) {
        1 -> p0 * 60 + p1
        2 -> p0 * 3600 + p1 * 60 + p2
        else -> null
    }
}
