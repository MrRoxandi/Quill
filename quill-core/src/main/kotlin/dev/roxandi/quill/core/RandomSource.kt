package dev.roxandi.quill.core

/** The only source of randomness for the library and its consumers (docs/SPEC.md §4, R-VAL-03, R-EXP-07). */
public interface RandomSource {
    /** A uniform value in `[0, 1)`. */
    public fun nextDouble(): Double

    /** A uniform value in `[0, bound)`; [bound] must be positive. */
    public fun nextInt(bound: Int): Int

    /**
     * A stream derived from [key]: it depends only on the seed of this source and on [key],
     * not on earlier draws, so an outcome already rolled stays the same after a restart.
     */
    public fun fork(key: Long): RandomSource
}
