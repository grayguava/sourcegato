package com.grayguava.sourcegato.artwork

import android.content.SharedPreferences

/**
 * The photo an artist's page showed, by the artist's browse id, kept for a
 * day. Coming back to the page, or opening it again tomorrow morning, shows
 * the same picture instead of choosing again and loading whichever picture
 * won this time.
 *
 * A better photo found meanwhile takes the place only once it is downloaded,
 * through [upgrade]; the day still counts from the first pin. The caller owns
 * the [SharedPreferences] (name and init); this store only reads/writes it.
 */
public class ArtistPhotos(private val prefs: SharedPreferences) {
    private companion object {
        const val KEEP_MS = 24 * 60 * 60 * 1000L
    }

    init {
        val now = System.currentTimeMillis()
        val stale = prefs.all.filter { (_, v) -> (v as? String)?.let(::parse)?.takeIf { now - it.first < KEEP_MS } == null }.keys
        if (stale.isNotEmpty()) prefs.edit().apply { stale.forEach(::remove) }.apply()
    }

    /** The photo shown for [browseId] within the last day, or null. */
    public fun pinned(browseId: String): String? {
        val (at, url) = prefs.getString(browseId, null)?.let(::parse) ?: return null
        return url.takeIf { System.currentTimeMillis() - at < KEEP_MS }
    }

    /** Keeps [url] for [browseId] unless a photo from the last day is already kept. */
    public fun pin(browseId: String, url: String) {
        if (pinned(browseId) == null) put(browseId, System.currentTimeMillis(), url)
    }

    /** Swaps in [url], downloaded and ready, for the next visit, keeping the time of the first. */
    public fun upgrade(browseId: String, url: String) {
        val at = prefs.getString(browseId, null)?.let(::parse)?.first ?: System.currentTimeMillis()
        put(browseId, at, url)
    }

    private fun put(browseId: String, at: Long, url: String) {
        prefs.edit().putString(browseId, "$at|$url").apply()
    }

    private fun parse(value: String): Pair<Long, String>? {
        val bar = value.indexOf('|')
        if (bar <= 0) return null
        val at = value.substring(0, bar).toLongOrNull() ?: return null
        val url = value.substring(bar + 1).takeIf { it.isNotEmpty() } ?: return null
        return at to url
    }
}
