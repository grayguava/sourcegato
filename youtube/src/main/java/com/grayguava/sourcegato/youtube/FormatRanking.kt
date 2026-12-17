package com.grayguava.sourcegato.youtube

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Opus matches AAC at about two thirds the rate: YouTube's Opus is variable,
 * so its figure often reads under AAC 140's while sounding clearly better.
 */
internal const val OPUS_EFFICIENCY: Double = 1.5

/** One audio entry of a player response, before its URL has been unlocked. */
public class Audio(
    public val url: String?,
    public val signatureCipher: String?,
    public val kbps: Int,
    public val mimeType: String,
) {
    /**
     * YouTube's Opus is always carried in WebM and its AAC always in MP4 —
     * there is no Opus-in-MP4 on this endpoint — so the container the mime
     * type names is enough to tell the two ladders apart, and the container
     * is the thing a download actually cares about.
     */
    public val isAac: Boolean get() = "mp4" in mimeType.lowercase(Locale.ROOT)
    public val isOpus: Boolean get() = "opus" in mimeType.lowercase(Locale.ROOT)

    /** Bitrate in AAC-equivalent terms: Opus matches AAC at about two thirds the rate. */
    public val qualityScore: Double get() = if (isOpus) kbps * OPUS_EFFICIENCY else kbps.toDouble()
}

/**
 * One muxed (audio+video in one file) entry of a player response: what a
 * plain progressive player can consume without demuxing. [height] is the
 * ranking key; codec preference breaks ties (av01 > vp9 > avc1 for quality
 * per bit, roughly).
 */
public class Video(
    public val url: String?,
    public val signatureCipher: String?,
    public val kbps: Int,
    public val mimeType: String,
    public val height: Int,
    public val width: Int?,
    public val fps: Int?,
    public val codec: String?,
) {
    public val isMp4: Boolean get() = "mp4" in mimeType.lowercase(Locale.ROOT)
    public val isWebm: Boolean get() = "webm" in mimeType.lowercase(Locale.ROOT)

    /** Codec preference at equal height, higher is better. */
    public val codecRank: Int get() = when {
        codec?.contains("av01") == true -> 3
        codec?.contains("vp9") == true -> 2
        codec?.contains("avc1") == true -> 1
        else -> 0
    }

    /** Resolution first, then codec, then bitrate, unciphered ahead on ties. */
    public val qualityScore: Double
        get() = height * 10_000.0 + codecRank * 1_000.0 + kbps.coerceAtMost(9_999)
}

/**
 * Durable loudness backing for [FormatRanking]: what the host persists across
 * process restarts (YouTube's per-video loudness, learned from player
 * responses). The resolver keeps an in-memory copy regardless; this is the
 * cross-restart half, and the host owns its storage format.
 */
public interface LoudnessStore {
    public fun get(videoId: String): Double?
    public fun put(videoId: String, db: Double)

    public companion object {
        /** No persistence: loudness lives for the process only. */
        public val None: LoudnessStore = object : LoudnessStore {
            override fun get(videoId: String): Double? = null
            override fun put(videoId: String, db: Double) = Unit
        }
    }
}

/**
 * The formats a player response offers, and the order they are worth
 * trying in.
 *
 * The formats arrive as one list of equally good entries and nothing says
 * which is best, so this is where that becomes an order: the codec that
 * sounds better first, the bitrate the connection can afford first, and
 * anything over the ceiling last but still ahead of nothing.
 */
public class FormatRanking(
    private val loudnessStore: LoudnessStore = LoudnessStore.None,
    private val signatureSolverBroken: () -> Boolean = { false },
) {

    private fun audioFormats(response: JsonObject): List<Audio> {
        rememberLoudness(response)
        return audioFormatList(response)
    }

    /**
     * YouTube's loudness figure for each track it answered, in dB relative to
     * its playback reference (positive is louder). Kept for the process's
     * lifetime; playback turns it into one fixed gain per track, the way
     * YouTube itself normalizes.
     */
    private val loudness = ConcurrentHashMap<String, Double>()

    public fun loudnessDbFor(videoId: String): Double? = loudness[videoId] ?: loudnessStore.get(videoId)

    public fun keepLoudness(videoId: String, db: Double) {
        loudness[videoId] = db
        loudnessStore.put(videoId, db)
    }

    private fun rememberLoudness(response: JsonObject) {
        val id = response["videoDetails"]?.jsonObject?.str("videoId") ?: return
        // Some clients leave playerConfig out; the audio formats carry the
        // same figure, which is where InnerTubeX looks next too.
        val db = response["playerConfig"]?.jsonObject?.get("audioConfig")?.jsonObject
            ?.get("loudnessDb")?.jsonPrimitive?.doubleOrNull
            ?: response["streamingData"]?.jsonObject?.get("adaptiveFormats")?.jsonArray
                ?.map { it.jsonObject }
                ?.firstOrNull { it.str("mimeType")?.startsWith("audio/") == true && it["loudnessDb"] != null }
                ?.get("loudnessDb")?.jsonPrimitive?.doubleOrNull
            ?: return
        keepLoudness(id, db)
    }

    private fun audioFormatList(response: JsonObject): List<Audio> =
        response["streamingData"]?.jsonObject
            ?.get("adaptiveFormats")?.jsonArray
            ?.map { it.jsonObject }
            ?.filter { it.str("mimeType")?.startsWith("audio/") == true }
            ?.map {
                Audio(
                    url = it.str("url"),
                    signatureCipher = it.str("signatureCipher") ?: it.str("cipher"),
                    kbps = ((it.str("bitrate")?.toLongOrNull() ?: 0L) / 1000).toInt(),
                    mimeType = it.str("mimeType").orEmpty(),
                )
            }
            ?.filter { it.url != null || it.signatureCipher != null }
            .orEmpty()

    /**
     * What playback wants, best first: the formats the connection's ceiling
     * allows, in the order they are worth trying.
     *
     * A list rather than a single pick because unlocking can fail per format.
     */
    public fun rankForPlayback(response: JsonObject, maxKbps: Int): List<Audio> =
        rankByQuality(audioFormats(response), maxKbps)

    /**
     * [candidates] in the order they are worth attempting: the highest at or
     * under [maxKbps] first and the rest of the ladder descending from it, then
     * anything above the ceiling ascending — because a rung over budget still
     * beats no audio at all, and the cheapest such rung is the least wrong.
     *
     * Unciphered formats are preferred within a bitrate tie, and moved ahead of
     * ciphered ones outright once the signature solver has been found broken:
     * a ciphered format is then not merely more expensive, it is unplayable, and
     * ordering it first would spend the client's turn on a certainty.
     */
    private fun rankByQuality(candidates: List<Audio>, maxKbps: Int): List<Audio> {
        val order = compareByDescending<Audio> { it.url != null }
        val (withinBudget, overBudget) = candidates.partition { it.kbps <= maxKbps }
        // Ranked by how good it sounds, not by the raw bitrate: Opus is the
        // better codec, and YouTube's Opus is variable-rate, so its figure
        // often reads a little under AAC 140's while sounding clearly better.
        // AAC 256 (Premium's 141) still outranks Opus 160.
        val ranked = withinBudget.sortedWith(compareByDescending<Audio> { it.qualityScore }.then(order)) +
            overBudget.sortedWith(compareBy<Audio> { it.kbps }.then(order))
        return if (signatureSolverBroken()) ranked.sortedWith(order) else ranked
    }

    /**
     * What an app-private download wants: Opus at the download setting's own
     * ceiling. Exported downloads use [pickAac] instead.
     *
     * The ceiling comes in as an argument rather than being read here, and it is
     * a different setting from the one [rankForPlayback] uses. The quality
     * ceilings budget a *stream* — bytes spent again on every replay of a track
     * being listened to — and a file saved to the device is the opposite case:
     * paid for once, kept, played from disk forever after. Capping a permanent
     * artefact at whichever network happened to be in hand would bake a
     * temporary decision into it, so a download is capped by a decision made
     * about downloads, or not at all.
     */
    public fun pickOpus(response: JsonObject, maxKbps: Int): List<Audio> =
        rankByQuality(audioFormats(response).filter { it.isOpus }, maxKbps)

    /** AAC-in-MP4 is required when a download is exported through MediaStore.Audio. */
    public fun pickAac(response: JsonObject, maxKbps: Int): List<Audio> =
        rankByQuality(audioFormats(response).filter { it.isAac }, maxKbps)

    private fun muxedFormats(response: JsonObject): List<Video> {
        rememberLoudness(response)
        return muxedFormatList(response)
    }

    private fun muxedFormatList(response: JsonObject): List<Video> =
        response["streamingData"]?.jsonObject
            ?.get("formats")?.jsonArray
            ?.map { it.jsonObject }
            ?.filter { it.str("mimeType")?.startsWith("video/") == true }
            ?.map { row ->
                val mime = row.str("mimeType").orEmpty()
                Video(
                    url = row.str("url"),
                    signatureCipher = row.str("signatureCipher") ?: row.str("cipher"),
                    kbps = ((row.str("bitrate")?.toLongOrNull() ?: 0L) / 1000).toInt(),
                    mimeType = mime,
                    height = row["height"]?.jsonPrimitive?.let { runCatching { it.content.toInt() }.getOrNull() } ?: 0,
                    width = row["width"]?.jsonPrimitive?.let { runCatching { it.content.toInt() }.getOrNull() },
                    fps = row["fps"]?.jsonPrimitive?.let { runCatching { it.content.toInt() }.getOrNull() },
                    codec = row["mimeType"]?.let { mimeCodecOf(it) },
                )
            }
            ?.filter { it.url != null || it.signatureCipher != null }
            .orEmpty()

    private fun mimeCodecOf(mimeTypeElement: kotlinx.serialization.json.JsonElement?): String? {
        val mime = (mimeTypeElement as? kotlinx.serialization.json.JsonPrimitive)?.content ?: return null
        val match = Regex("""codecs="([^"]+)"""").find(mime) ?: return null
        return match.groupValues[1].substringBefore(",").trim().takeIf { it.isNotEmpty() }
    }

    /**
     * Muxed formats worth trying for video playback, best first: highest
     * resolution at or under [maxHeightPx] first (then codec, then bitrate),
     * anything above the ceiling ascending after it — a rung over budget
     * still beats no picture. [maxHeightPx] <= 0 means no ceiling.
     * Unciphered formats lead ties; with the solver broken they lead outright.
     */
    public fun rankVideo(response: JsonObject, maxHeightPx: Int): List<Video> {
        val candidates = muxedFormats(response)
        val order = compareByDescending<Video> { it.url != null }
        val ranked = if (maxHeightPx <= 0) {
            candidates.sortedWith(
                compareByDescending<Video> { it.height }
                    .thenByDescending { it.codecRank }
                    .thenByDescending { it.kbps }
                    .then(order),
            )
        } else {
            val (withinBudget, overBudget) = candidates.partition { it.height <= maxHeightPx }
            withinBudget.sortedWith(
                compareByDescending<Video> { it.height }
                    .thenByDescending { it.codecRank }
                    .thenByDescending { it.kbps }
                    .then(order),
            ) + overBudget.sortedWith(
                compareBy<Video> { it.height }
                    .thenByDescending { it.codecRank }
                    .then(order),
            )
        }
        return if (signatureSolverBroken()) ranked.sortedWith(order) else ranked
    }

    private fun JsonObject.str(key: String): String? = this[key]?.jsonPrimitive?.content
}
