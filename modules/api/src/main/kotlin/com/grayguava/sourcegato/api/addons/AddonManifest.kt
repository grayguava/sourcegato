package com.grayguava.sourcegato.api.addons

/** What an addon server says it is: identity, capabilities and switches. */
public data class AddonManifest(
    public val id: String,
    public val name: String,
    public val version: String? = null,
    public val resources: List<String> = emptyList(),
    public val settings: List<AddonSetting> = emptyList(),
    /** Whether the addon may serve downloads as well as playback. */
    public val allowDownloads: Boolean = true,
    /** Whether to only use this addon while a lossless-capable output is connected. */
    public val checkValidLossless: Boolean = false,
    /** Whether the addon requires proof the request comes from the official BitChord app. */
    public val bitchordAuth: Boolean = false,
) {
    /** Whether this manifest describes a searchable catalogue. */
    public val playable: Boolean get() = resources.isEmpty() || "search" in resources

    /** The addon's declared `quality` setting, when it declares one. */
    public val qualitySetting: AddonSetting? get() = settings.firstOrNull { it.key == "quality" }
}

/** One declared addon setting, sent back as a query parameter on every request. */
public data class AddonSetting(
    public val key: String,
    public val defaultValue: String? = null,
    public val options: List<AddonSettingOption> = emptyList(),
)

/** One selectable value of an [AddonSetting]. */
public data class AddonSettingOption(
    public val value: String,
    public val label: String? = null,
)
