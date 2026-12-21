package com.grayguava.sourcegato.api.addons

/** A playable answer from an addon: a direct [url], a packaged [manifestUrl], or an [error]. */
public data class AddonStream(
    public val url: String? = null,
    public val manifestUrl: String? = null,
    public val format: DeclaredFormat = DeclaredFormat(),
    public val error: String? = null,
) {
    /** Whether either form of playable URL is present. */
    public val playable: Boolean get() = url != null || manifestUrl != null

    /** The declared transport (`hls`/`dash`), or null for a direct file. */
    public val transport: String? get() = format.transport
}

/** The quality tier asked of an addon. */
public enum class AddonQualityTier { LOSSLESS, HIGH, LOW }

/**
 * One configured addon source. The consumer owns the list: order,
 * enablement and persistence live in the app, not in `:addons`.
 */
public data class AddonSourceConfig(
    public val baseUrl: String,
    public val enabled: Boolean = true,
    /** The listener's pick for this addon's `quality` setting, when it declares one. */
    public val pickedQuality: String? = null,
)
