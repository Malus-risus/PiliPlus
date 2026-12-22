package com.example.piliplus

import android.os.SystemClock
import androidx.compose.runtime.Immutable
import com.example.piliplus.core.data.AppPreferences
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

@Immutable
internal data class HomeSpringDescription(
    val mass: Double = 1.0,
    val stiffness: Double = 438.64908449286037,
    val damping: Double = 41.88790204786391,
) {
    init {
        require(mass.isFinite() && mass > 0)
        require(stiffness.isFinite() && stiffness > 0)
        require(damping.isFinite() && damping >= 0)
    }
}

internal fun homeSpringDescription(preferences: AppPreferences): HomeSpringDescription {
    val values = (preferences.value("springDescription") as? JsonArray)?.map {
        (it as? JsonPrimitive)?.takeUnless(JsonPrimitive::isString)?.doubleOrNull
    } ?: return HomeSpringDescription()
    if (values.size != 3 || values.any { it == null || !it.isFinite() }) return HomeSpringDescription()
    val mass = requireNotNull(values[0])
    val stiffness = requireNotNull(values[1])
    val damping = requireNotNull(values[2])
    return if (mass > 0 && stiffness > 0 && damping >= 0) HomeSpringDescription(mass, stiffness, damping)
    else HomeSpringDescription()
}

@Immutable
internal data class HomeMotionTolerance(val distance: Double, val velocity: Double) {
    companion object {
        fun forDensity(density: Double): HomeMotionTolerance {
            require(density.isFinite() && density > 0)
            return HomeMotionTolerance(1.0 / density, 1.0 / (0.050 * density))
        }
    }
}

internal enum class HomeSpringType { CRITICAL, UNDER_DAMPED, OVER_DAMPED }

/** Flutter 3.50.3 ScrollSpringSimulation, in logical pixels and seconds. */
internal class HomeSpringMotion(
    spring: HomeSpringDescription,
    start: Double,
    val end: Double,
    velocity: Double,
    private val tolerance: HomeMotionTolerance,
) {
    val type: HomeSpringType
    private val r1: Double
    private val r2: Double
    private val c1: Double
    private val c2: Double

    init {
        val distance = start - end
        val discriminant = spring.damping * spring.damping - 4.0 * spring.mass * spring.stiffness
        when {
            discriminant > 0.0 -> {
                type = HomeSpringType.OVER_DAMPED
                r1 = (-spring.damping - sqrt(discriminant)) / (2.0 * spring.mass)
                r2 = (-spring.damping + sqrt(discriminant)) / (2.0 * spring.mass)
                c2 = (velocity - r1 * distance) / (r2 - r1)
                c1 = distance - c2
            }
            discriminant < 0.0 -> {
                type = HomeSpringType.UNDER_DAMPED
                r1 = -spring.damping / 2.0 / spring.mass
                r2 = sqrt(-discriminant) / (2.0 * spring.mass)
                c1 = distance
                c2 = (velocity - r1 * distance) / r2
            }
            else -> {
                type = HomeSpringType.CRITICAL
                r1 = -spring.damping / (2.0 * spring.mass)
                r2 = 0.0
                c1 = distance
                c2 = velocity - r1 * distance
            }
        }
    }

    private fun displacement(seconds: Double): Double = when (type) {
        HomeSpringType.CRITICAL -> (c1 + c2 * seconds) * exp(r1 * seconds)
        HomeSpringType.OVER_DAMPED -> c1 * exp(r1 * seconds) + c2 * exp(r2 * seconds)
        HomeSpringType.UNDER_DAMPED ->
            exp(r1 * seconds) * (c1 * cos(r2 * seconds) + c2 * sin(r2 * seconds))
    }

    fun velocity(seconds: Double): Double = when (type) {
        HomeSpringType.CRITICAL ->
            r1 * (c1 + c2 * seconds) * exp(r1 * seconds) + c2 * exp(r1 * seconds)
        HomeSpringType.OVER_DAMPED ->
            c1 * r1 * exp(r1 * seconds) + c2 * r2 * exp(r2 * seconds)
        HomeSpringType.UNDER_DAMPED -> {
            val power = exp(r1 * seconds)
            val cosine = cos(r2 * seconds)
            val sine = sin(r2 * seconds)
            power * (c2 * r2 * cosine - c1 * r2 * sine) +
                r1 * power * (c2 * sine + c1 * cosine)
        }
    }

    fun isDone(seconds: Double): Boolean =
        abs(displacement(seconds)) < tolerance.distance && abs(velocity(seconds)) < tolerance.velocity

    // ScrollSpringSimulation snaps x, but deliberately leaves dx as the spring's derivative.
    fun position(seconds: Double): Double = if (isDone(seconds)) end else end + displacement(seconds)
}

@Immutable
internal class HomePageScrollPhysics(
    private val spring: HomeSpringDescription,
    private val tolerance: HomeMotionTolerance,
) {
    fun targetPixels(pixels: Double, viewport: Double, velocity: Double, pageCount: Int): Double {
        require(viewport.isFinite() && viewport > 0 && pageCount > 0)
        val maximum = (pageCount - 1) * viewport
        if (pixels <= 0.0 && velocity <= 0.0) return 0.0
        if (pixels >= maximum && velocity >= 0.0) return maximum
        var page = pixels.coerceIn(0.0, maximum) / viewport
        val rounded = floor(page + 0.5)
        if (abs(page - rounded) < 1e-10) page = rounded
        if (velocity < -tolerance.velocity) page -= 0.5
        else if (velocity > tolerance.velocity) page += 0.5
        return floor(page + 0.5).coerceIn(0.0, (pageCount - 1).toDouble()) * viewport
    }

    fun simulation(pixels: Double, viewport: Double, velocity: Double, pageCount: Int): HomeSpringMotion? {
        val target = targetPixels(pixels, viewport, velocity, pageCount)
        return if (target == pixels) null else HomeSpringMotion(spring, pixels, target, velocity, tolerance)
    }
}

@Immutable
internal data class HomeVelocityEstimate(
    val velocityX: Double = 0.0,
    val velocityY: Double = 0.0,
    val confidence: Double = 1.0,
    val durationMs: Long = 0,
    val offsetX: Double = 0.0,
    val offsetY: Double = 0.0,
)

private data class HomePointerSample(val timeMs: Long, val x: Double, val y: Double)
private data class HomePolynomialFit(val coefficients: DoubleArray, val confidence: Double)

/** Flutter's unweighted degree-two LSQ fit uses QR, including its singular-fit fallback. */
private fun homeLeastSquares(time: List<Double>, values: List<Double>): HomePolynomialFit? {
    val count = time.size
    val a = Array(3) { DoubleArray(count) }
    val q = Array(3) { DoubleArray(count) }
    val r = Array(3) { DoubleArray(3) }
    fun dot(left: DoubleArray, right: DoubleArray): Double {
        var result = 0.0
        for (index in left.indices) result += left[index] * right[index]
        return result
    }
    for (sample in time.indices) {
        a[0][sample] = 1.0
        a[1][sample] = time[sample]
        a[2][sample] = time[sample] * time[sample]
    }
    for (column in 0..2) {
        a[column].copyInto(q[column])
        for (previous in 0 until column) {
            val projection = dot(q[column], q[previous])
            for (sample in time.indices) q[column][sample] -= projection * q[previous][sample]
        }
        val norm = sqrt(dot(q[column], q[column]))
        if (norm < 1e-10) return null
        for (sample in time.indices) q[column][sample] *= 1.0 / norm
        for (other in column..2) r[column][other] = dot(q[column], a[other])
    }
    val coefficients = DoubleArray(3)
    val y = values.toDoubleArray()
    for (column in 2 downTo 0) {
        coefficients[column] = dot(q[column], y)
        for (other in 2 downTo column + 1) coefficients[column] -= r[column][other] * coefficients[other]
        coefficients[column] /= r[column][column]
    }
    val mean = values.sum() / count
    var error = 0.0
    var total = 0.0
    for (sample in time.indices) {
        var residual = values[sample] - coefficients[0]
        var term = 1.0
        for (degree in 1..2) {
            term *= time[sample]
            residual -= term * coefficients[degree]
        }
        error += residual * residual
        val variance = values[sample] - mean
        total += variance * variance
    }
    return HomePolynomialFit(coefficients, if (total <= 1e-10) 1.0 else 1.0 - error / total)
}

/** Flutter VelocityTracker: 20 samples, 100 ms horizon, 40 ms interruption, at least 3 samples. */
internal class HomeVelocityTracker(private val clockMillis: () -> Long = SystemClock::uptimeMillis) {
    private val samples = arrayOfNulls<HomePointerSample>(20)
    private var index = 0
    private var lastSampleAt = 0L

    fun addPosition(timeMs: Long, x: Double, y: Double) {
        lastSampleAt = clockMillis()
        index = (index + 1) % samples.size
        samples[index] = HomePointerSample(timeMs, x, y)
    }

    fun estimate(elapsedSinceLastSampleMs: Long = clockMillis() - lastSampleAt): HomeVelocityEstimate? {
        if (elapsedSinceLastSampleMs > 40) return HomeVelocityEstimate()
        val newest = samples[index] ?: return null
        var oldest = newest
        var previous = newest
        var cursor = index
        val time = ArrayList<Double>(20)
        val x = ArrayList<Double>(20)
        val y = ArrayList<Double>(20)
        do {
            val sample = samples[cursor] ?: break
            val age = (newest.timeMs - sample.timeMs).toDouble()
            val gap = abs(sample.timeMs - previous.timeMs)
            previous = sample
            if (age > 100.0 || gap > 40) break
            oldest = sample
            time.add(-age)
            x.add(sample.x)
            y.add(sample.y)
            cursor = (cursor + samples.size - 1) % samples.size
        } while (time.size < samples.size)
        val xFit = if (time.size >= 3) homeLeastSquares(time, x) else null
        val yFit = if (xFit != null) homeLeastSquares(time, y) else null
        return HomeVelocityEstimate(
            velocityX = xFit?.takeIf { yFit != null }?.coefficients?.get(1)?.times(1000.0) ?: 0.0,
            velocityY = yFit?.coefficients?.get(1)?.times(1000.0) ?: 0.0,
            confidence = if (xFit != null && yFit != null) xFit.confidence * yFit.confidence else 1.0,
            durationMs = newest.timeMs - oldest.timeMs,
            offsetX = newest.x - oldest.x,
            offsetY = newest.y - oldest.y,
        )
    }
}

internal fun homeHorizontalFlingVelocity(estimate: HomeVelocityEstimate?): Double =
    if (estimate != null && abs(estimate.velocityX) > 50.0 && abs(estimate.offsetX) > 18.0)
        estimate.velocityX.coerceIn(-8000.0, 8000.0)
    else 0.0

internal fun homeAcceptsHorizontalDrag(
    distanceX: Double,
    distanceY: Double,
    touchSlop: Double,
    mouse: Boolean,
): Boolean = if (mouse) abs(distanceX) > 1.0
else abs(distanceX) > touchSlop && abs(distanceX) > abs(distanceY) * 3.0
