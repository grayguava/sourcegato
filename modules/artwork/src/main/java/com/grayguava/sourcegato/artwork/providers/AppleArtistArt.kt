package com.grayguava.sourcegato.artwork.providers

import com.grayguava.sourcegato.api.artwork.ArtistArt
import com.grayguava.sourcegato.api.artwork.ArtistArtProvider
import com.grayguava.sourcegato.artwork.normalizedName
import com.grayguava.sourcegato.net.Http
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.Request

/**
 * Finds an artist's header art on Apple Music by name: the public iTunes
 * search turns the name into an Apple Music artist, and that artist's
 * music.apple.com page carries its header in the JSON it embeds to hydrate
 * itself. That JSON isn't an API Apple publishes, so any surprise reads as
 * "no art".
 *
 * A search can return somebody else, so only an artist with the very name
 * asked for is taken. Answers, misses included, are remembered for the
 * session; a failed request isn't, so it is tried again next visit.
 *
 * The search goes through the caller's [Http], so it shares iTunes' spacing
 * timer with the song-info sheet and the Apple cover lookup.
 */
internal class AppleArtistArtProvider(private val http: Http) : ArtistArtProvider {

    override val id: String = "apple"

    private class Entry(val art: ArtistArt?, val rejected: Boolean = false)

    private val cache = object : LinkedHashMap<String, Entry>(REMEMBERED, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > REMEMBERED
    }

    /** What's already known for [artistName] without asking. */
    override fun cached(artistName: String): ArtistArt? =
        synchronized(cache) { cache[normalizedName(artistName)] }?.art

    override suspend fun art(artistName: String, evidenceTitles: List<String>): ArtistArt? {
        val key = normalizedName(artistName)
        if (key.isEmpty()) return null
        synchronized(cache) { cache[key] }?.let { return it.art }
        val entry = runCatching { lookup(artistName, key, evidenceTitles) }.getOrNull() ?: return null
        // An evidence rejection is not an answer about the name: don't
        // cache it, or a later evidence-less ask would read the miss.
        if (entry.art == null && entry.rejected) return null
        synchronized(cache) { cache[key] = entry }
        return entry.art
    }

    private suspend fun lookup(
        artistName: String,
        key: String,
        evidenceTitles: List<String>,
    ): Entry = withContext(Dispatchers.IO) {
        val searchBody = http.text(
            "https://itunes.apple.com/search?term=${URLEncoder.encode(artistName, "UTF-8")}&entity=musicArtist&limit=5",
            headers = mapOf("User-Agent" to USER_AGENT),
        )
        val results = Json.parseToJsonElement(searchBody).jsonObject["results"] as? JsonArray ?: JsonArray(emptyList())
        var page: String? = null
        for (item in results) {
            val row = item as? JsonObject ?: continue
            if (normalizedName(row.text("artistName").orEmpty()) == key) {
                page = row.text("artistLinkUrl")?.substringBefore('?')?.takeIf { it.isNotBlank() }
                    ?: (row["artistId"] as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 }?.let { "https://music.apple.com/us/artist/$it" }
                break
            }
        }
        if (page == null) return@withContext Entry(null)
        val html = http.text(page, headers = mapOf("User-Agent" to USER_AGENT))
        val art = parse(html) ?: return@withContext Entry(null)
        if (evidenceTitles.isNotEmpty() && !sharesTitle(topTitles(html), evidenceTitles)) {
            return@withContext Entry(null, rejected = true)
        }
        Entry(art)
    }

    /** Whether any of [evidence] names one of the artist page's top songs. */
    internal fun sharesTitle(top: List<String>, evidence: List<String>): Boolean {
        val known = evidence.mapTo(HashSet()) { normalizedName(it) }
        return top.any { normalizedName(it) in known }
    }

    /** Titles on the page's Top Songs shelf (the catalogue ground truth for evidence). */
    internal fun topTitles(html: String): List<String> {
        val root = rootOf(html) ?: return emptyList()
        val out = mutableListOf<String>()
        fun walk(node: JsonElement?) {
            when (node) {
                is JsonObject -> {
                    val header = node["tracksHeader"] as? JsonObject
                    // The shelf name sits at tracksHeader.titleLink.title on real pages.
                    val shelfTitle = listOfNotNull(
                        (header?.get("title") as? JsonPrimitive)?.contentOrNull,
                        (((header?.get("titleLink") as? JsonObject)?.get("title") as? JsonPrimitive)?.contentOrNull),
                    ).firstOrNull()
                    if (shelfTitle == "Top Songs") {
                        (node["tracks"] as? JsonArray)?.forEach { track ->
                            ((track as? JsonObject)?.get("title") as? JsonPrimitive)
                                ?.contentOrNull?.let(out::add)
                        }
                    }
                    for ((_, value) in node) walk(value)
                }
                is JsonArray -> for (item in node) walk(item)
                else -> Unit
            }
        }
        walk(root)
        return out
    }

    internal fun parse(html: String): ArtistArt? {
        val header = findHeader(rootOf(html)) ?: return null
        val hero = (header["artwork"] as? JsonObject ?: header["colorBackdropArtwork"] as? JsonObject)?.get("dictionary") as? JsonObject ?: return null
        val heroW = (hero["width"] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 } ?: return null
        val heroH = (hero["height"] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 } ?: return null
        val heroUrl = fill((hero["url"] as? JsonPrimitive)?.contentOrNull.orEmpty(), HERO_WIDTH, (HERO_WIDTH.toLong() * heroH / heroW).toInt()) ?: return null
        val clip = ((header["videoArtwork"] as? JsonObject)?.get("dictionary") as? JsonObject)?.get("motionArtistSquare1x1") as? JsonObject
        val video = (clip?.get("video") as? JsonPrimitive)?.contentOrNull?.takeIf { it.startsWith("http") }
        val wideKeys = sequenceOf("motionArtistFullscreen16x9", "motionArtistWide16x9")
        val wideDict = (header["wideVideoArtwork"] as? JsonObject)?.get("dictionary") as? JsonObject
        val wideClip = wideKeys.firstNotNullOfOrNull { wideDict?.get(it) as? JsonObject }
        val wideVideo = (wideClip?.get("video") as? JsonPrimitive)?.contentOrNull?.takeIf { it.startsWith("http") }
        // The clip on screen carries the colour: wide first, then square, then the still.
        val colours = (wideClip?.get("previewFrame") as? JsonObject)?.takeIf { wideVideo != null }
            ?: (clip?.get("previewFrame") as? JsonObject)?.takeIf { video != null }
            ?: hero
        val background = argb((colours["bgColor"] as? JsonPrimitive)?.contentOrNull) ?: argb((hero["bgColor"] as? JsonPrimitive)?.contentOrNull) ?: return null
        return ArtistArt(heroUrl, heroW.toFloat() / heroH, video, background, wideVideo)
    }

    private fun rootOf(html: String): JsonElement? {
        val marker = html.indexOf("id=\"serialized-server-data\"")
        if (marker < 0) return null
        val start = html.indexOf('>', marker) + 1
        val end = html.indexOf("</script>", start)
        if (start <= 0 || end < 0) return null
        return runCatching {
            Json.parseToJsonElement("{\"d\":${html.substring(start, end)}}").jsonObject["d"]
        }.getOrNull()
    }

    /** The first object anywhere in [node] with an `artistLogo` key: the page's header. */
    private fun findHeader(node: JsonElement?): JsonObject? {
        when (node) {
            is JsonObject -> {
                if (node.containsKey("artistLogo")) return node
                for ((_, value) in node) findHeader(value)?.let { return it }
            }
            is JsonArray -> for (item in node) findHeader(item)?.let { return it }
            else -> Unit
        }
        return null
    }

    /** Apple's colours are six hex digits with no prefix. */
    private fun argb(s: String?): Int? = s?.takeIf { it.length == 6 }?.toIntOrNull(16)?.let { 0xFF000000.toInt() or it }

    private fun fill(url: String, w: Int, h: Int): String? {
        if (url.isBlank() || "{w}" !in url) return null
        return url.replace("{w}", w.toString()).replace("{h}", h.toString()).replace("{c}", "bb").replace("{f}", "jpg")
    }

    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull

    private companion object {
        const val HERO_WIDTH = 1200
        const val REMEMBERED = 64
        const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"
    }
}
