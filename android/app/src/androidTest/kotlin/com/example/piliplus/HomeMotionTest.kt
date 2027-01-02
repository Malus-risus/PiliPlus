package com.example.piliplus

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.piliplus.core.data.AppPreferences
import kotlin.math.PI
import kotlin.math.ln
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeMotionTest {
    private val tolerance = HomeMotionTolerance(1e-9, 1e-9)

    @Test
    fun persistedSpringUsesTheFlutterDefaultsAndRejectsInvalidParameters() {
        val defaults = HomeSpringDescription(1.0, 438.64908449286037, 41.88790204786391)
        assertEquals(defaults, homeSpringDescription(AppPreferences()))
        for (value in listOf("{}", "[]", "[1,2]", "[0,3,4]", "[1,0,4]", "[1,3,-1]", """["1",3,4]""", "[1,null,4]")) {
            val preferences = AppPreferences(
                setting = JsonObject(mapOf("springDescription" to Json.parseToJsonElement(value))),
            )
            assertEquals(defaults, homeSpringDescription(preferences))
        }
        val custom = AppPreferences(
            setting = JsonObject(mapOf("springDescription" to Json.parseToJsonElement("[2,18,12]"))),
        )
        assertEquals(HomeSpringDescription(2.0, 18.0, 12.0), homeSpringDescription(custom))
    }

    @Test
    fun criticalSpringMatchesItsAnalyticalPositionAndDerivative() {
        val motion = HomeSpringMotion(HomeSpringDescription(1.0, 4.0, 4.0), 0.0, 1.0, 0.0, tolerance)
        assertEquals(HomeSpringType.CRITICAL, motion.type)
        assertEquals(0.0, motion.position(0.0), 1e-12)
        assertEquals(0.0, motion.velocity(0.0), 1e-12)
        // At 0.5 s, x = 1 - 2/e and dx = 2/e.
        assertEquals(0.2642411176571153, motion.position(0.5), 1e-12)
        assertEquals(0.7357588823428847, motion.velocity(0.5), 1e-12)
    }

    @Test
    fun underDampedSpringOvershootsAndKeepsItsSignedDerivative() {
        val motion = HomeSpringMotion(HomeSpringDescription(1.0, 5.0, 2.0), 0.0, 1.0, 1.0, tolerance)
        assertEquals(HomeSpringType.UNDER_DAMPED, motion.type)
        assertEquals(0.0, motion.position(0.0), 1e-12)
        assertEquals(1.0, motion.velocity(0.0), 1e-12)
        assertEquals(1.2078795763507619, motion.position(PI / 2.0), 1e-12)
        assertEquals(-0.2078795763507619, motion.velocity(PI / 2.0), 1e-12)
    }

    @Test
    fun overDampedSpringPreservesNonzeroInitialVelocity() {
        val motion = HomeSpringMotion(HomeSpringDescription(1.0, 3.0, 4.0), 0.0, 1.0, 2.0, tolerance)
        assertEquals(HomeSpringType.OVER_DAMPED, motion.type)
        assertEquals(0.0, motion.position(0.0), 1e-12)
        assertEquals(2.0, motion.velocity(0.0), 1e-12)
        // Roots -3 and -1 give exact binary fractions at ln(2) s.
        assertEquals(0.6875, motion.position(ln(2.0)), 1e-12)
        assertEquals(0.4375, motion.velocity(ln(2.0)), 1e-12)
    }

    @Test
    fun scrollSpringSnapsOnlyPositionAndUsesStrictDensityTolerances() {
        val densityTolerance = HomeMotionTolerance.forDensity(2.0)
        assertEquals(0.5, densityTolerance.distance, 0.0)
        assertEquals(10.0, densityTolerance.velocity, 0.0)
        val spring = HomeSpringDescription(1.0, 4.0, 4.0)
        val motion = HomeSpringMotion(spring, 0.0, 1.0, 0.0, densityTolerance)
        assertFalse(motion.isDone(0.5))
        assertTrue(motion.isDone(1.0))
        assertEquals(1.0, motion.position(1.0), 0.0)
        assertEquals(0.5413411329464508, motion.velocity(1.0), 1e-12)
        assertFalse(HomeSpringMotion(spring, 0.5, 1.0, 0.0, densityTolerance).isDone(0.0))
        assertFalse(HomeSpringMotion(spring, 0.75, 1.0, 10.0, densityTolerance).isDone(0.0))
    }

    @Test
    fun pageSpringTargetsHonorHalfPagesVelocityThresholdsAndEdges() {
        val physics = HomePageScrollPhysics(HomeSpringDescription(), HomeMotionTolerance.forDensity(2.0))
        assertEquals(0.0, physics.targetPixels(199.0, 400.0, 0.0, 3), 0.0)
        assertEquals(400.0, physics.targetPixels(200.0, 400.0, 0.0, 3), 0.0)
        assertEquals(0.0, physics.targetPixels(100.0, 400.0, 10.0, 3), 0.0)
        assertEquals(400.0, physics.targetPixels(100.0, 400.0, 10.1, 3), 0.0)
        assertEquals(400.0, physics.targetPixels(300.0, 400.0, -10.0, 3), 0.0)
        assertEquals(0.0, physics.targetPixels(300.0, 400.0, -10.1, 3), 0.0)
        assertEquals(800.0, physics.targetPixels(800.0, 400.0, 1000.0, 3), 0.0)
        assertNull(physics.simulation(400.0, 400.0, 0.0, 3))
    }

    @Test
    fun quadraticLeastSquaresUsesTheLatestDerivativeInPixelsPerSecond() {
        val tracker = HomeVelocityTracker { 0L }
        for (time in 0L..40L step 10L) {
            tracker.addPosition(
                1000L + time,
                3.0 + 2.0 * time + 0.05 * time * time,
                -2.0 - time + 0.025 * time * time,
            )
        }
        val estimate = requireNotNull(tracker.estimate(0L))
        assertEquals(6000.0, estimate.velocityX, 1e-8)
        assertEquals(1000.0, estimate.velocityY, 1e-8)
        assertEquals(1.0, estimate.confidence, 1e-12)
        assertEquals(40L, estimate.durationMs)
        assertEquals(160.0, estimate.offsetX, 1e-12)
        assertEquals(0.0, estimate.offsetY, 1e-12)
    }

    @Test
    fun noisyLeastSquaresKeepsTheSlopeAndMultipliesAxisConfidence() {
        val tracker = HomeVelocityTracker { 0L }
        // Residuals [-1, 2, 0, -2, 1] are orthogonal to 1, t and t squared.
        val x = doubleArrayOf(-1.0, 12.0, 20.0, 28.0, 41.0)
        val y = doubleArrayOf(-2.0, -16.0, -40.0, -64.0, -78.0)
        for (index in x.indices) tracker.addPosition(index * 10L, x[index], y[index])
        val estimate = requireNotNull(tracker.estimate(0L))
        assertEquals(1000.0, estimate.velocityX, 1e-8)
        assertEquals(-2000.0, estimate.velocityY, 1e-8)
        assertEquals(10000.0 / 10201.0, estimate.confidence, 1e-12)
        assertEquals(40L, estimate.durationMs)
        assertEquals(42.0, estimate.offsetX, 0.0)
        assertEquals(-76.0, estimate.offsetY, 0.0)
    }

    @Test
    fun leastSquaresKeepsTwentySamplesAndStopsOnlyAfterFortyMilliseconds() {
        val tracker = HomeVelocityTracker { 0L }
        for (time in 0L..24L) tracker.addPosition(time, 2.0 * time, -1.0 * time)
        val estimate = requireNotNull(tracker.estimate(40L))
        assertEquals(2000.0, estimate.velocityX, 1e-8)
        assertEquals(-1000.0, estimate.velocityY, 1e-8)
        assertEquals(19L, estimate.durationMs)
        assertEquals(38.0, estimate.offsetX, 0.0)
        assertEquals(-19.0, estimate.offsetY, 0.0)
        assertEquals(HomeVelocityEstimate(), tracker.estimate(41L))
    }

    @Test
    fun leastSquaresIncludesTheHundredMillisecondBoundaryAndExcludesOlderOutliers() {
        val tracker = HomeVelocityTracker { 0L }
        tracker.addPosition(999L, 10000.0, 10000.0)
        for (time in 0L..100L step 20L) tracker.addPosition(1000L + time, 2.0 * time, -1.0 * time)
        val estimate = requireNotNull(tracker.estimate(0L))
        assertEquals(2000.0, estimate.velocityX, 1e-8)
        assertEquals(-1000.0, estimate.velocityY, 1e-8)
        assertEquals(100L, estimate.durationMs)
        assertEquals(200.0, estimate.offsetX, 0.0)
        assertEquals(-100.0, estimate.offsetY, 0.0)
    }

    @Test
    fun leastSquaresInterruptionKeepsFortyMillisecondGapsButDropsLongerOnes() {
        for (gap in listOf(40L, 41L)) {
            val tracker = HomeVelocityTracker { 0L }
            for (time in listOf(0L, gap, gap + 40L)) {
                tracker.addPosition(time, 2.0 * time, -1.0 * time)
            }
            val estimate = requireNotNull(tracker.estimate(0L))
            assertEquals(if (gap == 40L) 2000.0 else 0.0, estimate.velocityX, 1e-8)
            assertEquals(if (gap == 40L) -1000.0 else 0.0, estimate.velocityY, 1e-8)
            assertEquals(if (gap == 40L) 80L else 40L, estimate.durationMs)
        }
    }

    @Test
    fun leastSquaresFallsBackForTooFewSamplesAndSingularTimestamps() {
        val tracker = HomeVelocityTracker { 0L }
        assertNull(tracker.estimate(0L))
        tracker.addPosition(0L, 1.0, 2.0)
        assertEquals(HomeVelocityEstimate(), tracker.estimate(0L))
        tracker.addPosition(10L, 4.0, 8.0)
        assertEquals(
            HomeVelocityEstimate(durationMs = 10L, offsetX = 3.0, offsetY = 6.0),
            tracker.estimate(0L),
        )
        tracker.addPosition(10L, 7.0, 14.0)
        assertEquals(
            HomeVelocityEstimate(durationMs = 10L, offsetX = 6.0, offsetY = 12.0),
            tracker.estimate(0L),
        )
    }
}
