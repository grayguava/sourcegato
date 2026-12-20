package com.grayguava.sourcegato.links

import com.grayguava.sourcegato.api.links.ResolvedLink
import com.grayguava.sourcegato.net.Http
import java.net.URI
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** What an Apple Music link names: its storefront, song id (when stated), and path slug. */
internal data class AppleLink(
    public val storefront: String,
    public val songId: String?,
    public val slug: String?,
)

/**
 * A song link from another service (Apple Music, Deezer, Tidal, Amazon
 * Music, SoundCloud, or a universal link page), read for the song's title
 * and artist so the same song can be found elsewhere. Resolution order:
 * a Deezer track is read from Deezer's own catalogue, an Apple Music link
 * is read directly from Apple (iTunes lookup, then the page title, then
 * a slug search), and anything else goes to UniTune, which converts links
 * between services. Failures fall through to the next step and answer
 * null, never throw (cancellation aside).
 */
public class MusicLinks(
    private val http: Http,
    private val userAgent: String = "sourcegato (+https://github.com/grayguava/sourcegato)",
) {
    private val deezer: Deezer = Deezer(http)

    /** The link in [text] when it points at a service this can read, else null. */
    public fun linkIn(text: String?): String? {
        val raw = text?.let { Regex("""https?://\S+""").find(it)?.value } ?: return null
        val host = runCatching { URI(raw).host }.getOrNull()?.lowercase()?.removePrefix("www.") ?: return null
        return raw.takeIf { HOSTS.any { h -> if (h.endsWith(".")) host.startsWith(h) else host == h || host.endsWith(".$h") } }
    }

    /** The song [url] names, or null when no step in the resolution order knows it. */
    public suspend fun resolve(url: String): ResolvedLink? {
        DEEZER_TRACK.find(url)?.groupValues?.get(1)?.toLongOrNull()?.let { id ->
            deezer.track(id)?.let { return ResolvedLink(it.title, it.artist) }
        }
        resolveApple(url)?.let { return it }
        val body = get(
            UNITUNE.toHttpUrl().newBuilder().addQueryParameter("url", url).build().toString(),
        ) ?: return null
        return parseUniTune(body)
    }

    /** UniTune's answer: the entity the link named, with its title and artist. */
    internal fun parseUniTune(body: String): ResolvedLink? {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val key = root["entityUniqueId"]?.jsonPrimitive?.contentOrNull ?: return null
        val entity = (root["entitiesByUniqueId"] as? JsonObject)?.get(key) as? JsonObject ?: return null
        val title = entity["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        return ResolvedLink(title, entity["artistName"]?.jsonPrimitive?.contentOrNull.orEmpty())
    }

    /** The storefront, song id and slug an Apple Music [url] carries, or null off Apple hosts. */
    internal fun parseAppleLink(url: String): AppleLink? {
        val httpUrl = url.toHttpUrlOrNull() ?: return null
        val host = httpUrl.host.lowercase(Locale.ROOT).removePrefix("www.")
        if (host !in APPLE_HOSTS) return null
        val segments = httpUrl.pathSegments.filter { it.isNotBlank() }
        val first = segments.firstOrNull()
        val hasStorefront = first != null && first.matches(Regex("[A-Za-z]{2}"))
        val storefront = if (hasStorefront) first!!.lowercase(Locale.ROOT) else "us"
        val rest = if (hasStorefront) segments.drop(1) else segments
        val trailingNumeric = rest.lastOrNull()?.takeIf { it.all(Char::isDigit) }
        val songId = httpUrl.queryParameter("i")?.takeIf { it.isNotBlank() } ?: trailingNumeric
        val slug = when {
            trailingNumeric != null && rest.size > 1 -> rest[rest.lastIndex - 1]
            trailingNumeric != null -> null
            else -> rest.lastOrNull()
        }?.takeUnless { it.lowercase(Locale.ROOT) in APPLE_TYPE_WORDS }
        if (songId == null && slug == null) return null
        return AppleLink(storefront, songId, slug)
    }

    /** An iTunes lookup answer: its first song result, blank-guarded. */
    internal fun parseAppleLookup(body: String): ResolvedLink? {
        val song = appleResults(body).firstOrNull { it.field("kind") == "song" } ?: return null
        val title = song.field("trackName")?.takeIf { it.isNotBlank() } ?: return null
        val artist = song.field("artistName")?.takeIf { it.isNotBlank() } ?: return null
        return ResolvedLink(title, artist)
    }

    /** An Apple page's `og:title` ("<title> by <artist> on Apple Music"), split on the last " by ". */
    internal fun parseOgTitle(html: String): ResolvedLink? {
        val raw = OG_TITLE_CONTENT_FIRST.find(html)?.groupValues?.get(1)
            ?: OG_TITLE_PROPERTY_FIRST.find(html)?.groupValues?.get(1)
            ?: return null
        val text = unescapeHtml(raw).trim().removeSuffix(" on Apple Music")
        val split = text.lastIndexOf(" by ")
        if (split <= 0) return null
        val title = text.substring(0, split).trim().takeIf { it.isNotBlank() } ?: return null
        val artist = text.substring(split + 4).trim().takeIf { it.isNotBlank() } ?: return null
        return ResolvedLink(title, artist)
    }

    /** The search result whose normalized track name equals the normalized [slug], or null. */
    internal fun parseSlugSearch(body: String, slug: String): ResolvedLink? {
        val wanted = normalizeForMatch(slug)
        if (wanted.isBlank()) return null
        return appleResults(body)
            .mapNotNull { row ->
                val title = row.field("trackName")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val artist = row.field("artistName")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                ResolvedLink(title, artist)
            }
            .firstOrNull { normalizeForMatch(it.title) == wanted }
    }

    private fun normalizeForMatch(text: String): String =
        text.lowercase(Locale.ROOT)
            .replace('-', ' ')
            .filter { it.isLetterOrDigit() || it.isWhitespace() }
            .split(Regex("""\s+"""))
            .filter { it.isNotEmpty() }
            .joinToString(" ")

    private fun appleResults(body: String): List<JsonObject> {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return emptyList()
        val results = root["results"] as? JsonArray ?: return emptyList()
        return results.mapNotNull { it as? JsonObject }
    }

    private fun JsonObject.field(name: String): String? = this[name]?.jsonPrimitive?.contentOrNull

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

    private suspend fun resolveApple(url: String): ResolvedLink? {
        val link = parseAppleLink(url) ?: return null
        link.songId?.let { id ->
            val lookupUrl = ITUNES_LOOKUP.toHttpUrl().newBuilder()
                .addQueryParameter("id", id)
                .addQueryParameter("entity", "song")
                .addQueryParameter("country", link.storefront)
                .build().toString()
            get(lookupUrl)?.let { parseAppleLookup(it) }?.let { return it }
        }
        getBrowser(url)?.let { parseOgTitle(it) }?.let { return it }
        link.slug?.takeIf { it.isNotBlank() }?.let { slug ->
            val searchUrl = ITUNES_SEARCH.toHttpUrl().newBuilder()
                .addQueryParameter("term", slug.replace('-', ' '))
                .addQueryParameter("entity", "song")
                .addQueryParameter("country", link.storefront)
                .addQueryParameter("limit", "10")
                .build().toString()
            get(searchUrl)?.let { parseSlugSearch(it, slug) }?.let { return it }
        }
        return null
    }

    private suspend fun get(url: String): String? = try {
        http.text(url, headers = mapOf("User-Agent" to userAgent))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private suspend fun getBrowser(url: String): String? = try {
        http.text(url, headers = mapOf("User-Agent" to BROWSER_USER_AGENT), limit = PAGE_LIMIT_BYTES)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private companion object {
        const val UNITUNE: String = "https://api.unitune.art/v1-alpha.1/links"
        const val ITUNES_LOOKUP: String = "https://itunes.apple.com/lookup"
        const val ITUNES_SEARCH: String = "https://itunes.apple.com/search"
        const val BROWSER_USER_AGENT: String =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
        const val PAGE_LIMIT_BYTES: Long = 4_194_304L
        val json: Json = Json { ignoreUnknownKeys = true }
        val DEEZER_TRACK: Regex = Regex("""deezer\.com/(?:[a-z]{2}/)?track/(\d+)""")
        val OG_TITLE_PROPERTY_FIRST: Regex =
            Regex("""<meta[^>]*property=["']og:title["'][^>]*content=["']([^"']*)["']""", RegexOption.IGNORE_CASE)
        val OG_TITLE_CONTENT_FIRST: Regex =
            Regex("""<meta[^>]*content=["']([^"']*)["'][^>]*property=["']og:title["']""", RegexOption.IGNORE_CASE)
        val APPLE_HOSTS: Set<String> = setOf("music.apple.com", "itunes.apple.com")
        val APPLE_TYPE_WORDS: Set<String> = setOf("song", "album", "playlist", "artist", "music-video")
        val HOSTS: List<String> = listOf(
            "music.apple.com", "itunes.apple.com", "deezer.com", "deezer.page.link", "link.deezer.com",
            "tidal.com", "listen.tidal.com", "music.amazon.", "soundcloud.com", "on.soundcloud.com",
            "song.link", "album.link", "odesli.co", "unitune.art", "pandora.com", "napster.com",
        )
    }
}
