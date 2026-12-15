package com.grayguava.sourcegato.artwork.providers

import com.grayguava.sourcegato.api.artwork.ArtworkSources
import com.grayguava.sourcegato.api.artwork.CoverAnswer
import com.grayguava.sourcegato.api.artwork.CoverProvider
import com.grayguava.sourcegato.api.artwork.CoverRequest

/**
 * The song's own cover, as the platform serves it.
 *
 * It answers [CoverAnswer.AlreadyThere] rather than a URL, because there is
 * nothing to fetch or replace: it stands in the order as the point where
 * "keep what the song came with" is decided. A catalogue above it may
 * replace that cover; one below it is never reached.
 *
 * The real YouTube Music sleeve lookup arrives with the future youtube
 * platform module behind this same [CoverProvider] slot.
 */
internal class YoutubeMusicCover : CoverProvider {
    override val id: String = ArtworkSources.YOUTUBE_MUSIC

    override suspend fun cover(request: CoverRequest): CoverAnswer = CoverAnswer.AlreadyThere(id)
}
