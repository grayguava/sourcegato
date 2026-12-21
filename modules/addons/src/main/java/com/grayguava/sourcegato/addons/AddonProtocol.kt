package com.grayguava.sourcegato.addons

import com.grayguava.sourcegato.api.addons.AddonCandidate
import com.grayguava.sourcegato.api.addons.AddonManifest
import com.grayguava.sourcegato.api.addons.AddonQualityTier
import com.grayguava.sourcegato.api.addons.AddonSetting
import com.grayguava.sourcegato.api.addons.AddonSettingOption
import com.grayguava.sourcegato.api.addons.AddonStream
import com.grayguava.sourcegato.api.addons.DeclaredFormat
import kotlin.math.roundToLong
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * The documented BitChord add-on wire format: three GETs returning JSON.
 * Parsers are lenient about shapes that carry the same meaning (booleans
 * as 0/1, durations in fractional seconds) and strict about identity
 * (a manifest without an id is not an addon).
 */
internal object AddonProtocol {

    private val json = Json {
        isLenient = true
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
    }

    fun parseManifest(body: String): AddonManifest {
        val root = rootObject(body) ?: throw AddonRejectedException("Not an addon manifest")
        val id = root.field("id")?.takeIf { it.isNotBlank() }
            ?: throw AddonRejectedException("Not an addon manifest")
        return AddonManifest(
            id = id,
            name = root.field("name")?.takeIf { it.isNotBlank() } ?: id,
            version = root.field("version"),
            resources = root.array("resources").mapNotNull { it.text() },
            settings = root.array("settings").mapNotNull { (it as? JsonObject)?.let(::settingOf) },
            allowDownloads = root.boolFlex("allowDownloads") ?: true,
            checkValidLossless = root.boolFlex("checkValidLossless") ?: false,
            bitchordAuth = root.boolFlex("bitchordAuth") ?: false,
        )
    }

    fun parseSearch(body: String): List<AddonCandidate> {
        val root = rootObject(body) ?: return emptyList()
        // Some servers answer a search with a top-level error (refused device,
        // auth required) instead of tracks; that is a refusal, not an empty result.
        errorOf(root)?.let { throw AddonRejectedException(it) }
        val tracks = root["tracks"] as? JsonArray ?: root["results"] as? JsonArray ?: return emptyList()
        return tracks.filterNot { (it as? JsonObject)?.get("video") == JsonPrimitive(true) }
            .mapNotNull { (it as? JsonObject)?.let(::candidateOf) }
    }

    internal fun errorOf(root: JsonObject): String? {
        val element = root["error"] ?: return null
        val text = (element as? JsonObject)?.field("message") ?: element.text()
        return text?.takeIf { it.isNotBlank() }
    }

    fun parseStream(body: String): AddonStream {
        val root = rootObject(body) ?: throw AddonRejectedException("Not an addon stream answer")
        val rawUrl = root.field("url") ?: root.field("streamUrl")
        val declaredTransport = transportOf(
            root.field("manifest") ?: root.field("mediaType") ?: root.field("format"),
        )
        val isPackaged = rawUrl != null && declaredTransport != null
        return AddonStream(
            url = rawUrl?.takeUnless { isPackaged },
            manifestUrl = if (isPackaged) rawUrl else (root.field("manifestUrl") ?: root.field("manifest")),
            format = declaredFormatOf(root) ?: DeclaredFormat(),
            error = errorOf(root),
        )
    }

    /**
     * Query parameters for one request: every declared setting's default,
     * with `quality` resolved for [tier]. At the top tier a valid listener
     * pick wins, otherwise the first listed option (addons order their
     * options best-first in practice; BitChord does not word-match here).
     * Below the top tier the pick does not apply: the option best matching
     * the tier by word, else the first option.
     */
    fun parameters(manifest: AddonManifest, tier: AddonQualityTier, pickedQuality: String?): Map<String, String> {
        val params = LinkedHashMap<String, String>()
        for (setting in manifest.settings) {
            val value = if (setting.key == "quality") {
                chooseQuality(setting, tier, pickedQuality) ?: setting.defaultValue
            } else {
                setting.defaultValue
            }
            if (value != null) params[setting.key] = value
        }
        return params
    }

    private fun chooseQuality(setting: AddonSetting, tier: AddonQualityTier, picked: String?): String? {
        if (setting.options.isEmpty()) return picked ?: setting.defaultValue
        val values = setting.options.map { it.value }
        if (tier == AddonQualityTier.LOSSLESS) {
            picked?.takeIf { it in values }?.let { return it }
            // A pick the addon stopped listing is dropped; then prefer an
            // option that names the lossless tier, else the first listed.
            setting.options.firstOrNull {
                val text = "${it.value} ${it.label.orEmpty()}".lowercase()
                "lossless" in text || "hifi" in text || "hi-res" in text || "hires" in text || "flac" in text
            }?.let { return it.value }
            return values.firstOrNull()
        }
        val keywords = when (tier) {
            AddonQualityTier.HIGH -> listOf("high", "320", "normal")
            AddonQualityTier.LOW -> listOf("low", "96", "128", "min")
            AddonQualityTier.LOSSLESS -> emptyList()
        }
        values.firstOrNull { it.equals(tier.name, ignoreCase = true) }?.let { return it }
        for (word in keywords) {
            setting.options.firstOrNull {
                word in it.value.lowercase() || word in (it.label?.lowercase() ?: "")
            }?.let { return it.value }
        }
        return values.firstOrNull()
    }

    private fun settingOf(o: JsonObject): AddonSetting? {
        val key = o.field("key")?.takeIf { it.isNotBlank() } ?: return null
        return AddonSetting(
            key = key,
            defaultValue = (o["default"] as? JsonPrimitive)?.contentOrNull,
            options = o.array("options").mapNotNull { option ->
                val row = option as? JsonObject ?: return@mapNotNull null
                val value = row.field("value") ?: return@mapNotNull null
                AddonSettingOption(value = value, label = row.field("label") ?: row.field("title"))
            },
        )
    }

    private fun candidateOf(o: JsonObject): AddonCandidate? {
        val id = o.field("id") ?: o["id"]?.text() ?: return null
        val title = o.field("title")?.takeIf { it.isNotBlank() } ?: return null
        val format = declaredFormatOf(o)
        val atmosText = listOfNotNull(
            o.field("audioQuality"),
            o.field("audioMode"),
            (o["audioModes"] as? JsonArray)?.joinToString(" ") { it.text().orEmpty() },
            o.field("format"),
            format?.codec,
        ).joinToString(" ")
        return AddonCandidate(
            id = id,
            title = title,
            artist = artistOf(o),
            album = (o["album"] as? JsonObject)?.field("title")
                ?: (o["album"] as? JsonObject)?.field("name")
                ?: o.field("album"),
            durationMs = o["duration"]?.jsonPrimitive?.doubleOrNull?.let { (it * 1000).roundToLong() },
            artworkUrl = o.field("artworkURL") ?: o.field("artworkUrl"),
            albumArtworkUrl = o.field("albumArtworkURL") ?: o.field("albumArtworkUrl"),
            declaredFormat = format,
            streamUrl = o.field("streamURL") ?: o.field("streamUrl"),
            atmos = (o.boolFlex("atmos") ?: false) || ATMOS_HINT.containsMatchIn(atmosText),
            hiRes = HI_RES_HINT.containsMatchIn("${o.field("audioQuality").orEmpty()} ${o.field("format").orEmpty()}"),
        )
    }

    private fun artistOf(o: JsonObject): String =
        o.field("artist") ?: (o["artist"] as? JsonObject)?.field("name") ?: ""

    private fun declaredFormatOf(o: JsonObject): DeclaredFormat? {
        val qualityText = listOfNotNull(
            o.field("quality"),
            o.field("streamQuality"),
            o.field("audioQuality"),
            o.field("format"),
        ).joinToString(" ")
        val statedCodec = (o.field("codec") ?: o.field("fileCodec"))?.lowercase()?.takeIf { it.isNotBlank() }
        val statedContainer = (o.field("container") ?: o.field("containerFormat"))?.lowercase()?.takeIf { it.isNotBlank() }
        val codec = statedCodec
            ?: o.field("format")?.lowercase()?.takeIf { it.isNotBlank() }
            ?: o.field("audioQuality")?.lowercase()?.takeIf { it.isNotBlank() }
        val kbps = o.field("kbps")?.toIntOrNull()
            ?: o["bitrate"]?.jsonPrimitive?.doubleOrNull?.takeIf { it > 0 }?.let { rate ->
                if (rate > 3_000) (rate / 1000).toInt() else rate.toInt()
            }
            ?: KBPS_LABEL.find(qualityText)?.groupValues?.get(1)?.toIntOrNull()
        val sampleRateHz = o["sampleRate"]?.jsonPrimitive?.doubleOrNull?.takeIf { it > 0 }?.let { rate ->
            if (rate < 1000) (rate * 1000).toInt() else rate.toInt()
        } ?: o.field("sampleRateHz")?.toIntOrNull()
            ?: o.field("sample_rate")?.toIntOrNull()
            ?: KHZ_LABEL.find(qualityText)?.groupValues?.get(1)?.toDoubleOrNull()
                ?.takeIf { it > 0 }?.let { (it * 1000).toInt() }
        val bitDepth = o["bitDepth"]?.jsonPrimitive?.doubleOrNull?.takeIf { it > 0 }?.toInt()
            ?: o.field("bit_depth")?.toIntOrNull()
            ?: BIT_DEPTH_LABEL.find(qualityText)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 8..32 }
        val encrypted = when (val element = o["encrypted"]) {
            null -> false
            is JsonPrimitive -> element.booleanOrNull
                ?: element.content.let { it.isNotBlank() && !it.equals("false", true) && !it.equals("none", true) }
            else -> true
        }
        val audioModesText = listOfNotNull(
            o.field("audioMode"),
            (o["audioModes"] as? JsonArray)?.joinToString(" ") { it.text().orEmpty() },
        ).joinToString(" ")
        val format = DeclaredFormat(
            codec = codec,
            sampleRateHz = sampleRateHz,
            bitDepth = bitDepth,
            kbps = kbps,
            encrypted = encrypted,
            container = statedContainer,
            transport = transportOf(o.field("manifest") ?: o.field("mediaType") ?: o.field("format")),
            atmos = (o.boolFlex("atmos") ?: false) ||
                ATMOS_HINT.containsMatchIn("$qualityText $audioModesText ${statedCodec.orEmpty()}"),
        )
        return format.takeIf {
            it.codec != null || it.kbps != null || it.sampleRateHz != null ||
                it.bitDepth != null || it.encrypted || it.container != null ||
                it.transport != null || it.atmos
        }
    }

    private fun transportOf(stated: String?): String? = when (stated?.trim()?.lowercase()) {
        "hls", "m3u8", "application/x-mpegurl", "application/vnd.apple.mpegurl" -> "hls"
        "dash", "mpd", "application/dash+xml" -> "dash"
        else -> null
    }

    private fun rootObject(body: String): JsonObject? =
        runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()

    private fun JsonObject.field(name: String): String? = this[name]?.jsonPrimitive?.contentOrNull

    private fun JsonObject.array(name: String): List<JsonElement> = this[name] as? JsonArray ?: emptyList()

    private fun JsonObject.boolFlex(name: String): Boolean? {
        val prim = this[name] as? JsonPrimitive ?: return null
        prim.booleanOrNull?.let { return it }
        return when (prim.contentOrNull?.lowercase()) {
            "true", "1" -> true
            "false", "0" -> false
            else -> null
        }
    }

    private fun JsonElement.text(): String? =
        (this as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private val KBPS_LABEL = Regex("""(\d{2,4})\s*kbps""", RegexOption.IGNORE_CASE)
    private val KHZ_LABEL = Regex("""([\d.]+)\s*kHz""", RegexOption.IGNORE_CASE)
    private val BIT_DEPTH_LABEL = Regex("""(\d{1,2})\s*-?\s*bit""", RegexOption.IGNORE_CASE)
    private val ATMOS_HINT = Regex("""atmos|dolby|eac3[_-]?joc|ec-?3""", RegexOption.IGNORE_CASE)
    private val HI_RES_HINT = Regex("""hi[-_ ]?res|24[-_ ]?bit""", RegexOption.IGNORE_CASE)
}
