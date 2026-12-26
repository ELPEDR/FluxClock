package com.example

import android.graphics.Bitmap
import android.media.ExifInterface
import com.example.util.ImageOrientation
import com.example.wallpaper.DepthWarpMesh
import com.example.wallpaper.DynamicClockWallpaperService
import com.example.wallpaper.WallpaperRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BugFixesTest {

    // --- BUG-04: Home Screen clock page scroll offset ---

    @Test
    fun bug04_homeClockScroll_multiPageTracksPages1to1FromPageZero() {
        val w = 1080
        // 3 pages -> xOffsetStep = 0.5f, main home page at 0.0f
        assertEquals(0f, DynamicClockWallpaperService.computeHomeClockScrollPx(w, 0.0f, 0.5f, anchorOffset = 0.0f), 0.01f)
        assertEquals(-540f, DynamicClockWallpaperService.computeHomeClockScrollPx(w, 0.25f, 0.5f, anchorOffset = 0.0f), 0.01f)
        assertEquals(-1080f, DynamicClockWallpaperService.computeHomeClockScrollPx(w, 0.5f, 0.5f, anchorOffset = 0.0f), 0.01f)
        assertEquals(-2160f, DynamicClockWallpaperService.computeHomeClockScrollPx(w, 1.0f, 0.5f, anchorOffset = 0.0f), 0.01f)
    }

    @Test
    fun bug04_homeClockScroll_oneUiCenteredHomePageNeverClipsClock() {
        val w = 1080
        // Regression: Samsung One UI may rest on xOffset = 0.5f (middle page) or send xOffsetStep = 0f.
        // Anchored on 0.5f, resting stays strictly at 0px; swiping moves ±1 screen width relative to home page.
        assertEquals(0f, DynamicClockWallpaperService.computeHomeClockScrollPx(w, 0.5f, 0.5f, anchorOffset = 0.5f), 0.01f)
        assertEquals(-1080f, DynamicClockWallpaperService.computeHomeClockScrollPx(w, 1.0f, 0.5f, anchorOffset = 0.5f), 0.01f)
        assertEquals(1080f, DynamicClockWallpaperService.computeHomeClockScrollPx(w, 0.0f, 0.5f, anchorOffset = 0.5f), 0.01f)

        // Unsupported/disabled scrolling (xOffsetStep = 0f) or null anchor always stays at 0px (ignores xPixelOffset).
        assertEquals(0f, DynamicClockWallpaperService.computeHomeClockScrollPx(w, 0.5f, 0f, anchorOffset = null), 0.01f)
        assertEquals(0f, DynamicClockWallpaperService.computeHomeClockScrollPx(w, 0.2f, 0f, anchorOffset = 0.0f), 0.01f)
        assertEquals(0f, DynamicClockWallpaperService.computeHomeClockScrollPx(w, 0.5f, 1f, anchorOffset = 0.5f, allowUnitStep = false), 0.01f)
        assertEquals(-540f, DynamicClockWallpaperService.computeHomeClockScrollPx(w, 1.0f, 1f, anchorOffset = 0.5f, allowUnitStep = true), 0.01f)
        assertEquals(0f, DynamicClockWallpaperService.computeHomeClockScrollPx(0, 0.5f, 0.5f, anchorOffset = 0.0f), 0.01f)
    }

    @Test
    fun bug04_snapOffsetToNearestPage_snapsCleanly() {
        assertEquals(0.0f, DynamicClockWallpaperService.snapOffsetToNearestPage(0.04f, 0.5f), 0.001f)
        assertEquals(0.5f, DynamicClockWallpaperService.snapOffsetToNearestPage(0.48f, 0.5f), 0.001f)
        assertEquals(1.0f, DynamicClockWallpaperService.snapOffsetToNearestPage(0.96f, 0.5f), 0.001f)
    }

    // --- BUG-05 + Regression: Natural single-surface depth tilt mesh warp & continuous overscale ---

    @Test
    fun bug05_depthWarpMesh_overscaleConvergesSmoothlyWithNoJump() {
        val dstW = 1080f
        val dstH = 2400f
        val srcW = 1440f
        val srcH = 3168f
        val baseScale = 1.03f
        val maxWarp = dstW * 0.042f
        val fullMargin = maxWarp * DepthWarpMesh.MARGIN_FACTOR + 2f

        val scaleAtFadeZero = DepthWarpMesh.computeWarpOverscaleMultiplier(dstW, dstH, srcW, srcH, baseScale, marginPx = 0f)
        val scaleAtTinyFade = DepthWarpMesh.computeWarpOverscaleMultiplier(dstW, dstH, srcW, srcH, baseScale, marginPx = fullMargin * 0.005f)
        val scaleAtFullFade = DepthWarpMesh.computeWarpOverscaleMultiplier(dstW, dstH, srcW, srcH, baseScale, marginPx = fullMargin)

        assertEquals(baseScale, scaleAtFadeZero, 0.0001f)
        assertTrue("Expected zero jump as depthFadeAlpha -> 0 ($scaleAtTinyFade vs $scaleAtFadeZero)", kotlin.math.abs(scaleAtTinyFade - scaleAtFadeZero) < 0.002f)
        assertTrue("Expected full fade margin >= baseScale", scaleAtFullFade >= baseScale)
    }

    @Test
    fun bug05_depthWarpMesh_deformsContinuouslyAndKeepsBordersCovered() {
        val mesh = DepthWarpMesh()
        val depth = FloatArray(DepthWarpMesh.VERTEX_COUNT) { idx ->
            val row = idx / (DepthWarpMesh.MESH_COLS + 1)
            row.toFloat() / DepthWarpMesh.MESH_ROWS // 0 (top sky) -> 1 (bottom foreground)
        }
        mesh.setDepthGridForTest(depth)

        val w = 1080f
        val h = 2400f
        val maxWarp = w * 0.042f // 100% strength
        val verts = mesh.updateVertices(
            dstWidth = w,
            dstHeight = h,
            srcWidth = 1440f,
            srcHeight = 3168f,
            baseUserScale = 1.0f,
            tiltX = 1.0f,
            tiltY = 0.5f,
            maxWarpPx = maxWarp,
        )

        val stride = (DepthWarpMesh.MESH_COLS + 1) * 2
        val topCenterX = verts[DepthWarpMesh.MESH_COLS / 2 * 2]
        val midCenterX = verts[(DepthWarpMesh.MESH_ROWS / 2) * stride + DepthWarpMesh.MESH_COLS / 2 * 2]
        val bottomCenterX = verts[DepthWarpMesh.MESH_ROWS * stride + DepthWarpMesh.MESH_COLS / 2 * 2]

        // Far sky leans opposite, foreground leans forward, midground sits smoothly between them.
        assertTrue("Expected foreground to shift further right than midground ($bottomCenterX vs $midCenterX)", bottomCenterX > midCenterX)
        assertTrue("Expected midground to shift further right than far sky ($midCenterX vs $topCenterX)", midCenterX > topCenterX)

        // Outer border vertices stay outside the viewport so tilt never reveals empty edges.
        for (r in 0..DepthWarpMesh.MESH_ROWS) {
            val leftX = verts[r * stride]
            val rightX = verts[r * stride + DepthWarpMesh.MESH_COLS * 2]
            assertTrue("Left border pulled inside viewport at row $r: $leftX", leftX <= 0f)
            assertTrue("Right border pulled inside viewport at row $r: $rightX", rightX >= w)
        }
        for (c in 0..DepthWarpMesh.MESH_COLS) {
            val topY = verts[c * 2 + 1]
            val botY = verts[DepthWarpMesh.MESH_ROWS * stride + c * 2 + 1]
            assertTrue("Top border pulled inside viewport at col $c: $topY", topY <= 0f)
            assertTrue("Bottom border pulled inside viewport at col $c: $botY", botY >= h)
        }
    }

    @Test
    fun bug05_depthWarpMesh_smoothingRemovesSharpNoise() {
        val w = 5
        val h = 5
        val src = FloatArray(w * h)
        src[12] = 1f // Single noisy spike in center
        val dst = FloatArray(w * h)
        val scratch = FloatArray(w * h)

        DepthWarpMesh.smoothGrid(src, dst, scratch, w, h, passes = 2)
        assertTrue("Center spike should be smoothed down", dst[12] < 0.5f)
        assertTrue("Neighbors should receive smooth falloff", dst[11] > 0f && dst[13] > 0f && dst[7] > 0f && dst[17] > 0f)
    }

    // --- BUG-02: EXIF orientation handling ---

    @Test
    fun bug02_exifOrientation_detectsQuarterTurnsAndMatrices() {
        assertNull(ImageOrientation.buildOrientationMatrix(ExifInterface.ORIENTATION_NORMAL))
        assertNull(ImageOrientation.buildOrientationMatrix(ExifInterface.ORIENTATION_UNDEFINED))

        assertTrue(ImageOrientation.isQuarterTurn(ExifInterface.ORIENTATION_ROTATE_90))
        assertTrue(ImageOrientation.isQuarterTurn(ExifInterface.ORIENTATION_ROTATE_270))
        assertTrue(ImageOrientation.isQuarterTurn(ExifInterface.ORIENTATION_TRANSPOSE))
        assertTrue(ImageOrientation.isQuarterTurn(ExifInterface.ORIENTATION_TRANSVERSE))
        assertFalse(ImageOrientation.isQuarterTurn(ExifInterface.ORIENTATION_ROTATE_180))
        assertFalse(ImageOrientation.isQuarterTurn(ExifInterface.ORIENTATION_FLIP_HORIZONTAL))

        listOf(
            ExifInterface.ORIENTATION_ROTATE_90,
            ExifInterface.ORIENTATION_ROTATE_180,
            ExifInterface.ORIENTATION_ROTATE_270,
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL,
            ExifInterface.ORIENTATION_FLIP_VERTICAL,
            ExifInterface.ORIENTATION_TRANSPOSE,
            ExifInterface.ORIENTATION_TRANSVERSE,
        ).forEach { orientation ->
            assertNotNull("Expected matrix for EXIF orientation $orientation", ImageOrientation.buildOrientationMatrix(orientation))
        }
    }

    @Test
    fun bug02_applyExifOrientation_rotatesDimensionsFor90Degrees() {
        val landscape = Bitmap.createBitmap(80, 40, Bitmap.Config.ARGB_8888)
        val rotated = ImageOrientation.applyExifOrientation(landscape, ExifInterface.ORIENTATION_ROTATE_90)
        assertEquals(40, rotated.width)
        assertEquals(80, rotated.height)
    }

    // --- BUG-03: Lock-Screen-only Depth Effect Fade Out / Fade In curve ---

    @Test
    fun bug03_depthFadeAlpha_smoothlyFadesFromLockToHome() {
        assertEquals(1f, WallpaperRenderer.computeDepthFadeAlpha(0f), 0.0001f)
        assertEquals(0f, WallpaperRenderer.computeDepthFadeAlpha(1f), 0.0001f)
        assertEquals(0f, WallpaperRenderer.computeDepthFadeAlpha(0.78f), 0.0001f)

        // Monotonic smooth decrease across Lock -> Home transition
        var prev = 1.001f
        for (i in 0..20) {
            val mix = i / 20f
            val alpha = WallpaperRenderer.computeDepthFadeAlpha(mix)
            assertTrue("Alpha should stay in [0, 1]", alpha in 0f..1f)
            assertTrue("Alpha should decrease monotonically ($alpha <= $prev at mix=$mix)", alpha <= prev + 0.0001f)
            prev = alpha
        }
    }

    // --- BUG-07: Lock Screen effects applied uniformly to Depth Effect foreground cutout ---

    @Test
    fun bug07_blurEffectAppliesToDepthWhileBackgroundBlurStaysBackgroundOnly() {
        // Background Blur (activeEffect != BLUR): wallpaper blurred, Depth Effect stays sharp.
        val bgOnly = com.example.model.EffectsConfig(
            activeEffect = com.example.model.WallpaperEffectType.NONE,
            blurRadius = 14f,
        ).resolveRenderedEffects()
        assertEquals(14f, bgOnly.blurRadius, 0.01f)
        assertEquals(0f, bgOnly.foregroundBlurRadius, 0.01f)

        val bgWithVignette = com.example.model.EffectsConfig(
            activeEffect = com.example.model.WallpaperEffectType.VIGNETTE,
            effectIntensity = 0.6f,
            blurRadius = 12f,
        ).resolveRenderedEffects()
        assertEquals(12f, bgWithVignette.blurRadius, 0.01f)
        assertEquals(0f, bgWithVignette.foregroundBlurRadius, 0.01f)

        // Blur effect (activeEffect == BLUR): applies identically to BOTH wallpaper and Depth Effect.
        val baseWithZeroBgBlur = com.example.model.EffectsConfig(blurRadius = 0f)
        val blurEffectCfg = baseWithZeroBgBlur
            .withSelectedEffect(com.example.model.WallpaperEffectType.BLUR)
            .withEffectIntensity(com.example.model.WallpaperEffectType.BLUR, 0.5f)
        val blurResolved = blurEffectCfg.resolveRenderedEffects()
        assertEquals(14f, blurResolved.blurRadius, 0.01f)
        assertEquals(14f, blurResolved.foregroundBlurRadius, 0.01f)

        // Switching back to Original clears Blur without leaking it into Background Blur.
        val backToOriginal = blurEffectCfg
            .withSelectedEffect(com.example.model.WallpaperEffectType.NONE)
            .resolveRenderedEffects()
        assertEquals(0f, backToOriginal.blurRadius, 0.01f)
        assertEquals(0f, backToOriginal.foregroundBlurRadius, 0.01f)
    }

    @Test
    fun bug07_shouldIsolateForegroundPostEffects_onlyWhenNeeded() {
        assertFalse(WallpaperRenderer.shouldIsolateForegroundPostEffects(0f, 0f, 0f))
        assertFalse(WallpaperRenderer.shouldIsolateForegroundPostEffects(0.004f, 0.002f, 0.001f))
        assertTrue(WallpaperRenderer.shouldIsolateForegroundPostEffects(0.10f, 0f, 0f))
        assertTrue(WallpaperRenderer.shouldIsolateForegroundPostEffects(0f, 0.35f, 0f))
        assertTrue(WallpaperRenderer.shouldIsolateForegroundPostEffects(0f, 0f, 0.18f))
    }

    @Test
    fun bug07_foregroundCutoutKey_invalidatesOnBlurOrSourceBitmapChange() {
        val sharpKey = WallpaperRenderer.buildForegroundCutoutKey(
            sourceKey = "res:crimson_peak",
            depthKey = "res:crimson_peak|rev:1",
            revision = 1,
            threshold = 0.50f,
            softness = 0.08f,
            quantizedBlur = 0,
            sourceBitmapId = 101,
            sourceWidth = 1080,
            sourceHeight = 2376,
        )
        val sameKey = WallpaperRenderer.buildForegroundCutoutKey(
            sourceKey = "res:crimson_peak",
            depthKey = "res:crimson_peak|rev:1",
            revision = 1,
            threshold = 0.50f,
            softness = 0.08f,
            quantizedBlur = 0,
            sourceBitmapId = 101,
            sourceWidth = 1080,
            sourceHeight = 2376,
        )
        val blurredKey = WallpaperRenderer.buildForegroundCutoutKey(
            sourceKey = "res:crimson_peak",
            depthKey = "res:crimson_peak|rev:1",
            revision = 1,
            threshold = 0.50f,
            softness = 0.08f,
            quantizedBlur = 12,
            sourceBitmapId = 202,
            sourceWidth = 168,
            sourceHeight = 370,
        )
        assertEquals(sharpKey, sameKey)
        assertTrue("Expected cache key to change when Lock blur bitmap updates", sharpKey != blurredKey)
    }

    @Test
    fun bug07_srcAtopOverlay_preservesTransparentPixelsAndMatchesOpaqueBackdrop() {
        val fgBitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        // Left half opaque white foreground; right half fully transparent background/clock area
        for (y in 0 until 4) {
            for (x in 0 until 2) fgBitmap.setPixel(x, y, android.graphics.Color.WHITE)
            for (x in 2 until 4) fgBitmap.setPixel(x, y, android.graphics.Color.TRANSPARENT)
        }

        val canvas = android.graphics.Canvas(fgBitmap)
        val dimPaint = android.graphics.Paint().apply {
            xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_ATOP)
            color = android.graphics.Color.argb(128, 8, 10, 14)
        }
        canvas.drawRect(0f, 0f, 4f, 4f, dimPaint)

        // Transparent pixels stay strictly transparent (zero leak over clock or double-dim on sky)
        assertEquals(0, android.graphics.Color.alpha(fgBitmap.getPixel(3, 1)))
        // Opaque foreground pixel is darkened and remains opaque
        val fgPixel = fgBitmap.getPixel(0, 1)
        assertEquals(255, android.graphics.Color.alpha(fgPixel))
        assertTrue("Expected foreground pixel to be dimmed (${android.graphics.Color.red(fgPixel)})", android.graphics.Color.red(fgPixel) < 180)
    }
}
