package com.example.ui

import android.graphics.RectF
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Battery5Bar
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Mail
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SignalCellular4Bar
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.animation.AnimationController
import com.example.depth.ParallaxSensorController
import com.example.model.FontMetadata
import com.example.model.ScreenTarget
import com.example.model.WallpaperScreenConfig
import com.example.model.WallpaperSettingsState
import com.example.typography.TypographyEngine
import com.example.wallpaper.WallpaperBlurCache
import com.example.wallpaper.WallpaperRenderer

/**
 * Interactive ColorOS 17-inspired smartphone preview embedding the live
 * [WallpaperRenderer] Canvas on BOTH Lock Screen and Home Screen.
 *
 * - Completely static when idle on either screen.
 * - Smoothly interpolates size, X position, Y position, and real OpenType
 *   axes ONLY when switching between Lock Screen and Home Screen.
 * - Supports dragging the clock (X/Y) and stretching its bottom-right handle
 *   independently on both Lock Screen and Home Screen.
 */
@Composable
fun WallpaperPreview(
    state: WallpaperSettingsState,
    fontMetadata: FontMetadata?,
    typographyEngine: TypographyEngine,
    previewTransitionCounter: Int,
    showSelectionFrame: Boolean,
    showDepthPreview: Boolean = false,
    depthRevision: Int = 0,
    onSelectScreen: (ScreenTarget) -> Unit,
    onClockDragged: (dxFraction: Float, dyFraction: Float) -> Unit,
    onClockHandleDragged: (dxFraction: Float, dyFraction: Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val renderer = remember(typographyEngine) { WallpaperRenderer(context.applicationContext, typographyEngine) }
    val animationController = remember { AnimationController(state.activeScreen) }
    val clockBounds = remember { RectF() }

    var tiltX by remember { mutableStateOf(0f) }
    var tiltY by remember { mutableStateOf(0f) }

    val lockDepth = state.lockScreen.depth
    val parallaxEnabled = state.activeScreen == ScreenTarget.LOCK_SCREEN &&
        lockDepth.enabled &&
        lockDepth.parallaxEnabled &&
        !showDepthPreview

    DisposableEffect(context, parallaxEnabled) {
        if (!parallaxEnabled) {
            onDispose {}
        } else {
            val controller = ParallaxSensorController(context.applicationContext) { tx, ty ->
                tiltX = tx
                tiltY = ty
            }
            controller.start()
            onDispose {
                controller.stop()
            }
        }
    }

    var blurRevision by remember { mutableIntStateOf(0) }

    DisposableEffect(Unit) {
        val listener: () -> Unit = { blurRevision++ }
        WallpaperBlurCache.addListener(listener)
        onDispose { WallpaperBlurCache.removeListener(listener) }
    }

    DisposableEffect(renderer) {
        onDispose { renderer.release() }
    }

    var wallNowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var animNowMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var activeDragMode by remember { mutableStateOf(ClockDragMode.NONE) }
    var animationTrigger by remember { mutableLongStateOf(0L) }

    LaunchedEffect(state.activeScreen) {
        val t = SystemClock.elapsedRealtime()
        animationController.transitionTo(state.activeScreen, t)
        animNowMs = t
        animationTrigger = t
    }

    LaunchedEffect(previewTransitionCounter) {
        if (previewTransitionCounter > 0) {
            val t = SystemClock.elapsedRealtime()
            animationController.triggerTransitionPreview(t)
            animNowMs = t
            animationTrigger = t
        }
    }

    // Run high-FPS loop ONLY while transitioning; remain 100% static when idle.
    LaunchedEffect(animationTrigger) {
        while (animationController.isAnimating(SystemClock.elapsedRealtime())) {
            withFrameMillis { animNowMs = SystemClock.elapsedRealtime() }
        }
        animNowMs = SystemClock.elapsedRealtime()
        if (!parallaxEnabled) {
            tiltX = 0f
            tiltY = 0f
        }
    }

    // Keep displayed clock time accurate on minute/second ticks without animating font axes
    LaunchedEffect(state.typography.showSeconds) {
        while (true) {
            val frameNow = System.currentTimeMillis()
            val delayMs = if (state.typography.showSeconds) {
                1000L - (frameNow % 1000L)
            } else {
                60_000L - (frameNow % 60_000L)
            }.coerceAtLeast(100L)
            kotlinx.coroutines.delay(delayMs)
            wallNowMs = System.currentTimeMillis()
        }
    }

    val isHome = state.activeScreen == ScreenTarget.HOME_SCREEN
    val screenConfig = state.configFor(state.activeScreen)
    val previewCd = stringResource(R.string.cd_preview_phone)

    val currentOnClockDragged by androidx.compose.runtime.rememberUpdatedState(onClockDragged)
    val currentOnClockHandleDragged by androidx.compose.runtime.rememberUpdatedState(onClockHandleDragged)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .semantics { contentDescription = previewCd }
            .testTag("wallpaper_preview_frame"),
        contentAlignment = Alignment.Center,
    ) {
        val phoneAspect = 9f / 19.6f
        val maxPhoneHeight = maxHeight
        val maxPhoneWidth = maxWidth * 0.78f
        val computedWidth = minOf(maxPhoneWidth, maxPhoneHeight * phoneAspect)
        val computedHeight = computedWidth / phoneAspect

        // Left peeking card
        PeekingSideCard(
            config = if (isHome) state.lockScreen else null,
            isAod = !isHome,
            width = computedWidth,
            height = computedHeight * 0.94f,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .offset(x = -(computedWidth * 0.84f))
                .alpha(0.68f)
                .clickable { if (isHome) onSelectScreen(ScreenTarget.LOCK_SCREEN) },
        )

        // Right peeking card
        if (!isHome) {
            PeekingSideCard(
                config = state.homeScreen,
                isAod = false,
                width = computedWidth,
                height = computedHeight * 0.94f,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .offset(x = computedWidth * 0.84f)
                    .alpha(0.72f)
                    .clickable { onSelectScreen(ScreenTarget.HOME_SCREEN) },
            )
        }

        // Main focused smartphone preview card
        Box(
            modifier = Modifier
                .width(computedWidth)
                .height(computedHeight)
                .shadow(
                    elevation = 18.dp,
                    shape = RoundedCornerShape(30.dp),
                    ambientColor = Color.Black.copy(alpha = 0.5f),
                )
                .clip(RoundedCornerShape(30.dp))
                .background(Color(0xFF0A0C0F))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(30.dp))
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { startOffset ->
                            val handleHitRadius = 40.dp.toPx()
                            val nearCorner = !clockBounds.isEmpty &&
                                kotlin.math.hypot(
                                    startOffset.x - clockBounds.right,
                                    startOffset.y - clockBounds.bottom,
                                ) <= handleHitRadius
                            activeDragMode = if (nearCorner) {
                                ClockDragMode.RESIZE_HANDLE
                            } else {
                                ClockDragMode.MOVE
                            }
                        },
                        onDragEnd = { activeDragMode = ClockDragMode.NONE },
                        onDragCancel = { activeDragMode = ClockDragMode.NONE },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val dx = dragAmount.x / size.width.toFloat().coerceAtLeast(1f)
                            val dy = dragAmount.y / size.height.toFloat().coerceAtLeast(1f)
                            when (activeDragMode) {
                                ClockDragMode.RESIZE_HANDLE -> currentOnClockHandleDragged(dx, dy)
                                ClockDragMode.MOVE -> currentOnClockDragged(dx, dy)
                                ClockDragMode.NONE -> Unit
                            }
                        },
                    )
                },
        ) {
            val metadata = fontMetadata ?: typographyEngine.getCurrentMetadata()
            val animFrame = animationController.computeFrame(
                nowMs = animNowMs,
                lockClock = state.typography.lockClock,
                homeClock = state.typography.homeClock,
                metadata = metadata,
            )
            val visualMix = animFrame.screenMix.coerceIn(0f, 1f)
            val lockChromeAlpha = (1f - (visualMix / 0.34f)).coerceIn(0f, 1f)
            val homeChromeProgress = ((visualMix - 0.24f) / 0.76f).coerceIn(0f, 1f)
            val homeChromeAlpha = homeChromeProgress * homeChromeProgress * (3f - 2f * homeChromeProgress)
            val homeChromeScale = 1.12f - 0.12f * homeChromeAlpha

            Canvas(modifier = Modifier.fillMaxSize()) {
                // Read blurRevision in the draw phase so only the Canvas redraws when async blur lands
                @Suppress("UNUSED_VARIABLE")
                val latestBlurRevision = blurRevision

                // Always render the clock on BOTH Lock Screen and Home Screen previews
                drawIntoCanvas { composeCanvas ->
                    renderer.drawFrame(
                        canvas = composeCanvas.nativeCanvas,
                        width = size.width.toInt(),
                        height = size.height.toInt(),
                        state = state,
                        screenConfig = screenConfig,
                        animationFrame = animFrame,
                        nowMillis = wallNowMs,
                        drawClockOverlay = true,
                        showDepthPreview = showDepthPreview,
                        depthRevision = depthRevision,
                        parallaxTiltX = tiltX,
                        parallaxTiltY = tiltY,
                        outClockBounds = clockBounds,
                    )
                }

                // Signature ColorOS 17 resizable frame & curved bottom-right handle on active screen
                if (showSelectionFrame && !showDepthPreview && !clockBounds.isEmpty) {
                    val cornerPx = 16.dp.toPx()
                    val strokeAlpha = if (activeDragMode != ClockDragMode.NONE) 0.90f else 0.54f
                    drawRoundRect(
                        color = Color.White.copy(alpha = strokeAlpha),
                        topLeft = Offset(clockBounds.left, clockBounds.top),
                        size = Size(clockBounds.width(), clockBounds.height()),
                        cornerRadius = CornerRadius(cornerPx, cornerPx),
                        style = Stroke(width = 1.3.dp.toPx()),
                    )

                    val arcSize = cornerPx * 2f
                    drawArc(
                        color = Color.White.copy(alpha = 0.96f),
                        startAngle = 8f,
                        sweepAngle = 76f,
                        useCenter = false,
                        topLeft = Offset(clockBounds.right - arcSize, clockBounds.bottom - arcSize),
                        size = Size(arcSize, arcSize),
                        style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
            }

            val resolvedEffects = screenConfig.effects.resolveRenderedEffects()
            val lightBackdrop = screenConfig.preset.isLightBackdrop &&
                resolvedEffects.dimAmount < 0.3f &&
                resolvedEffects.brightness > 0.72f
            val chromeColor = if (lightBackdrop) Color(0xFF1D242B) else Color(0xFFF3F5F8)

            // Minimal status bar overlay
            PhoneStatusBar(
                chromeColor = chromeColor,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 9.dp),
            )

            // Lock screen bottom ring shortcuts fade cleanly with the unified transition mix
            if (lockChromeAlpha > 0.01f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .graphicsLayer {
                            alpha = lockChromeAlpha
                            translationY = (1f - lockChromeAlpha) * 8.dp.toPx()
                        },
                ) {
                    LockScreenChromeOverlay(chromeColor = chromeColor)
                }
            }

            // Home screen icon grid & dock emerge progressively with subtle scale-in (matching ColorOS 17 video)
            if (homeChromeAlpha > 0.01f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .graphicsLayer {
                            alpha = homeChromeAlpha
                            scaleX = homeChromeScale
                            scaleY = homeChromeScale
                            translationY = (1f - homeChromeAlpha) * 14.dp.toPx()
                        },
                ) {
                    HomeScreenChromeOverlay(chromeColor = chromeColor)
                }
            }
        }
    }
}

private enum class ClockDragMode { NONE, MOVE, RESIZE_HANDLE }

@Composable
private fun PeekingSideCard(
    config: WallpaperScreenConfig?,
    isAod: Boolean,
    width: androidx.compose.ui.unit.Dp,
    height: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .width(width)
            .height(height)
            .clip(RoundedCornerShape(28.dp))
            .background(if (isAod) Color(0xFF040507) else Color(0xFF181C22))
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(28.dp)),
    ) {
        if (!isAod && config != null) {
            if (config.preset.drawableRes != null || !config.customImagePath.isNullOrBlank()) {
                SampledWallpaperImage(
                    drawableRes = config.preset.drawableRes,
                    filePath = if (config.preset.drawableRes == null) config.customImagePath else null,
                    contentDescription = null,
                    maxDimPx = 280,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(config.solidBaseColor)),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.25f)),
            )
        }
    }
}

@Composable
private fun PhoneStatusBar(
    chromeColor: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "9:41",
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.sp,
            ),
            color = chromeColor.copy(alpha = 0.88f),
        )
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(Color(0xFF0A0C0F)),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.SignalCellular4Bar,
                contentDescription = null,
                tint = chromeColor.copy(alpha = 0.86f),
                modifier = Modifier.size(10.dp),
            )
            Icon(
                imageVector = Icons.Rounded.Wifi,
                contentDescription = null,
                tint = chromeColor.copy(alpha = 0.86f),
                modifier = Modifier.size(10.dp),
            )
            Icon(
                imageVector = Icons.Rounded.Battery5Bar,
                contentDescription = null,
                tint = chromeColor.copy(alpha = 0.86f),
                modifier = Modifier.size(11.dp),
            )
        }
    }
}

@Composable
private fun LockScreenChromeOverlay(chromeColor: Color) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LockShortcutRing(icon = Icons.Rounded.FlashlightOn, chromeColor = chromeColor)
            Text(
                text = stringResource(R.string.preview_drag_hint),
                fontSize = 8.sp,
                color = chromeColor.copy(alpha = 0.72f),
                maxLines = 1,
            )
            LockShortcutRing(icon = Icons.Rounded.CameraAlt, chromeColor = chromeColor)
        }
    }
}

@Composable
private fun LockShortcutRing(icon: ImageVector, chromeColor: Color) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .border(1.dp, chromeColor.copy(alpha = 0.42f), CircleShape)
            .background(Color.Black.copy(alpha = 0.28f))
            .padding(3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = chromeColor.copy(alpha = 0.94f),
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@Composable
private fun HomeScreenChromeOverlay(chromeColor: Color) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            PreviewAppIcon(Icons.Rounded.PhotoLibrary, Color(0xFF476C8A), "Photos", chromeColor)
            PreviewAppIcon(Icons.Rounded.Mail, Color(0xFF7B5B51), "Mail", chromeColor)
            PreviewAppIcon(Icons.Rounded.Settings, Color(0xFF555E6B), "Settings", chromeColor)
            PreviewAppIcon(Icons.Rounded.CameraAlt, Color(0xFF3E4A47), "Camera", chromeColor)
        }

        Surface(
            shape = CircleShape,
            color = Color.White.copy(alpha = 0.18f),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(9.dp),
                )
                Box(modifier = Modifier.size(4.dp).clip(CircleShape).background(Color.White))
                Box(modifier = Modifier.size(4.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.45f)))
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            PreviewDockDot(Icons.Rounded.Call, Color(0xFF4C7C62))
            PreviewDockDot(Icons.Rounded.Forum, Color(0xFF4C6B94))
            PreviewDockDot(Icons.Rounded.PhotoLibrary, Color(0xFF8C735B))
            PreviewDockDot(Icons.Rounded.CameraAlt, Color(0xFF4A505A))
        }
    }
}

@Composable
private fun PreviewAppIcon(
    icon: ImageVector,
    tintBg: Color,
    label: String,
    labelColor: Color,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(tintBg.copy(alpha = 0.92f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.94f),
                modifier = Modifier.size(15.dp),
            )
        }
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = label,
            fontSize = 7.sp,
            color = labelColor.copy(alpha = 0.88f),
            maxLines = 1,
        )
    }
}

@Composable
private fun PreviewDockDot(icon: ImageVector, tintBg: Color) {
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(tintBg.copy(alpha = 0.94f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.94f),
            modifier = Modifier.size(14.dp),
        )
    }
}
