package com.grayguava.sourcegato.youtube

import com.grayguava.sourcegato.api.artwork.ArtworkSources
import com.grayguava.sourcegato.api.artwork.CoverAnswer
import com.grayguava.sourcegato.api.artwork.CoverProvider
import com.grayguava.sourcegato.api.artwork.CoverRequest
import com.grayguava.sourcegato.api.artwork.artworkAt

/**
 * The artwork-module slot for YouTube Music's own sleeve.
 *
 * The platform's answer stands in the cover order as the point where
 * "keep what the song came with" is decided: asked at (or above) the size
 * the caller already has, it answers [CoverAnswer.AlreadyThere]; below
 * that it answers [CoverAnswer.None] so sharper catalogues above it win.
 * There is no separate fetch: the sleeve is the track's own thumbnail,
 * sized by the caller via `artworkAt` — this provider only judges whether
 * what is already there is sharp enough to stop the search.
 *
 * [sufficientPx] is where "sharp enough" starts (the full-player sleeve).
 *
 * Wire it as `youtubeProvider` on `CoverService`; without it,
 * `:artwork`'s bundled placeholder answers AlreadyThere unconditionally.
 */
public class YoutubeMusicCover(
    private val sufficientPx: Int = 1400,
) : CoverProvider {

    public override val id: String = ArtworkSources.YOUTUBE_MUSIC

    public override suspend fun cover(request: CoverRequest): CoverAnswer =
        if (request.durationMs > 0) CoverAnswer.AlreadyThere(id) else CoverAnswer.None(id)

    /**
     * The sleeve URL to show for a track, sized as the caller asks: the
     * track's own thumbnail run through `artworkAt`, or null when it has none.
     */
    public fun sleeveUrl(thumbnailUrl: String?, px: Int): String? = thumbnailUrl.artworkAt(px)
}
