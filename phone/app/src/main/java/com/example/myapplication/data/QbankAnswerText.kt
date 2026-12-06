package com.example.myapplication.data

import com.example.myapplication.crypto.UWorldCrypto

/**
 * Some imported packs leak the source's correct-answer marker into plaintext answer cells: every
 * one of the `+` answers in the radiology sample is also the row's `corrAns`. Strip that marker
 * for display, but never a `+` that carries meaning:
 *
 * - `v2:` payloads and plausible legacy base64 ciphertext are left alone (they are encrypted
 *   cells, not answers);
 * - signed numbers (`+5`, `+3.5`) and any value whose rest does not start with a letter are kept;
 * - `+ve` (clinical shorthand for "positive", optionally followed by more words) is kept, since
 *   removing the marker would invert its meaning;
 * - a bare `+` with nothing after it is kept rather than rendering an empty answer.
 *
 * HTML cells (`<p>+Pedicle</p>`) never reach the marker path; the content pipeline already
 * treats them as markup.
 */
internal fun stripImportedAnswerMarker(value: String): String {
    val trimmed = value.trimStart()
    if (!trimmed.startsWith("+")) return value
    if (trimmed.startsWith("v2:")) return value
    if (UWorldCrypto.couldBeLegacyCiphertext(value)) return value
    val rest = trimmed.substring(1).trimStart()
    if (rest.isEmpty()) return value
    val first = rest.first()
    if (first.isDigit() || !first.isLetter()) return value
    val firstWord = rest.takeWhile { !it.isWhitespace() }.trimEnd('.', ',', ';', ':')
    if (firstWord == "ve") return value
    return rest
}
