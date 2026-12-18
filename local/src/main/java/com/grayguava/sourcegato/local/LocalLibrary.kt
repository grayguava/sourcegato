package com.grayguava.sourcegato.local

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.grayguava.sourcegato.api.Track
import com.grayguava.sourcegato.api.local.LocalSources
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Audio files on the device, read from MediaStore.
 *
 * Tracks come back as [Track]s owned by [LocalSources.LOCAL], with the raw
 * MediaStore id as [Track.nativeId]. Reading needs the consumer's audio
 * permission; a [SecurityException] from the query propagates, so the
 * permission UX stays the consumer's.
 */
public class LocalLibrary(private val context: Context) {

    /** Every audio file on the device, ordered by title (case-insensitive). */
    public suspend fun tracks(): List<Track> = withContext(Dispatchers.IO) { query() }

    /** The content Uri playing the track with MediaStore id [nativeId]. */
    public fun contentUri(nativeId: String): Uri = ContentUris.withAppendedId(
        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
        nativeId.toLong(),
    )

    /** The content Uri playing [track]. */
    public fun uriFor(track: Track): Uri = contentUri(track.nativeId)

    private fun query(): List<Track> {
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
        )
        val cursor = context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            null,
            null,
            "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE",
        ) ?: return emptyList()
        val out = mutableListOf<Track>()
        cursor.use { c ->
            while (c.moveToNext()) {
                out += trackFromRow(
                    LocalRow(
                        id = c.getLong(0),
                        title = c.getString(1),
                        artist = c.getString(2),
                        album = c.getString(3),
                        albumId = c.getLong(4),
                        durationMs = c.getLong(5),
                    ),
                )
            }
        }
        return out
    }
}

/** One MediaStore row, before it becomes a [Track]. */
internal data class LocalRow(
    public val id: Long,
    public val title: String?,
    public val artist: String?,
    public val album: String?,
    public val albumId: Long,
    public val durationMs: Long,
)

/** [LocalRow] as a [Track]: unknown artists are named, art is the album-art Uri. */
internal fun trackFromRow(row: LocalRow): Track = Track(
    sourceId = LocalSources.LOCAL,
    nativeId = row.id.toString(),
    title = row.title.orEmpty(),
    artist = row.artist?.takeUnless { it == "<unknown>" } ?: "Unknown artist",
    thumbnailUrl = "content://media/external/audio/albumart/${row.albumId}",
    durationText = formatDuration(row.durationMs),
    albumName = row.album,
)

/** Milliseconds as `m:ss`, minutes unbounded (a long recording shows `95:04`). */
internal fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(Locale.ROOT, s / 60, s % 60)
}
