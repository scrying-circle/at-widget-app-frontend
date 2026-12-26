package nz.atboard.core

/** AT is not consistent ("Mount Eden Village" and "Mt Eden Village" are the same place), nor are people. */
private val longForms = mapOf(
    "MT" to listOf("MOUNT"), "ST" to listOf("STREET", "SAINT"), "RD" to listOf("ROAD"), "AVE" to listOf("AVENUE"),
    "AV" to listOf("AVENUE"), "DR" to listOf("DRIVE"), "TCE" to listOf("TERRACE"), "CRES" to listOf("CRESCENT"),
    "PL" to listOf("PLACE"), "LN" to listOf("LANE"), "HWY" to listOf("HIGHWAY"), "SQ" to listOf("SQUARE"),
    "PT" to listOf("POINT"), "STN" to listOf("STATION"), "INTL" to listOf("INTERNATIONAL"),
)

private val separators = Regex("[^\\p{L}\\p{N}]+")
private fun forms(word: String) = longForms[word].orEmpty() + word
private fun words(s: String) = searchText(s).replace("'", "").replace("’", "").split(separators).filter { it.isNotEmpty() }

/** True if every word typed starts some word of the name, in any order, short or long form. */
fun nameMatches(name: String, query: String): Boolean {
    val typed = words(query).ifEmpty { return false }
    val have = words(name).flatMap(::forms)
    return typed.all { t -> forms(t).any { f -> have.any { it.startsWith(f) } } }
}

/** Exact stop number first, then names and numbers that match, with same-named stops side by side. */
fun searchStops(all: List<Stop>, query: String): List<Stop> {
    val q = query.trim(); if (q.isEmpty()) return emptyList()
    val exact = all.filter { it.code.equals(q, true) || it.id.equals(q, true) }
    val rest = all.filter { it.code.startsWith(q, true) || nameMatches(it.name, q) } - exact.toSet()
    return exact + rest.sortedBy { words(it.name).joinToString(" ") { w -> forms(w).first() } }
}
