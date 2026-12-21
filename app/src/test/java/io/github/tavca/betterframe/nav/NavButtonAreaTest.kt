package io.github.tavca.betterframe.nav

import org.junit.Assert.assertEquals
import org.junit.Test

class NavButtonAreaTest {
    private val landscape = NavButtonArea(1280, 800, size = 56, margin = 8)
    private val portrait = NavButtonArea(800, 1280, size = 56, margin = 8)

    @Test
    fun snapsToTheNearerSide() {
        assertEquals(false, landscape.snap(500, 300).right)
        assertEquals(true, landscape.snap(700, 300).right)
    }

    @Test
    fun restingPlaceSurvivesARoundTrip() {
        val p = landscape.snap(1216, 300)
        assertEquals(300, landscape.top(p))
        assertEquals(1216, landscape.left(p))
    }

    @Test
    fun keepsItsPlaceAfterRotation() {
        // At the bottom stays at the bottom, on the screen.
        val p = landscape.snap(1216, 736)
        assertEquals(1280 - 56 - 8, portrait.top(p))
        assertEquals(800 - 56 - 8, portrait.left(p))
    }

    @Test
    fun neverLeavesTheScreen() {
        assertEquals(8, landscape.clampLeft(-50))
        assertEquals(1216, landscape.clampLeft(5000))
        assertEquals(8, landscape.clampTop(-50))
        assertEquals(736, landscape.clampTop(5000))
        assertEquals(0f, NavButtonArea(40, 40, 56, 8).snap(0, 0).y)
    }
}
