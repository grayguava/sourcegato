package com.grayguava.sourcegato.youtube

import android.content.SharedPreferences
import java.util.concurrent.ConcurrentHashMap

/**
 * Tracks that were swapped to a better stream mid-play. They're queued on
 * their upgraded URI from then on, which keeps their better copy under its
 * own cache key, apart from the copy they started on.
 *
 * Instance form over an injected [SharedPreferences] (the host owns its name
 * and init); without prefs it lives for the process only.
 */
public class UpgradedTracks(private val prefs: SharedPreferences? = null) {
    private val ids = ConcurrentHashMap.newKeySet<String>()

    init {
        prefs?.getStringSet(KEY, null)?.let(ids::addAll)
    }

    public fun contains(videoId: String): Boolean = videoId in ids

    public fun add(videoId: String) {
        if (!ids.add(videoId)) return
        if (ids.size > MAX) ids.take(ids.size - MAX).forEach(ids::remove)
        prefs?.edit()?.putStringSet(KEY, HashSet(ids))?.apply()
    }

    public fun remove(videoId: String) {
        if (!ids.remove(videoId)) return
        prefs?.edit()?.putStringSet(KEY, HashSet(ids))?.apply()
    }

    private companion object {
        const val KEY = "ids"
        const val MAX = 2_000
    }
}
