package com.grayguava.sourcegato.links

import com.grayguava.sourcegato.api.links.ResolvedLink
import com.grayguava.sourcegato.net.Http
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * A song link from another service (Apple Music, Deezer, Tidal, Amazon
 * Music, SoundCloud, or a universal link page), read for the song's title
 * and artist so the same song can be found elsewhere. A Deezer track is
 * read from Deezer's own catalogue; anything else goes to UniTune, which
 * converts links between services. Failures answer null, never throw
 * (cancellation aside).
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

    /** The song [url] names, or null when neither Deezer nor UniTune knows it. */
    public suspend fun resolve(url: String): ResolvedLink? {
        DEEZER_TRACK.find(url)?.groupValues?.get(1)?.toLongOrNull()?.let { id ->
            deezer.track(id)?.let { return ResolvedLink(it.title, it.artist) }
        }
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

    private suspend fun get(url: String): String? = try {
        http.text(url, headers = mapOf("User-Agent" to userAgent))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private companion object {
        const val UNITUNE: String = "https://api.unitune.art/v1-alpha.1/links"
        val json: Json = Json { ignoreUnknownKeys = true }
        val DEEZER_TRACK: Regex = Regex("""deezer\.com/(?:[a-z]{2}/)?track/(\d+)""")
        val HOSTS: List<String> = listOf(
            "music.apple.com", "itunes.apple.com", "deezer.com", "deezer.page.link", "link.deezer.com",
            "tidal.com", "listen.tidal.com", "music.amazon.", "soundcloud.com", "on.soundcloud.com",
            "song.link", "album.link", "odesli.co", "unitune.art", "pandora.com", "napster.com",
        )
    }
}
