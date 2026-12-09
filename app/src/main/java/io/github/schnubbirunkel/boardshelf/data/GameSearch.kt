package io.github.schnubbirunkel.boardshelf.data

import java.text.Normalizer

/**
 * Search over the collection. Plain Kotlin (no Android types) so it can be unit tested.
 *
 * - case-, accent- and umlaut-insensitive ("Muller", "Mueller" and "Müller" all match "Müller")
 * - several words must all match, each in any field ("kosmos 2015", "rosenberg bohnen")
 * - fields: name, designers, publishers, categories, mechanics, year, barcode, notes/review, shelf name
 * - results are ranked: title start > word start in title > title > other fields
 */
object GameSearch {

    enum class Field(val weight: Int) {
        NAME(100), DESIGNER(40), PUBLISHER(40), SHELF(30), CATEGORY(25), MECHANIC(20), YEAR(20), BARCODE(20), NOTES(10)
    }

    data class Hit(
        val game: Game,
        val score: Int,
        /** Best field that matched a word that is not in the title, or [Field.NAME]. */
        val field: Field,
        /** The text of [field] that matched (for a hint under the title), null for the title itself. */
        val fieldText: String?,
    )

    private val marks = Regex("\\p{Mn}+")
    private val spaces = Regex("\\s+")

    /** Lower case without accents: "Müller" → "muller", "Straße" → "strasse". */
    fun normalize(s: String): String =
        Normalizer.normalize(s.lowercase().replace("ß", "ss"), Normalizer.Form.NFD).replace(marks, "")

    /** Umlauts written out ("Mueller") are folded too, so they match "Müller". Applied on top of [normalize]. */
    private fun fold(s: String): String = s.replace("ae", "a").replace("oe", "o").replace("ue", "u")

    /** Position of [w] in [text] (both normalized), also trying the umlaut-folded spelling; -1 if absent. */
    private fun find(text: String, w: String): Int {
        val i = text.indexOf(w)
        return if (i >= 0) i else fold(text).indexOf(fold(w))
    }

    fun tokens(query: String): List<String> =
        query.trim().split(spaces).map { normalize(it.trim(',', ';', '.')) }.filter { it.isNotEmpty() }

    /** Returns the matching games, best first. A blank query returns nothing. */
    fun search(games: List<Game>, query: String, shelfNames: Map<Long, String> = emptyMap()): List<Hit> {
        val words = tokens(query)
        if (words.isEmpty()) return emptyList()
        return games.mapNotNull { match(it, words, shelfNames[it.shelfId]) }
            .sortedWith(compareByDescending<Hit> { it.score }.thenBy { it.game.name.lowercase() })
    }

    fun matches(game: Game, query: String, shelfName: String? = null): Boolean {
        val words = tokens(query)
        return words.isEmpty() || match(game, words, shelfName) != null
    }

    private fun fields(g: Game, shelfName: String?): List<Pair<Field, String>> = buildList {
        add(Field.NAME to g.name)
        g.designers?.let { add(Field.DESIGNER to it) }
        g.publishers?.let { add(Field.PUBLISHER to it) }
        shelfName?.let { add(Field.SHELF to it) }
        g.categories?.let { add(Field.CATEGORY to it) }
        g.mechanics?.let { add(Field.MECHANIC to it) }
        g.year?.let { add(Field.YEAR to it.toString()) }
        g.ean?.let { add(Field.BARCODE to it) }
        listOfNotNull(g.notes, g.review).joinToString(" ").takeIf { it.isNotBlank() }?.let { add(Field.NOTES to it) }
    }

    private fun match(g: Game, words: List<String>, shelfName: String?): Hit? {
        val fs = fields(g, shelfName).map { (f, text) -> Triple(f, text, normalize(text)) }
        val name = fs.first().third
        var score = 0
        var hintField: Field? = null
        var hintText: String? = null
        for (w in words) {
            var best = 0
            var bestField: Triple<Field, String, String>? = null
            for (f in fs) {
                if (f.first == Field.YEAR && f.third != w) continue
                if (f.first == Field.BARCODE && w.length < 6) continue
                val idx = find(f.third, w)
                if (idx < 0) continue
                var s = f.first.weight
                val wordStart = idx == 0 || !f.third[idx - 1].isLetterOrDigit()
                if (wordStart) s += 10
                if (f.first == Field.NAME && idx == 0) s += 50
                if (s > best) { best = s; bestField = f }
            }
            val bf = bestField ?: return null
            score += best
            if (bf.first != Field.NAME && (hintField == null || bf.first.weight > hintField.weight)) {
                hintField = bf.first; hintText = bf.second
            }
        }
        if (name == words.joinToString(" ")) score += 100
        return Hit(g, score, hintField ?: Field.NAME, hintText?.let { excerpt(it, words) })
    }

    /** Only the matching entries of a list ("Next Move, Pegasus" → "Pegasus"); long texts are cut around the match. */
    private fun excerpt(text: String, words: List<String>): String {
        val parts = text.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size > 1) {
            val hit = parts.filter { p -> words.any { find(normalize(p), it) >= 0 } }
            if (hit.isNotEmpty()) return hit.joinToString(", ").let { if (it.length > 60) it.take(59) + "…" else it }
        }
        if (text.length <= 60) return text
        val n = normalize(text)
        val at = words.map { find(n, it) }.filter { it >= 0 }.minOrNull() ?: 0
        // indexes of the normalized text roughly match the original (folding only shortens umlaut spellings)
        val start = (at - 20).coerceIn(0, text.length)
        val end = (start + 60).coerceAtMost(text.length)
        return (if (start > 0) "…" else "") + text.substring(start, end).trim() + (if (end < text.length) "…" else "")
    }
}
