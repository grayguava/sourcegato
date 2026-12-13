package com.grayguava.sourcegato.api.lyrics

/**
 * Timed captions for a video, supplied by whatever module owns the video
 * source. The lyrics module asks it under [LyricsSources.YOUTUBE_CAPTIONS]
 * when one is wired in, and never otherwise.
 */
public interface CaptionProvider {
    /** The captions for [videoId] timed to a recording [durationMs] long, or null when there are none. */
    public suspend fun captions(videoId: String, durationMs: Long): Lyrics?
}
