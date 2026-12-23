package com.grayguava.sourcegato.links

import com.grayguava.sourcegato.api.links.ImportedPlaylist
import com.grayguava.sourcegato.api.links.ImportedTrack
import com.grayguava.sourcegato.net.Http
import java.net.URI
import java.util.Locale
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Public Tidal playlists, read from the embed player page
 * (`embed.tidal.com/playlists/<uuid>`), which the main site's oEmbed
 * points at and which is server-rendered: header (title, cover) plus
 * one `<list-item>` row per track (title, artists, `m:ss` duration).
 * Metadata only — resolving tracks to a playable catalogue is the
 * consumer's matching work. Failures answer null (cancellation aside).
 *
 * The embed renders its first tracks server-side (50 observed, no
 * anonymous paging past them); longer playlists return the embedded
 * prefix, with the stated total filled in from the main page's JSON-LD
 * when it can be read.
 */
public class TidalPlaylists(private val http: Http) {

    /** The public playlist [idOrUrl] names (bare UUID or a Tidal playlist URL), or null. */
    public suspend fun playlist(idOrUrl: String): ImportedPlaylist? {
        val parsed = extractPlaylistId(idOrUrl) ?: return null
        val html = try {
            http.text(parsed.embedUrl, headers = BROWSER_HEADERS, limit = PAGE_LIMIT_BYTES)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return null
        }
        val playlist = parseEmbed(html) ?: return null
        // The embed caps at its first rows and states no total; the main
        // page's JSON-LD does. Best-effort second fetch, only to name the
        // truncation — a failure there leaves the count unknown, never
        // fails the import.
        return if (playlist.totalTracks == null) {
            playlist.copy(totalTracks = fetchStatedCount(parsed.id))
        } else {
            playlist
        }
    }

    private suspend fun fetchStatedCount(id: String): Int? = try {
        val shell = http.text("$MAIN_BASE/$id", headers = BROWSER_HEADERS, limit = SHELL_LIMIT_BYTES)
        numTracks(shell)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** Everything [playlist] needs from a link: the playlist UUID and its embed URL. */
    public data class TidalPlaylistLink(
        public val id: String,
        public val embedUrl: String,
    )

    internal fun parseEmbed(html: String): ImportedPlaylist? {
        val title = TITLE.find(html)?.groupValues?.get(1)?.let(::cleanText)?.takeIf { it.isNotBlank() }
            ?: return null
        val tracks = TRACK_ROW.findAll(html).mapNotNull { match ->
            val row = match.value
            if (!PRODUCT_TYPE_TRACK.containsMatchIn(row)) return@mapNotNull null
            val trackTitle = TITLE_SLOT.find(row)?.groupValues?.get(1)?.let(::cleanText)
                ?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val artists = ARTIST_LINK.findAll(row)
                .map { cleanText(it.groupValues[1]) }
                .filter { it.isNotBlank() }
                .joinToString(", ")
            val durationS = DURATION_SLOT.find(row)?.groupValues?.get(1)?.let(::durationSeconds)
            ImportedTrack(title = trackTitle, artist = artists, durationS = durationS)
        }.toList()
        if (tracks.isEmpty()) return null
        return ImportedPlaylist(
            title = title,
            tracks = tracks,
            coverUrl = coverUrlOf(html),
            totalTracks = numTracks(html),
        )
    }

    /** Stated track count from the JSON-LD (`"numTracks":50`), when present. */
    private fun numTracks(html: String): Int? =
        NUM_TRACKS.find(html)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }

    private fun coverUrlOf(html: String): String? {
        // Header cover-art srcset; take the largest declared width.
        val tagEnd = COVER_TAG.find(html)?.range?.last ?: return ogImage(html)
        val tag = html.substring(0, tagEnd + 1)
        SRCSET_ATTR.find(tag)?.groupValues?.get(1)?.let { srcset ->
            SRCSET_ENTRY.findAll(srcset)
                .mapNotNull { m ->
                    val url = m.groupValues[1].trim()
                    val width = m.groupValues[2].toIntOrNull() ?: 0
                    url to width
                }
                .maxByOrNull { it.second }
                ?.first
                ?.takeIf { it.isNotBlank() }
                ?.let { return it }
        }
        SRC_ATTR.find(tag)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }?.let { return it }
        return ogImage(html)
    }

    private fun ogImage(html: String): String? =
        OG_IMAGE.find(html)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }

    private fun durationSeconds(text: String): Long? {
        val parts = text.trim().split(":")
        if (parts.size != 2) return null
        val minutes = parts[0].toLongOrNull() ?: return null
        val seconds = parts[1].toLongOrNull() ?: return null
        if (seconds !in 0..59) return null
        return (minutes * 60 + seconds).takeIf { it > 0 }
    }

    private fun cleanText(raw: String): String {
        val withoutTags = Regex("""<[^>]+>""").replace(raw, "")
        return unescapeHtml(withoutTags).replace(Regex("""\s+"""), " ").trim()
    }

    private fun unescapeHtml(text: String): String {
        var out = text
        out = Regex("""&#x([0-9a-fA-F]+);""").replace(out) { m ->
            m.groupValues[1].toIntOrNull(16)?.let { runCatching { String(Character.toChars(it)) }.getOrNull() } ?: m.value
        }
        out = Regex("""&#(\d+);""").replace(out) { m ->
            m.groupValues[1].toIntOrNull()?.let { runCatching { String(Character.toChars(it)) }.getOrNull() } ?: m.value
        }
        return out
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
    }

    public companion object {
        /**
         * Parses a bare playlist UUID, a `tidal.com/playlist/<uuid>` URL
         * (any `*.tidal.com` host), or an embed URL, into id + embed URL.
         */
        public fun extractPlaylistId(input: String): TidalPlaylistLink? {
            val trimmed = input.trim()
            if (trimmed.isEmpty()) return null
            if (PLAYLIST_ID.matches(trimmed)) {
                return TidalPlaylistLink(trimmed, "$EMBED_BASE/$trimmed")
            }
            val httpUrl = trimmed.toHttpUrlOrNull() ?: return null
            val host = httpUrl.host.lowercase(Locale.ROOT).removePrefix("www.")
            if (!isTidalHost(host)) return null
            val segments = httpUrl.pathSegments.filter { it.isNotBlank() }
            val playlistIdx = when {
                "playlist" in segments -> segments.indexOf("playlist")
                "playlists" in segments -> segments.indexOf("playlists")
                else -> return null
            }
            if (playlistIdx + 1 >= segments.size) return null
            val id = segments[playlistIdx + 1].takeIf { PLAYLIST_ID.matches(it) } ?: return null
            return TidalPlaylistLink(id, "$EMBED_BASE/$id")
        }

        private fun isTidalHost(host: String): Boolean = host == "tidal.com" || host.endsWith(".tidal.com")

        private val PLAYLIST_ID = Regex(
            """[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}""",
        )
        private val TITLE = Regex(
            """<h1[^>]*class="[^"]*media-album[^"]*"[^>]*>.*?<a[^>]*>(.*?)</a>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        private val TRACK_ROW = Regex("""<list-item\b.*?</list-item>""", RegexOption.DOT_MATCHES_ALL)
        private val PRODUCT_TYPE_TRACK = Regex("""product-type="track"""", RegexOption.IGNORE_CASE)
        private val TITLE_SLOT = Regex(
            """slot="title"[^>]*>(.*?)</span>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        private val ARTIST_LINK = Regex("""<a[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
        private val DURATION_SLOT = Regex(
            """slot="duration"[^>]*>([^<]+)</time>""",
            RegexOption.IGNORE_CASE,
        )
        private val COVER_TAG = Regex(
            """<img[^>]*class="cover-art"[^>]*>""",
            RegexOption.IGNORE_CASE,
        )
        private val SRCSET_ATTR = Regex("""srcset="([^"]+)"""", RegexOption.IGNORE_CASE)
        private val SRC_ATTR = Regex("""\bsrc="([^"]+)"""", RegexOption.IGNORE_CASE)
        private val SRCSET_ENTRY = Regex("""(\S+)\s+(\d+)w""")
        private val OG_IMAGE =
            Regex("""<meta[^>]*property="og:image"[^>]*content="([^"]+)"""", RegexOption.IGNORE_CASE)
        private val NUM_TRACKS =
            Regex(""""numTracks"\s*:\s*(\d+)""", RegexOption.IGNORE_CASE)
        private const val EMBED_BASE: String = "https://embed.tidal.com/playlists"
        private const val MAIN_BASE: String = "https://tidal.com/playlist"
        private const val PAGE_LIMIT_BYTES: Long = 4_194_304L
        private const val SHELL_LIMIT_BYTES: Long = 262_144L
        private const val USER_AGENT: String =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
        private val BROWSER_HEADERS: Map<String, String> = mapOf("User-Agent" to USER_AGENT)
    }
}
