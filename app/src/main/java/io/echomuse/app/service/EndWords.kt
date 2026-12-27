package io.echomuse.app.service

import java.text.Normalizer
import java.util.Locale

/**
 * Bilingual (Spanish + English) end-of-call phrase matcher.
 *
 * Normalizes accents/diacritics, case, punctuation, spaces, repeated words,
 * and optional polite tails before exact matching against [goodbyes] and [firstOnly].
 */
object EndWords {
    val goodbyes: Set<String> = setOf(
        "adios",
        "hastaluego",
        "chao",
        "nosvemos",
        "cuelga",
        "colgar",
        "termina",
        "fin",
        "finaliza",
        "bye",
        "byebye",
        "goodbye",
        "endcall",
        "hangup",
        "thatsall",
        "esoestodo",
    )

    val firstOnly: Set<String> = setOf(
        "cancela",
        "cancelar",
        "nada",
        "olvidalo",
        "dejaloya",
        "dejalo",
        "para",
        "stop",
        "cancel",
        "nevermind",
        "nothing",
    )

    private val politeTails = arrayOf("porfavor", "gracias", "please")

    /**
     * Returns `true` when [text] is a recognized end-of-call utterance.
     *
     * @param firstUtterance When `true` (nothing else has been said in the call yet),
     *   cancellation words in [firstOnly] are also accepted.
     */
    fun matches(text: String, firstUtterance: Boolean = false): Boolean {
        val norm = normalize(text)
        if (norm.isEmpty()) return false
        if (norm in goodbyes) return true
        return firstUtterance && norm in firstOnly
    }

    /**
     * Normalizes [raw] to lowercase ASCII letters/digits, collapsing repeated words
     * and stripping optional trailing polite tails (`porfavor`, `gracias`, `please`).
     */
    fun normalize(raw: String): String {
        if (raw.isBlank()) return ""
        val folded = stripDiacritics(raw.lowercase(Locale.ROOT))

        // Split on whitespace/punctuation (excluding apostrophes inside words like "that's")
        // so consecutive duplicate words ("adiós, adiós") collapse cleanly before joining.
        val tokens = ArrayList<String>(4)
        val current = StringBuilder()
        for (ch in folded) {
            when {
                ch in 'a'..'z' || ch in '0'..'9' -> current.append(ch)
                ch == '\'' || ch == '\u2019' -> { /* drop apostrophe inside contractions */ }
                else -> {
                    if (current.isNotEmpty()) {
                        val word = current.toString()
                        if (tokens.isEmpty() || tokens[tokens.lastIndex] != word) {
                            tokens.add(word)
                        }
                        current.setLength(0)
                    }
                }
            }
        }
        if (current.isNotEmpty()) {
            val word = current.toString()
            if (tokens.isEmpty() || tokens[tokens.lastIndex] != word) {
                tokens.add(word)
            }
        }
        if (tokens.isEmpty()) return ""

        val joined = StringBuilder()
        for (t in tokens) joined.append(t)
        var s = foldRepeatedHalves(joined.toString())

        // Strip trailing polite tails while preserving non-empty core phrase.
        var stripped = true
        while (stripped) {
            stripped = false
            for (tail in politeTails) {
                if (s.length > tail.length && s.endsWith(tail)) {
                    s = s.substring(0, s.length - tail.length)
                    stripped = true
                    break
                }
            }
        }
        return foldRepeatedHalves(s)
    }

    private fun stripDiacritics(input: String): String {
        val nfd = Normalizer.normalize(input, Normalizer.Form.NFD)
        val out = StringBuilder(nfd.length)
        for (ch in nfd) {
            if (Character.getType(ch) != Character.NON_SPACING_MARK.toInt()) {
                out.append(ch)
            }
        }
        return out.toString()
    }

    private fun foldRepeatedHalves(input: String): String {
        var s = input
        while (s.length >= 2 && (s.length and 1) == 0) {
            val half = s.length ushr 1
            var same = true
            var i = 0
            while (i < half) {
                if (s[i] != s[half + i]) {
                    same = false
                    break
                }
                i++
            }
            if (!same) break
            s = s.substring(0, half)
        }
        return s
    }
}
