package com.appwork.mandisamiti.domain.math

/**
 * Result of rounding an amount in paisa up to the next whole rupee (100 paisa).
 * [roundedPaisa] is always a multiple of 100 and [diffPaisa] = [roundedPaisa] - input.
 */
data class RoundUpResult(
    val roundedPaisa: Long,
    val diffPaisa: Long,
)

/**
 * Rounds [paisa] up to the next full rupee (multiple of 100 paisa) using integer math only.
 * Exact multiples of 100 paisa are returned unchanged with [RoundUpResult.diffPaisa] == 0.
 */
fun roundUpToRupee(paisa: Long): RoundUpResult {
    val rounded = (paisa + 99L).floorDiv(100L) * 100L
    return RoundUpResult(
        roundedPaisa = rounded,
        diffPaisa = rounded - paisa,
    )
}
