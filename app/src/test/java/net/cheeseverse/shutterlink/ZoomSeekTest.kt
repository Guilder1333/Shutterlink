package net.cheeseverse.shutterlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ZoomSeekTest {
    @Test fun farTargetsUseFastZoomTowardsTheTarget() {
        assertEquals("tele-fast", zoomCommandToward(current = 24, target = 600, moving = null))
        assertEquals("wide-fast", zoomCommandToward(current = 1200, target = 100, moving = null))
    }

    @Test fun nearTargetsUseNormalZoom() {
        assertEquals("tele-normal", zoomCommandToward(current = 500, target = 600, moving = null))
        assertEquals("wide-normal", zoomCommandToward(current = 600, target = 500, moving = "wide-fast"))
    }

    @Test fun thresholdsGrowWithTheFocalLength() {
        assertEquals("tele-normal", zoomCommandToward(current = 20, target = 30, moving = null)) //10 mm at wide: worth a move
        assertNull(zoomCommandToward(current = 2000, target = 2060, moving = null)) //60 mm at tele: inside the start band
        assertEquals("tele-normal", zoomCommandToward(current = 2000, target = 2100, moving = null))
        assertEquals(40, bandsFor(120).fine)
        assertEquals(320, bandsFor(1500).fine)
    }

    @Test fun stopsWhenCloseEnoughAndDoesNotHuntAroundTheTarget() {
        assertNull(zoomCommandToward(current = 500, target = 510, moving = "tele-normal"))
        assertNull(zoomCommandToward(current = 500, target = 530, moving = null)) //inside the 40 mm start band at 500-800 mm
        assertEquals("tele-normal", zoomCommandToward(current = 500, target = 530, moving = "tele-normal")) //but a zoom under way goes to 20 mm
    }

    @Test fun stopsEarlyWhenZoomingTowardsTheTarget() {
        // wide at 200 mm/s with a 0.4 s lead: it will travel 80 mm, so 230 -> 198 is already predicted to pass the target
        assertNull(zoomCommandToward(current = 230, target = 198, moving = "wide-normal", velocity = -200.0, lag = 0.4))
        assertEquals("wide-normal", zoomCommandToward(current = 230, target = 198, moving = "wide-normal", velocity = 0.0, lag = 0.4))
    }

    @Test fun velocityFromSamples() {
        assertEquals(0.0, zoomVelocity(emptyList()), 0.0)
        assertEquals(0.0, zoomVelocity(listOf(0L to 100, 50L to 120)), 0.0) //too short a span
        assertEquals(100.0, zoomVelocity(listOf(0L to 100, 1000L to 200)), 0.001)
        assertEquals(-250.0, zoomVelocity(listOf(0L to 300, 400L to 200)), 0.001)
    }

    @Test fun fineTapsPointTowardsTheTargetAndEndWhenClose() {
        assertEquals("wide-normal", fineTapToward(current = 210, target = 198))
        assertEquals("tele-normal", fineTapToward(current = 173, target = 198)) //overshot: tap back
        assertNull(fineTapToward(current = 199, target = 198)) //tolerance 3 mm at 100-200 mm
        assertNull(fineTapToward(current = 200, target = 198))
        assertEquals("wide-normal", fineTapToward(current = 202, target = 198))
        assertNull(fineTapToward(current = 198, target = 198))
    }

    @Test fun tapLengthAdapts() {
        assertEquals(300L, nextTapMs(150, movedMm = 0, overshot = false)) //no progress: longer
        assertEquals(800L, nextTapMs(600, movedMm = 0, overshot = false))
        assertEquals(75L, nextTapMs(150, movedMm = 12, overshot = true)) //carried past: shorter
        assertEquals(60L, nextTapMs(80, movedMm = 12, overshot = true))
        assertEquals(300L, nextTapMs(150, movedMm = 2, overshot = false, minMovedMm = 3))
        assertEquals(150L, nextTapMs(150, movedMm = 5, overshot = false))
    }

    @Test fun positionAndFocalAreInverse() {
        for (f in listOf(20, 35, 120, 600, 1200, 2400)) {
            val back = focalAt(zoomPosition(f, 20, 2400), 20, 2400)
            assertEquals(f.toDouble(), back.toDouble(), f * 0.01 + 1)
        }
        assertEquals(0f, zoomPosition(20, 20, 1200), 0.001f)
        assertEquals(1f, zoomPosition(1200, 20, 1200), 0.001f)
        assertEquals(20, focalAt(0f, 20, 1200))
        assertEquals(1200, focalAt(1f, 20, 1200))
    }
}
