package com.grayguava.sourcegato.api.addons

/** One search row an addon returned. [declaredFormat] is the addon's claim, not a measurement. */
public data class AddonCandidate(
    public val id: String,
    public val title: String,
    public val artist: String,
    public val album: String? = null,
    public val durationMs: Long? = null,
    public val artworkUrl: String? = null,
    public val albumArtworkUrl: String? = null,
    public val declaredFormat: DeclaredFormat? = null,
    /** A direct stream URL the row itself carries, when the addon publishes one. */
    public val streamUrl: String? = null,
    /** Whether this row is the immersive (Dolby Atmos) mix rather than stereo. */
    public val atmos: Boolean = false,
    /** Whether the row's quality label names the hi-res tier. */
    public val hiRes: Boolean = false,
)

/**
 * Audio format as the addon declares it. Every field is a claim to be
 * checked against the actual bytes by the consumer; nothing here is
 * inferred from a URL.
 */
public data class DeclaredFormat(
    /** Container/codec name as declared, lowercased: `flac`, `opus`, `mp3`. */
    public val codec: String? = null,
    public val sampleRateHz: Int? = null,
    public val bitDepth: Int? = null,
    public val kbps: Int? = null,
    public val encrypted: Boolean = false,
    /** Container as declared (`flac`, `mp4`, ...), when the addon states one separately. */
    public val container: String? = null,
    /** Transport as declared: `hls`/`dash` normalized, or null for a direct file. */
    public val transport: String? = null,
    /** Whether the declared hints name an immersive (Dolby Atmos) mix. */
    public val atmos: Boolean = false,
) {
    /**
     * Whether the declared codec is a lossless one. Decided on the codec
     * alone; unknown codec means unknown, not false.
     */
    public val isLossless: Boolean?
        get() = codec?.lowercase()?.let { it in LOSSLESS_CODECS }

    private companion object {
        val LOSSLESS_CODECS: Set<String> = setOf("flac", "alac", "wav", "aiff", "ape", "wv", "dsf", "dff")
    }
}
