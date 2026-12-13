package net.cheeseverse.shutterlink

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow

/**
 * Seek distances in mm of 35 mm equivalent focal length. They are fixed numbers, not fractions of
 * the target, but they differ by focal length range: the zoom speed in mm/s grows with the focal
 * length (about 200 mm/s at 1000 mm against about 15 mm/s at 70 mm), so the same distance means
 * little at wide and a lot at tele.
 */
internal class SeekBands(
    /** A seek only starts when the target is further away than this... */
    val start: Int,
    /** ...and a continuous zoom stops once it is predicted to be this close (smaller, so it does not hunt). */
    val stop: Int,
    /** Further from the target than this the continuous zoom uses fast speed, closer normal speed. */
    val fast: Int,
    /** Within this distance the continuous zoom hands over to short taps with feedback. */
    val fine: Int,
    /** A tap sequence ends once the zoom is this close to the target. */
    val tolerance: Int
)

private val bandsByFocal = listOf(
    50 to SeekBands(start = 4, stop = 2, fast = 60, fine = 10, tolerance = 1),
    100 to SeekBands(start = 6, stop = 3, fast = 100, fine = 20, tolerance = 2),
    200 to SeekBands(start = 10, stop = 5, fast = 150, fine = 40, tolerance = 3),
    400 to SeekBands(start = 20, stop = 10, fast = 300, fine = 80, tolerance = 6),
    800 to SeekBands(start = 40, stop = 20, fast = 500, fine = 160, tolerance = 12),
    Int.MAX_VALUE to SeekBands(start = 80, stop = 40, fast = 800, fine = 320, tolerance = 24)
)

/** The bands for seeking to [target]. */
internal fun bandsFor(target: Int): SeekBands = bandsByFocal.first { target <= it.first }.second

/** A seek gives up after this many continuous runs and taps in total, so it can never hunt forever. */
internal const val MAX_ATTEMPTS = 12

/**
 * The camera can only zoom while a tele/wide command is held, so a zoom slider chases its target:
 * the live view reports the current focal length, and this picks the command to send next.
 * [velocity] is the zoom speed in mm/s; the zoom keeps going for [lag] seconds after a stop is
 * ordered (late frames, command latency), so the decision uses where it will be then.
 * Returns null when the zoom should stop, or already be stopped.
 */
internal fun zoomCommandToward(
    current: Int, target: Int, moving: String?,
    velocity: Double = 0.0, lag: Double = 0.0
): String? {
    val bands = bandsFor(target)
    val actual = target - current
    val remaining = actual - velocity * lag
    if (moving != null && remaining * actual < 0) return null //it will carry past the target on its own: stop, do not reverse
    if (abs(remaining) < (if (moving == null) bands.start else bands.stop)) return null
    val direction = if (remaining > 0) "tele" else "wide"
    val speed = if (abs(remaining) > bands.fast) "fast" else "normal" //slow down near the target so it does not overshoot
    return "$direction-$speed"
}

/** Zoom speed in mm per second from [samples] of (time ms, focal mm), oldest first; 0 with too little data. */
internal fun zoomVelocity(samples: List<Pair<Long, Int>>): Double {
    if (samples.size < 2) return 0.0
    val (t0, f0) = samples.first()
    val (t1, f1) = samples.last()
    if (t1 - t0 < 100) return 0.0
    return (f1 - f0) / ((t1 - t0) / 1000.0)
}

/**
 * The next tap in the fine phase: a normal-speed command towards the target, or null when it is
 * close enough. A tap that carried past the target simply yields the opposite command.
 */
internal fun fineTapToward(current: Int, target: Int): String? {
    val r = target - current
    if (abs(r) < bandsFor(target).tolerance) return null
    return if (r > 0) "tele-normal" else "wide-normal"
}

/**
 * The length of the next tap: grows when the last one barely moved the zoom (under [minMovedMm]), shrinks
 * when it carried past the target, otherwise stays.
 */
internal fun nextTapMs(tapMs: Long, movedMm: Int, overshot: Boolean, minMovedMm: Int = 1): Long = when {
    overshot -> (tapMs / 2).coerceAtLeast(60)
    abs(movedMm) < minMovedMm -> (tapMs * 2).coerceAtMost(800)
    else -> tapMs
}

/** Slider position 0..1 of [focal] within [min]..[max]. Logarithmic, so each doubling is the same distance on the slider. */
internal fun zoomPosition(focal: Int, min: Int, max: Int): Float =
    (ln(focal.toDouble() / min) / ln(max.toDouble() / min)).toFloat().coerceIn(0f, 1f)

/** The focal length at slider position [position], the inverse of [zoomPosition]. */
internal fun focalAt(position: Float, min: Int, max: Int): Int =
    (min * (max.toDouble() / min).pow(position.toDouble())).toInt().coerceIn(min, max)
