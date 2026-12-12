package com.fire17.parentcontrol.parent.logic

/**
 * The round badge in the parents' numbers list. The first letter when no other name in the list
 * starts with it; else the first two letters ("אמא" → "אמ", "אבא" → "אב"); else (same two letters,
 * identical names, or a name without letters) the row's position, 1-based. Letters only (so a badge
 * never looks like a position), compared without case, counted by code point (never half a surrogate pair).
 */
object ContactBadge {
    fun of(names: List<String>, index: Int): String {
        val own = letters(names[index])
        if (own.isEmpty()) return (index + 1).toString()
        for (n in 1..2) {
            val mine = key(own, n)
            if (names.indices.none { it != index && key(letters(names[it]), n) == mine }) return own.take(n).joinToString("")
        }
        return (index + 1).toString()
    }

    private fun letters(name: String): List<String> =
        name.codePoints().toArray().filter { Character.isLetter(it) }.map { String(Character.toChars(it)) }

    private fun key(letters: List<String>, n: Int): String = letters.take(n).joinToString("").lowercase()
}
