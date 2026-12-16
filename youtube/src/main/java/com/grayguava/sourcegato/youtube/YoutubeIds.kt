package com.grayguava.sourcegato.youtube

import java.util.Locale

/** Stable platform id for YouTube / YouTube Music tracks and pages. */
public const val YOUTUBE_SOURCE_ID: String = "youtube"

/** Compilation and missing-credit labels are not a recording's performing artist. */
internal fun isPlaceholderArtist(name: String?): Boolean {
    val key = name.orEmpty().trim().replace(Regex("\\s*-\\s*Topic$", RegexOption.IGNORE_CASE), "")
        .lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
    return key in setOf("", "variousartist", "variousartists", "va", "unknownartist", "unknown", "artist")
}

/** Prefer explicit credits without inventing a name if the source only has a placeholder. */
internal fun preferredArtist(vararg names: String?): String =
    names.firstOrNull { !isPlaceholderArtist(it) }?.trim()
        ?: names.firstOrNull { !it.isNullOrBlank() }?.trim()
        ?: "Unknown artist"
