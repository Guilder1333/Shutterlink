package net.cheeseverse.shutterlink

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class PictureDateSearchTest {
    private val base = LocalDate.of(2026, 11, 1)

    /** Pictures in shooting order: [perDay] pictures a day starting at [base]. */
    private fun days(perDay: List<Int>): List<LocalDate?> =
        perDay.withIndex().flatMap { (d, n) -> List(n) { base.plusDays(d.toLong()) } }

    private fun find(list: List<LocalDate?>, target: LocalDate, from: Int = 0, probes: IntArray = IntArray(1)) =
        firstIndexOnOrAfter(list.size, target, from) { probes[0]++; list[it] }

    @Test fun findsDayBoundaries() {
        val list = days(listOf(3, 0, 5, 2)) // day0: 0-2, day1: none, day2: 3-7, day3: 8-9
        assertEquals(0, find(list, base))
        assertEquals(3, find(list, base.plusDays(1)))
        assertEquals(3, find(list, base.plusDays(2)))
        assertEquals(8, find(list, base.plusDays(3)))
        assertEquals(10, find(list, base.plusDays(4)))
    }

    @Test fun beforeFirstAndEmpty() {
        assertEquals(0, find(days(listOf(2)), base.minusDays(5)))
        assertEquals(0, find(emptyList(), base))
    }

    @Test fun skipsUndatedPictures() {
        val list = days(listOf(4, 4)).toMutableList()
        list[3] = null; list[4] = null // videos around the day boundary
        // the boundary is index 4; undated pictures next to it may land on either side
        assertEquals(true, find(list, base.plusDays(1)) in 3..4)
    }

    @Test fun usesLogarithmicProbes() {
        val list = days(List(30) { 350 }) // about 10500 pictures
        val probes = IntArray(1)
        val idx = find(list, base.plusDays(17), probes = probes)
        assertEquals(17 * 350, idx)
        assert(probes[0] <= 16) { "used ${probes[0]} probes" }
    }
}
