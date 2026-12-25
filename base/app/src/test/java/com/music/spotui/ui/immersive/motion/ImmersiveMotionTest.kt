package com.music.spotui.ui.immersive.motion

import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.SpringSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImmersiveMotionTest {
    @Test fun reduceMotionProducesSnapSpecs() {
        assertTrue(ImmersiveMotion.bouncySpring<Float>(reduce = true) is SnapSpec)
        assertTrue(ImmersiveMotion.fadeSpring<Float>(reduce = true) is SnapSpec)
        assertTrue(ImmersiveMotion.placementSpring<Float>(reduce = true) is SnapSpec)
        assertTrue(ImmersiveMotion.intOffsetPlacementSpring(reduce = true) is SnapSpec)
        assertTrue(ImmersiveMotion.chromeSpring<Float>(reduce = true) is SnapSpec)
        assertTrue(ImmersiveMotion.pressSpring<Float>(reduce = true) is SnapSpec)
        assertTrue(ImmersiveMotion.glassSpring<Float>(reduce = true) is SnapSpec)
        assertTrue(ImmersiveMotion.releaseSpring<Float>(reduce = true) is SnapSpec)
        assertTrue(ImmersiveMotion.sizeSpring<Float>(reduce = true) is SnapSpec)
        assertTrue(ImmersiveMotion.slideSpring(reduce = true) is SnapSpec)
        assertTrue(ImmersiveMotion.playerFlightSpring(reduce = true) is SnapSpec)
        assertTrue(ImmersiveMotion.pageSlideSpring(reduce = true) is SnapSpec)
    }

    @Test fun normalMotionProducesSpringSpecsWithExpectedTuning() {
        val bouncy = ImmersiveMotion.bouncySpring<Float>(reduce = false) as SpringSpec
        assertEquals(0.75f, bouncy.dampingRatio, 0.001f)

        val flight = ImmersiveMotion.playerFlightSpring(reduce = false) as SpringSpec
        assertEquals(0.90f, flight.dampingRatio, 0.001f)
        assertEquals(240f, flight.stiffness, 0.001f)

        assertTrue(ImmersiveMotion.fadeSpring<Float>(reduce = false) is SpringSpec)
        assertTrue(ImmersiveMotion.intOffsetPlacementSpring(reduce = false) is SpringSpec)
        assertTrue(ImmersiveMotion.chromeSpring<Float>(reduce = false) is SpringSpec)
        assertTrue(ImmersiveMotion.pressSpring<Float>(reduce = false) is SpringSpec)
        assertTrue(ImmersiveMotion.pageSlideSpring(reduce = false) is SpringSpec)
    }
}
