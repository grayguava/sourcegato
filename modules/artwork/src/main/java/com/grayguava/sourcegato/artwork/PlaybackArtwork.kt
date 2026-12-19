package com.grayguava.sourcegato.artwork

import com.grayguava.sourcegato.api.artwork.PLAYER_ART_PX
import com.grayguava.sourcegato.api.artwork.artworkAt

/**
 * One high-resolution image per playing track, even if metadata arrives again
 * later. The one exception is a sharper catalogue cover found for this very
 * track while it plays, which replaces the first image once.
 *
 * Scalar-in like the rest of the module: the caller passes the track's stable
 * id and the art it already has. A local file's cover (a `file:` url) is never
 * replaced by a catalogue cover, as it is what was kept with the file.
 */
public class PlaybackArtwork(
    // The cover to start with, when it is better than the track's own: one already
    // saved for this track. A local file's cover stays, as it's what was kept with
    // the file, so a catalogue cover never replaces it.
    private val preferred: (trackId: String) -> String? = { null },
) {
    private var id: String? = null
    private var url: String? = null
    private var upgraded = false

    public fun choose(trackId: String, existingUrl: String?, betterUrl: String? = null): String? {
        if (id != trackId || url == null) {
            id = trackId
            upgraded = false
            url = (preferred(trackId) ?: existingUrl).artworkAt(PLAYER_ART_PX)
        }
        if (betterUrl != null && !upgraded && url?.startsWith("file:") != true) {
            upgraded = true
            url = betterUrl.artworkAt(PLAYER_ART_PX)
        }
        return url
    }

    public fun clear() {
        id = null
        url = null
        upgraded = false
    }
}
