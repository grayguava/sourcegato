package com.grayguava.sourcegato.api.links

/** The song a shared music link names, as `:links` resolved it. */
public data class ResolvedLink(
    public val title: String,
    public val artist: String,
)
