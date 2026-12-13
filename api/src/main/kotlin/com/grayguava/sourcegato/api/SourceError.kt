package com.grayguava.sourcegato.api

/** A failure from a source, normalised so callers never see provider types. */
public sealed interface SourceError {
    /** No network, or the request never got an answer. */
    public data object Offline : SourceError

    /** The source refused the request (403/429). */
    public data class Refused(val status: Int) : SourceError

    /** The source answered with a bot check (LOGIN_REQUIRED / "a bot"). */
    public data object BotCheck : SourceError

    /** The track is unavailable: region-locked, taken down, or private. */
    public data class Unavailable(val reason: String) : SourceError

    /** The source answered, but not in the shape expected. */
    public data class Parse(val message: String, val cause: Throwable? = null) : SourceError

    /** This source does not offer [operation]. */
    public data class Unsupported(val operation: String) : SourceError
}
