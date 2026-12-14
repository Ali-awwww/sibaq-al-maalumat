package com.sibaqalmaalumat.app.domain.selection

/**
 * mulberry32 — the seeded PRNG the web app uses for question shuffles
 * (SPEC §4.5: campaign seed is `mulberry32(level*977+131)`).
 * Same seed => same sequence, on every platform.
 */
class Mulberry32(seed: Int) {
    private var state: UInt = seed.toUInt()

    /** Next pseudo-random double in [0, 1). */
    fun nextDouble(): Double {
        state = state + 0x6D2B79F5u
        var t = state
        t = (t xor (t shr 15)) * (t or 1u)
        t = t xor (t + ((t xor (t shr 7)) * (t or 61u)))
        // Full 32-bit output / 2^32, exactly like the web mulberry32.
        // Truncating to the low 24 bits (the old code) gave a different
        // sequence for the same seed, breaking the same-seed promise.
        return (t xor (t shr 14)).toDouble() / 4294967296.0
    }

    /** Next pseudo-random int in [0, bound). */
    fun nextInt(bound: Int): Int {
        require(bound > 0) { "bound must be positive" }
        return (nextDouble() * bound).toInt().coerceIn(0, bound - 1)
    }
}

/** Fisher-Yates shuffle driven by a [Mulberry32] (deterministic for a seed). */
fun <T> seededShuffle(items: List<T>, rng: Mulberry32): List<T> {
    val list = items.toMutableList()
    for (i in list.size - 1 downTo 1) {
        val j = rng.nextInt(i + 1)
        val tmp = list[i]
        list[i] = list[j]
        list[j] = tmp
    }
    return list
}
