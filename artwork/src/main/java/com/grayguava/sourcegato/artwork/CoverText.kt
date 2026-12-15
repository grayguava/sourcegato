package com.grayguava.sourcegato.artwork

import java.text.Normalizer
import java.util.Locale

/**
 * A title, artist or album reduced to what actually decides a match:
 * lowercase letters and digits, nothing else. Punctuation and spacing differ
 * between every catalogue's spelling of the same name, and none of it is a
 * difference worth missing a cover over.
 */
internal fun normalizeForMatch(s: String): String = s.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

/** Accent- and case-insensitive normal form, for comparing two names. */
internal fun normalizedName(s: String): String =
    Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD).filter { it.isLetterOrDigit() }
