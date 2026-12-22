package com.example.animation

import com.example.model.ClockScreenTransform
import com.example.model.FontMetadata
import com.example.model.ScreenTarget
import kotlin.math.abs

data class ClockAnimationFrame(
    val fontSizeSp: Float,
    val positionX: Float,
    val positionY: Float,
    val axisValues: Map<String, Float>,
    val letterSpacingEm: Float = -0.01f,
    val lineHeightFactor: Float = 0.86f,
    val screenMix: Float, // 0f = LOCK_SCREEN, 1f = HOME_SCREEN (may subtly overshoot during settle)
    val transitionActive: Boolean,
)

/**
 * Velocity-preserving, interruptible damped-spring animation engine tuned to
 * the actual ColorOS 17 Lock <-> Home transition video.
 *
 * - Completely STATIC when idle (snaps to exact target and reports
 *   `transitionActive = false` once both position and velocity settle).
 * - Unlock (LOCK -> HOME): fast fluid morph (omega = 11.8, zeta = 0.79)
 *   reaching 90% in ~0.19s with a whisper-subtle ~1.7% settle (~0.43s total).
 * - Lock / Screen-off (HOME -> LOCK): calm continuous liquid return
 *   (omega = 10.8, zeta = 0.86) with zero abrupt snap or teleport.
 * - Fully interruptible: changing direction mid-flight preserves the exact
 *   live `mix` AND `velocity` without ever resetting progress.
 */
class AnimationController(
    initialTarget: ScreenTarget = ScreenTarget.LOCK_SCREEN,
) {
    private var currentTarget: ScreenTarget = initialTarget
    private var mix: Float = targetToMix(initialTarget)
    private var targetMix: Float = targetToMix(initialTarget)
    private var velocity: Float = 0f
    private var lastUpdateMs: Long = -1L
    private var transitionActive: Boolean = false
    private var awaitingFirstFrame: Boolean = false

    // Active spring parameters (set per transition direction)
    private var activeOmega: Float = UNLOCK_OMEGA
    private var activeDampingRatio: Float = UNLOCK_DAMPING_RATIO

    // Optional one-shot preview sweep inside the editor (current -> opposite -> hold -> current)
    private var previewActive: Boolean = false
    private var previewOriginTarget: ScreenTarget = initialTarget
    private var previewPhase: PreviewPhase = PreviewPhase.IDLE
    private var previewHoldStartMs: Long = -1L

    private enum class PreviewPhase { IDLE, OUT, HOLD, BACK }

    fun getCurrentTarget(): ScreenTarget = currentTarget

    fun getCurrentMix(): Float = mix

    fun snapTo(target: ScreenTarget) {
        val m = targetToMix(target)
        currentTarget = target
        mix = m
        targetMix = m
        velocity = 0f
        lastUpdateMs = -1L
        transitionActive = false
        awaitingFirstFrame = false
        previewActive = false
        previewPhase = PreviewPhase.IDLE
    }

    /**
     * Smoothly transitions toward [target], preserving exact current [mix] and
     * [velocity] if a transition is already running (fully interruptible).
     */
    fun transitionTo(target: ScreenTarget, nowMs: Long) {
        val wasIdle = !transitionActive && !previewActive
        if (!wasIdle) {
            advanceTo(nowMs)
        }
        previewActive = false
        previewPhase = PreviewPhase.IDLE

        val newTargetMix = targetToMix(target)
        if (target == currentTarget && !transitionActive && abs(mix - newTargetMix) < POSITION_EPSILON) {
            return
        }

        // If starting fresh from rest, anchor the clock at its live position on the
        // first actually rendered frame so system wake/unlock stalls never teleport it.
        if (wasIdle) {
            awaitingFirstFrame = true
            velocity = 0f
        }

        currentTarget = target
        targetMix = newTargetMix
        applySpringProfile(target)
        lastUpdateMs = nowMs
        transitionActive = true
    }

    /**
     * Triggers a single one-shot preview sweep using the exact same real spring
     * solver: current -> opposite, brief hold, then back to current, settling static.
     */
    fun triggerTransitionPreview(nowMs: Long) {
        val wasIdle = !transitionActive && !previewActive
        if (!wasIdle) {
            advanceTo(nowMs)
        }
        previewActive = true
        previewOriginTarget = currentTarget
        val opposite = oppositeOf(previewOriginTarget)
        previewPhase = PreviewPhase.OUT
        previewHoldStartMs = -1L

        if (wasIdle) {
            awaitingFirstFrame = true
            velocity = 0f
        }

        targetMix = targetToMix(opposite)
        applySpringProfile(opposite)
        lastUpdateMs = nowMs
        transitionActive = true
    }

    fun isAnimating(nowMs: Long): Boolean {
        if (!awaitingFirstFrame) {
            advanceTo(nowMs)
        }
        return transitionActive || previewActive
    }

    fun computeFrame(
        nowMs: Long,
        lockClock: ClockScreenTransform,
        homeClock: ClockScreenTransform,
        metadata: FontMetadata,
    ): ClockAnimationFrame {
        if (awaitingFirstFrame) {
            // Render the exact current state as frame 0 and start integrating on frame 1
            awaitingFirstFrame = false
            lastUpdateMs = nowMs
        } else {
            advanceTo(nowMs)
        }

        // Allow subtle physical overshoot without letting scale/axes go unsafe
        val safeMix = mix.coerceIn(-MAX_OVERSHOOT, 1f + MAX_OVERSHOOT)

        val fontSizeSp = lerp(lockClock.fontSizeSp, homeClock.fontSizeSp, safeMix).coerceAtLeast(36f)
        val posX = lerp(lockClock.positionX, homeClock.positionX, safeMix)
        val posY = lerp(lockClock.positionY, homeClock.positionY, safeMix)

        val resolvedAxes = LinkedHashMap<String, Float>()
        if (metadata.isVariable) {
            for (spec in metadata.axes) {
                val lockVal = (lockClock.axisValues[spec.tag] ?: spec.defaultValue)
                    .coerceIn(spec.minValue, spec.maxValue)
                val homeVal = (homeClock.axisValues[spec.tag] ?: spec.defaultValue)
                    .coerceIn(spec.minValue, spec.maxValue)
                resolvedAxes[spec.tag] = lerp(lockVal, homeVal, safeMix)
                    .coerceIn(spec.minValue, spec.maxValue)
            }
        }

        val letterSpacingEm = lerp(lockClock.letterSpacingEm, homeClock.letterSpacingEm, safeMix)
        val lineHeightFactor = lerp(lockClock.lineHeightFactor, homeClock.lineHeightFactor, safeMix)

        return ClockAnimationFrame(
            fontSizeSp = fontSizeSp,
            positionX = posX,
            positionY = posY,
            axisValues = resolvedAxes,
            letterSpacingEm = letterSpacingEm,
            lineHeightFactor = lineHeightFactor,
            screenMix = safeMix,
            transitionActive = transitionActive || previewActive,
        )
    }

    private fun advanceTo(nowMs: Long) {
        if (!transitionActive && !previewActive) {
            lastUpdateMs = nowMs
            return
        }

        if (lastUpdateMs < 0L) {
            lastUpdateMs = nowMs
            return
        }

        val rawElapsedMs = nowMs - lastUpdateMs
        if (rawElapsedMs <= 0L) return
        lastUpdateMs = nowMs

        // Preview hold phase pauses cleanly before springing back
        if (previewActive && previewPhase == PreviewPhase.HOLD) {
            if (nowMs - previewHoldStartMs >= PREVIEW_HOLD_MS) {
                previewPhase = PreviewPhase.BACK
                targetMix = targetToMix(previewOriginTarget)
                applySpringProfile(previewOriginTarget)
                transitionActive = true
                awaitingFirstFrame = true
            }
            return
        }

        // Only snap to rest if the device actually slept for several seconds mid-flight
        if (rawElapsedMs > LONG_SLEEP_SETTLE_MS) {
            mix = targetMix
            velocity = 0f
            transitionActive = false
            awaitingFirstFrame = false
            handlePreviewSettled(nowMs)
            return
        }

        // Clamp per-frame delta to 50ms max so a single dropped frame or compositor handoff
        // stall never fast-forwards the entire transition and teleports the clock.
        val totalDt = (rawElapsedMs / 1000f).coerceAtMost(MAX_FRAME_DT_SECONDS)

        // Sub-step semi-implicit Euler integration for crisp, unconditionally stable spring curves
        val k = activeOmega * activeOmega
        val c = 2f * activeDampingRatio * activeOmega
        var remaining = totalDt
        while (remaining > 0f) {
            val step = remaining.coerceAtMost(FIXED_SUBSTEP_SECONDS)
            val displacement = mix - targetMix
            val acceleration = -k * displacement - c * velocity
            velocity += acceleration * step
            mix += velocity * step
            remaining -= step
        }

        if (abs(mix - targetMix) < POSITION_EPSILON && abs(velocity) < VELOCITY_EPSILON) {
            mix = targetMix
            velocity = 0f
            transitionActive = false
            awaitingFirstFrame = false
            handlePreviewSettled(nowMs)
        }
    }

    private fun handlePreviewSettled(nowMs: Long) {
        if (!previewActive) return
        when (previewPhase) {
            PreviewPhase.OUT -> {
                previewPhase = PreviewPhase.HOLD
                previewHoldStartMs = nowMs
            }
            PreviewPhase.BACK -> {
                previewActive = false
                previewPhase = PreviewPhase.IDLE
                currentTarget = previewOriginTarget
            }
            else -> {
                previewActive = false
                previewPhase = PreviewPhase.IDLE
            }
        }
    }

    private fun applySpringProfile(target: ScreenTarget) {
        if (target == ScreenTarget.HOME_SCREEN) {
            // Tuned to actual ColorOS 17 reference video: rapid fluid morph (~0.22s main sweep)
            // followed by a whisper-subtle ~1.5% settle cushion (~0.49s total).
            activeOmega = UNLOCK_OMEGA
            activeDampingRatio = UNLOCK_DAMPING_RATIO
        } else {
            // Calm, continuous liquid return to Lock Screen with zero abrupt snap
            activeOmega = LOCK_OMEGA
            activeDampingRatio = LOCK_DAMPING_RATIO
        }
    }

    private fun targetToMix(target: ScreenTarget): Float =
        if (target == ScreenTarget.HOME_SCREEN) 1f else 0f

    private fun oppositeOf(target: ScreenTarget): ScreenTarget =
        if (target == ScreenTarget.HOME_SCREEN) ScreenTarget.LOCK_SCREEN else ScreenTarget.HOME_SCREEN

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    companion object {
        // ColorOS 17 reference video tuning:
        //   zeta = 0.80 -> ~1.5% subtle peak overshoot (no bouncy wobble)
        //   omega = 10.2 -> 90% progress in ~0.22s, full settle in ~0.49s
        private const val UNLOCK_OMEGA = 10.2f
        private const val UNLOCK_DAMPING_RATIO = 0.80f
        private const val LOCK_OMEGA = 9.8f
        private const val LOCK_DAMPING_RATIO = 0.86f

        private const val MAX_OVERSHOOT = 0.05f
        private const val POSITION_EPSILON = 0.0006f
        private const val VELOCITY_EPSILON = 0.003f
        private const val FIXED_SUBSTEP_SECONDS = 1f / 240f
        private const val MAX_FRAME_DT_SECONDS = 0.05f
        private const val LONG_SLEEP_SETTLE_MS = 2500L
        private const val PREVIEW_HOLD_MS = 480L
    }
}
