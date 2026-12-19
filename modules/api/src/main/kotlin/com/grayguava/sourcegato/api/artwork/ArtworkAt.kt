package com.grayguava.sourcegato.api.artwork

/**
 * Artwork at a given pixel size.
 *
 * Each image host writes the size its own way: YouTube Music in a `w…-h…`
 * suffix, Apple in the last path part (masters up to 3000px), Deezer as
 * `…x…-` (up to 1200px), and the Cover Art Archive as a fixed 250, 500 or
 * 1200. Asking above a host's ceiling returns its largest copy; a cover the
 * archive has only at 500px stays 500px when 1200 is asked for.
 *
 * The size is the caller's to choose, in both directions: up, because a host's
 * advertised size can fall short of what the screen draws and asking for more
 * is free; down, because a thumbnail left at the advertised size costs far
 * more bytes than the square it fills.
 */
public fun String?.artworkAt(px: Int): String? = this?.let { url ->
    when {
        ".mzstatic.com/" in url -> url.replace(APPLE_SIZE, "/${px.coerceAtMost(3000)}x${px.coerceAtMost(3000)}bb.jpg")
        ".dzcdn.net/" in url -> url.replace(DEEZER_SIZE, "/${px.coerceAtMost(1200)}x${px.coerceAtMost(1200)}-")
        "coverartarchive.org/" in url && !url.endsWith("-500") -> url.replace(CAA_SIZE, "/front-${if (px <= 250) 250 else if (px <= 500) 500 else 1200}")
        else -> url.replace(SIZE_HINT, "w$px-h$px")
    }
}

private val SIZE_HINT = Regex("""w\d+-h\d+""")
private val APPLE_SIZE = Regex("""/\d+x\d+[a-z]*\.(?:jpg|jpeg|png|webp)$""")
private val DEEZER_SIZE = Regex("""/\d+x\d+-""")
private val CAA_SIZE = Regex("""/front-\d+$""")

/** Artwork for a list row — about 140px on a 3x screen. */
public const val ROW_ART_PX: Int = 160

/** Artwork for a shelf card. */
public const val CARD_ART_PX: Int = 480

/** Artwork for a page header, drawn near enough full width. */
public const val HEADER_ART_PX: Int = 720

/** Artwork handed to a media session (lock screen, notification, auto). */
public const val NOTIFICATION_ART_PX: Int = 544

/** Artwork for the full player, the largest rung on the ladder. */
public const val PLAYER_ART_PX: Int = 1400
