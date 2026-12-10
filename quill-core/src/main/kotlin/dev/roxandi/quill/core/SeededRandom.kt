package dev.roxandi.quill.core

import java.util.Random

// SplitMix64: neighbouring seeds of java.util.Random give correlated first values, mixed ones do not.
private const val GAMMA = -0x61c8864680b583ebL
private const val FIRST_MULTIPLIER = -0x40a7b892e31b1a47L
private const val SECOND_MULTIPLIER = -0x6b2fb644ecceee15L
private const val FIRST_SHIFT = 30
private const val SECOND_SHIFT = 27
private const val LAST_SHIFT = 31

private fun mix(value: Long): Long {
    var z = value + GAMMA
    z = (z xor (z ushr FIRST_SHIFT)) * FIRST_MULTIPLIER
    z = (z xor (z ushr SECOND_SHIFT)) * SECOND_MULTIPLIER
    return z xor (z ushr LAST_SHIFT)
}

/** Reproducible randomness: the algorithm of [Random] is fixed by the Java specification. */
public class SeededRandom(
    private val seed: Long,
) : RandomSource {
    private val random = Random(mix(seed))

    override fun nextDouble(): Double = random.nextDouble()

    override fun nextInt(bound: Int): Int = random.nextInt(bound)

    override fun fork(key: Long): SeededRandom = SeededRandom(mix(seed) + key)
}
