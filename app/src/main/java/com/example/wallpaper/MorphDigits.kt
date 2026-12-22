package com.example.wallpaper

import android.graphics.Matrix
import android.graphics.Path
import android.graphics.RectF

/** Contornos pré-calculados nas duas telas; por quadro só se interpolam os pontos. */
internal class MorphPath(private val lock: Path, private val home: Path) {
    val out = Path()
    private val lockBounds = RectF().also { lock.computeBounds(it, true) }
    private val homeBounds = RectF().also { home.computeBounds(it, true) }
    private val matrix = Matrix()
    private val target = RectF()
    private val compatible = lock.isInterpolatable(home)

    fun update(mix: Float) {
        out.rewind()
        if (compatible && lock.interpolate(home, if (WEIGHT_IS_START) 1f - mix else mix, out)) return
        // Fonte sem contornos compatíveis: move e escala o contorno mais próximo.
        target.set(
            mixF(lockBounds.left, homeBounds.left, mix), mixF(lockBounds.top, homeBounds.top, mix),
            mixF(lockBounds.right, homeBounds.right, mix), mixF(lockBounds.bottom, homeBounds.bottom, mix),
        )
        val nearLock = mix < 0.5f
        matrix.setRectToRect(if (nearLock) lockBounds else homeBounds, target, Matrix.ScaleToFit.FILL)
        (if (nearLock) lock else home).transform(matrix, out)
    }

    private fun mixF(a: Float, b: Float, t: Float) = a + (b - a) * t

    private companion object {
        /** Descobre em tempo de execução qual extremo o peso de Path.interpolate representa. */
        val WEIGHT_IS_START: Boolean by lazy {
            val a = Path().apply { moveTo(0f, 0f); lineTo(0f, 1f) }
            val b = Path().apply { moveTo(10f, 0f); lineTo(10f, 1f) }
            val r = Path()
            a.interpolate(b, 1f, r)
            val bounds = RectF().also { r.computeBounds(it, true) }
            bounds.left < 5f
        }
    }
}
