package com.grayguava.sourcegato.artwork.providers

import java.text.Normalizer
import java.util.Locale

/** Lowercased, punctuation-stripped, whitespace-collapsed text for matching. */
internal fun normalize(text: String): String =
    Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

/** Splits a credited artist string on common separators. */
internal fun splitArtists(raw: String): List<String> =
    raw.split(Regex("\\s*,\\s*|\\s*&\\s*|\\s+×\\s+|\\s+x\\s+|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bfeaturing\\b|\\bwith\\b", RegexOption.IGNORE_CASE))
        .map { it.trim() }
        .filter { it.isNotBlank() }
