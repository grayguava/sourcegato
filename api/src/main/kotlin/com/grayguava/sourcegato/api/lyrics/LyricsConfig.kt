package com.grayguava.sourcegato.api.lyrics

/** One entry in a [LyricsConfig]: a source [id] (see [LyricsSources]), and whether it may be asked. */
public data class SourceToggle(val id: String, val enabled: Boolean = true)

/** The bundled lyrics sources, by stable id. Ids never change; labels are the host app's business. */
public object LyricsSources {
    public const val LRC_RED: String = "lrc_red"
    public const val PAXSENIX: String = "paxsenix"
    public const val LRCLIB: String = "lrclib"
    public const val LYRICSPLUS: String = "lyricsplus"
    public const val BETTERLYRICS: String = "betterlyrics"
    public const val SIMPMUSIC: String = "simpmusic"
    public const val KUGOU: String = "kugou"
    public const val NETEASE: String = "netease"
    public const val UNISON: String = "unison"

    /** YouTube captions, asked only when the host wires a [CaptionProvider] in. */
    public const val YOUTUBE_CAPTIONS: String = "youtube_captions"

    /** Default talking order; lrc.red and Paxsenix first, as the most exact. */
    public val DEFAULT_ORDER: List<String> = listOf(
        LRC_RED, PAXSENIX, LRCLIB, LYRICSPLUS, BETTERLYRICS, SIMPMUSIC, KUGOU, NETEASE, UNISON,
    )
}

/**
 * What the host app wants from the lyrics service: which sources may be
 * asked, in what order. Order breaks ties between answers of equal rank;
 * [preferWordSynced] says whether to keep looking past a line-synced answer
 * for a word-by-word one. Sources missing from [sources] are appended in
 * [LyricsSources.DEFAULT_ORDER] order; unknown ids are ignored.
 */
public data class LyricsConfig(
    val sources: List<SourceToggle> = LyricsSources.DEFAULT_ORDER.map(::SourceToggle),
    val preferWordSynced: Boolean = true,
    /** Host-supplied providers, woven into [sources] by their [LyricsProvider.id]. */
    val customProviders: List<LyricsProvider> = emptyList(),
)
