package com.example.depth

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.view.Display
import android.view.Surface
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.tanh

/**
 * Physically natural, gimbal-lock-free tilt sensor controller for subtle
 * depth-based parallax.
 *
 * Key properties:
 * - Prefers [Sensor.TYPE_GAME_ROTATION_VECTOR] (no magnetometer jitter/drift),
 *   falling back to [Sensor.TYPE_ROTATION_VECTOR], then [Sensor.TYPE_GRAVITY].
 * - Projects the world-up gravity vector directly from the 3x3 rotation matrix
 *   (row 3) instead of Euler angles, completely avoiding gimbal lock at upright
 *   phone angles (60-90 deg).
 * - Uses [DisplayManager] to remap axes cleanly for any screen rotation.
 * - Averages initial warm-up samples for a calm neutral pose, ignores micro hand
 *   tremors via a small deadzone, applies soft `tanh` saturation, and filters
 *   with time-step-independent exponential damping.
 */
class ParallaxSensorController(
    context: Context,
    private val onTiltChanged: (tiltX: Float, tiltY: Float) -> Unit,
) : SensorEventListener {

    private val appContext = context.applicationContext
    private val sensorManager = appContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val displayManager = appContext.getSystemService(DisplayManager::class.java)

    private val gameRotationVector = sensorManager?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
    private val rotationVector = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val gravitySensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
    private var registered = false

    private val rotationMatrix = FloatArray(9)

    // Neutral reference pose in display-remapped gravity space ([-1..1])
    private var calibrated = false
    private var warmupCount = 0
    private var warmupSumX = 0f
    private var warmupSumY = 0f
    private var neutralX = 0f
    private var neutralY = 0f

    // Filtered output state
    private var smoothX = 0f
    private var smoothY = 0f
    private var lastEmitX = 0f
    private var lastEmitY = 0f
    private var lastTimestampNs = 0L

    fun start() {
        if (registered || sensorManager == null) return
        val sensor = gameRotationVector ?: rotationVector ?: gravitySensor ?: return
        resetState()
        registered = sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
    }

    fun stop() {
        if (!registered) return
        try {
            sensorManager?.unregisterListener(this)
        } catch (_: Exception) {
            // Ignore duplicate unregistration across OEM sensor services
        }
        registered = false
        resetState()
    }

    fun recalibrate() {
        calibrated = false
        warmupCount = 0
        warmupSumX = 0f
        warmupSumY = 0f
        lastTimestampNs = 0L
    }

    private fun resetState() {
        calibrated = false
        warmupCount = 0
        warmupSumX = 0f
        warmupSumY = 0f
        neutralX = 0f
        neutralY = 0f
        smoothX = 0f
        smoothY = 0f
        lastEmitX = 0f
        lastEmitY = 0f
        lastTimestampNs = 0L
    }

    override fun onSensorChanged(event: SensorEvent?) {
        event ?: return

        val rawGx: Float
        val rawGy: Float
        when (event.sensor.type) {
            Sensor.TYPE_GAME_ROTATION_VECTOR,
            Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                // Row 3 of R is world-up (gravity unit vector) expressed in device coordinates.
                // Smooth and continuous at ALL holding angles (zero gimbal lock).
                rawGx = rotationMatrix[6]
                rawGy = rotationMatrix[7]
            }
            Sensor.TYPE_GRAVITY -> {
                rawGx = (event.values[0] / SensorManager.GRAVITY_EARTH).coerceIn(-1f, 1f)
                rawGy = (event.values[1] / SensorManager.GRAVITY_EARTH).coerceIn(-1f, 1f)
            }
            else -> return
        }

        if (!rawGx.isFinite() || !rawGy.isFinite()) return

        // Remap into current display orientation via DisplayManager (API 24-37+)
        val rotation = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
        val dispX: Float
        val dispY: Float
        when (rotation) {
            Surface.ROTATION_90 -> {
                dispX = -rawGy
                dispY = rawGx
            }
            Surface.ROTATION_180 -> {
                dispX = -rawGx
                dispY = -rawGy
            }
            Surface.ROTATION_270 -> {
                dispX = rawGy
                dispY = -rawGx
            }
            else -> {
                dispX = rawGx
                dispY = rawGy
            }
        }

        // Phase 1: Average initial warm-up samples for a steady neutral holding pose
        if (!calibrated) {
            warmupSumX += dispX
            warmupSumY += dispY
            warmupCount++
            if (warmupCount >= WARMUP_SAMPLES) {
                neutralX = warmupSumX / warmupCount
                neutralY = warmupSumY / warmupCount
                calibrated = true
                lastTimestampNs = SystemClock.elapsedRealtimeNanos()
            }
            return
        }

        val nowNs = SystemClock.elapsedRealtimeNanos()
        val dt = if (lastTimestampNs > 0L) {
            ((nowNs - lastTimestampNs) / 1_000_000_000f).coerceIn(0.001f, 0.1f)
        } else {
            0.016f
        }
        lastTimestampNs = nowNs

        val deltaX = dispX - neutralX
        val deltaY = dispY - neutralY

        // Apply subtle deadzone to keep wallpaper calm against natural hand tremor
        val dzX = applyDeadzone(deltaX, DEADZONE)
        val dzY = applyDeadzone(deltaY, DEADZONE)

        // Soft organic saturation (tanh) avoids abrupt hard-clamp walls
        val targetX = tanh((dzX / SENSITIVITY).toDouble()).toFloat()
        val targetY = tanh((-dzY / SENSITIVITY).toDouble()).toFloat()

        // Time-step-independent exponential damping (consistent across 20Hz-200Hz OEM sensors)
        val alpha = 1f - exp((-dt * DAMPING_RATE).toDouble()).toFloat()
        smoothX += (targetX - smoothX) * alpha
        smoothY += (targetY - smoothY) * alpha

        // Very slow neutral-pose adaptation so settling at a new posture feels natural
        val driftAlpha = 1f - exp((-dt * NEUTRAL_DRIFT_RATE).toDouble()).toFloat()
        neutralX += (dispX - neutralX) * driftAlpha
        neutralY += (dispY - neutralY) * driftAlpha

        if (abs(smoothX - lastEmitX) > EMIT_THRESHOLD || abs(smoothY - lastEmitY) > EMIT_THRESHOLD) {
            lastEmitX = smoothX
            lastEmitY = smoothY
            onTiltChanged(smoothX, smoothY)
        }
    }

    private fun applyDeadzone(value: Float, deadzone: Float): Float = when {
        value > deadzone -> value - deadzone
        value < -deadzone -> value + deadzone
        else -> 0f
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    companion object {
        private const val WARMUP_SAMPLES = 6
        private const val DEADZONE = 0.012f
        private const val SENSITIVITY = 0.28f
        private const val DAMPING_RATE = 6.5f      // ~150ms natural settle time
        private const val NEUTRAL_DRIFT_RATE = 0.22f // ~4.5s gentle neutral adaptation
        private const val EMIT_THRESHOLD = 0.004f
    }
}
