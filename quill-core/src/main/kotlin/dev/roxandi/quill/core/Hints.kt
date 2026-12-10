package dev.roxandi.quill.core

import kotlin.math.abs

// A typo is a word at most two edits away from the known one.
private const val MAX_DISTANCE = 2

/**
 * The known word closest to [word], at a Levenshtein distance of at most two, for a "did you mean" hint of a
 * diagnostic. Null if no known word is that close. Shared by every module that reports unknown names.
 */
public fun closestMatch(
    word: String,
    known: Collection<String>,
): String? =
    known
        // Also keeps a huge word from a config cheap.
        .filter { abs(it.length - word.length) <= MAX_DISTANCE }
        .map { it to distance(word, it) }
        .filter { it.second <= MAX_DISTANCE }
        .minByOrNull { it.second }
        ?.first

private fun distance(
    from: String,
    to: String,
): Int {
    var row = IntArray(to.length + 1) { it }
    from.forEachIndexed { i, a ->
        val next = IntArray(to.length + 1)
        next[0] = i + 1
        to.forEachIndexed { j, b ->
            next[j + 1] = minOf(next[j] + 1, row[j + 1] + 1, row[j] + if (a == b) 0 else 1)
        }
        row = next
    }
    return row[to.length]
}
