package com.example.ui

import android.app.Application
import android.app.WallpaperManager
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.example.R
import com.example.data.WallpaperSettingsRepository
import com.example.depth.DepthEstimatorFactory
import com.example.depth.DepthMapStore
import com.example.depth.DepthModelManager
import com.example.depth.ModelDownloadProgress
import com.example.depth.findDepthModelSpec
import com.example.model.ClockLayout
import com.example.model.DepthConfig
import com.example.model.EditorCategory
import com.example.model.EffectsConfig
import com.example.model.FontMetadata
import com.example.model.ScreenTarget
import com.example.model.SystemPalettePreset
import com.example.model.TimeFormatMode
import com.example.model.WallpaperEffectType
import com.example.model.WallpaperPreset
import com.example.model.WallpaperScreenConfig
import com.example.model.WallpaperSettingsState
import com.example.typography.TypographyEngine
import com.example.util.ImageOrientation
import com.example.wallpaper.DynamicClockWallpaperService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

sealed interface EditorUiEvent {
    data class ShowMessage(val message: String) : EditorUiEvent
    data object OpenSystemWallpaperPicker : EditorUiEvent
}

data class EditorUiState(
    val settings: WallpaperSettingsState = WallpaperSettingsState(),
    val savedSettings: WallpaperSettingsState = WallpaperSettingsState(),
    val selectedCategory: EditorCategory = EditorCategory.WALLPAPER,
    val panelExpanded: Boolean = true,
    val fontMetadata: FontMetadata? = null,
    val isLoaded: Boolean = false,
    val isDirty: Boolean = false,
    val showDiscardDialog: Boolean = false,
    val previewTransitionCounter: Int = 0,
    val depthUiState: DepthUiState = DepthUiState(selectedModel = findDepthModelSpec(null)),
)

class WallpaperEditorViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = WallpaperSettingsRepository(application)
    val typographyEngine = TypographyEngine(application)
    private val depthModelManager = DepthModelManager(application)
    private val depthMapStore = DepthMapStore(application)
    private var downloadJob: Job? = null
    private var generationJob: Job? = null

    private val _uiState = MutableStateFlow(EditorUiState())
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<EditorUiEvent>()
    val events: SharedFlow<EditorUiEvent> = _events.asSharedFlow()

    init {
        viewModelScope.launch {
            val loaded = repository.settingsFlow.first()
            val metadata = withContext(Dispatchers.IO) {
                typographyEngine.ensureFontLoaded(
                    importedFontPath = loaded.typography.importedFontPath,
                    importedFontFileName = loaded.typography.importedFontFileName,
                )
            }
            val mergedLockAxes = typographyEngine.mergeAxisValues(metadata, loaded.typography.lockClock.axisValues)
            val mergedHomeAxes = typographyEngine.mergeAxisValues(metadata, loaded.typography.homeClock.axisValues)
            val hydrated = loaded.copy(
                typography = loaded.typography.copy(
                    lockClock = loaded.typography.lockClock.copy(axisValues = mergedLockAxes),
                    homeClock = loaded.typography.homeClock.copy(axisValues = mergedHomeAxes),
                ),
            )
            val initialDepthState = buildDepthUiState(hydrated.configFor(hydrated.activeScreen), 0)
            _uiState.value = EditorUiState(
                settings = hydrated,
                savedSettings = hydrated,
                fontMetadata = metadata,
                isLoaded = true,
                isDirty = false,
                depthUiState = initialDepthState,
            )
        }
    }

    fun selectScreen(target: ScreenTarget) {
        updateSettings(markDirty = false) { it.copy(activeScreen = target) }
        refreshDepthStatusForActiveScreen(clearPreview = false)
    }

    fun selectCategory(category: EditorCategory) {
        _uiState.update { state ->
            if (state.selectedCategory == category) {
                state.copy(panelExpanded = !state.panelExpanded)
            } else {
                state.copy(selectedCategory = category, panelExpanded = true)
            }
        }
    }

    fun setPanelExpanded(expanded: Boolean) {
        _uiState.update { it.copy(panelExpanded = expanded) }
    }

    fun triggerTransitionPreview() {
        _uiState.update { it.copy(previewTransitionCounter = it.previewTransitionCounter + 1) }
    }

    // --- Match Lock Screen ---
    fun setMatchLockScreen(enabled: Boolean) {
        updateSettings { state ->
            state.copy(
                matchLockScreen = enabled,
                homeScreen = if (enabled) {
                    state.lockScreen.copy(effects = state.homeScreen.effects)
                } else {
                    state.homeScreen
                },
            )
        }
    }

    fun copyLockToHome() {
        updateSettings { state ->
            state.copy(homeScreen = state.lockScreen)
        }
        emitMessage("Copied lock screen style to home screen")
    }

    // --- Wallpaper (never resets typography settings!) ---
    fun selectWallpaperPreset(preset: WallpaperPreset) {
        updateActiveScreenConfig { current ->
            current.copy(
                preset = preset,
                solidBaseColor = preset.baseColorHex,
                solidSecondaryColor = preset.secondaryColorHex,
            )
        }
        val isLight = preset.isLightBackdrop
        updateSettings { state ->
            if (state.typography.autoContrastClock) {
                state.copy(
                    typography = state.typography.copy(
                        clockColorHex = if (isLight) 0xFF1F2730 else 0xFFF4F6FA,
                    ),
                )
            } else {
                state
            }
        }
        refreshDepthStatusForActiveScreen(clearPreview = true)
    }

    fun updateImageScale(scale: Float) {
        updateActiveScreenConfig { it.copy(imageScale = scale.coerceIn(1.0f, 1.4f)) }
    }

    fun importWallpaperPhoto(uri: Uri) {
        viewModelScope.launch {
            val savedPath = withContext(Dispatchers.IO) {
                copyUriToInternalFile(
                    uri = uri,
                    dirName = "wallpapers",
                    fileName = "custom_wallpaper_${System.currentTimeMillis()}.img",
                )
            }
            if (savedPath == null) {
                emitMessage("Could not import selected photo")
                return@launch
            }
            updateActiveScreenConfig { current ->
                current.copy(
                    preset = WallpaperPreset.CUSTOM,
                    customImagePath = savedPath,
                    imageScale = 1.0f,
                )
            }
            refreshDepthStatusForActiveScreen(clearPreview = true)
            emitMessage("Photo loaded")
        }
    }

    // --- AI Depth Map (optional downloadable Depth Anything V2 Small via ONNX Runtime) ---
    // BUG-03: Depth Effect is exclusive to the Lock Screen.
    fun updateDepthConfig(transform: (DepthConfig) -> DepthConfig) {
        updateSettings { state ->
            val updatedLock = state.lockScreen.copy(depth = transform(state.lockScreen.depth))
            state.copy(
                lockScreen = updatedLock,
                homeScreen = if (state.matchLockScreen) {
                    updatedLock.copy(effects = state.homeScreen.effects)
                } else {
                    state.homeScreen
                },
            )
        }
    }

    fun setShowDepthMapPreview(show: Boolean) {
        _uiState.update { state ->
            state.copy(
                depthUiState = state.depthUiState.copy(
                    showDepthMapPreview = show && state.depthUiState.hasDepthMapForActiveScreen,
                ),
            )
        }
    }

    fun downloadDepthModel() {
        if (downloadJob?.isActive == true) return
        val spec = findDepthModelSpec(_uiState.value.settings.configFor(_uiState.value.settings.activeScreen).depth.selectedModelId)
        downloadJob = viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    depthUiState = state.depthUiState.copy(
                        selectedModel = spec,
                        isDownloadingModel = true,
                        downloadFraction = 0f,
                        downloadedBytes = 0L,
                        totalDownloadBytes = -1L,
                        lastError = null,
                    ),
                )
            }
            val result = depthModelManager.downloadModel(spec) { progress ->
                when (progress) {
                    is ModelDownloadProgress.Downloading -> {
                        _uiState.update { state ->
                            state.copy(
                                depthUiState = state.depthUiState.copy(
                                    isDownloadingModel = true,
                                    downloadFraction = progress.fraction,
                                    downloadedBytes = progress.downloadedBytes,
                                    totalDownloadBytes = progress.totalBytes,
                                ),
                            )
                        }
                    }
                    is ModelDownloadProgress.Completed -> {
                        val sizeMb = progress.modelFile.length() / (1024f * 1024f)
                        _uiState.update { state ->
                            state.copy(
                                depthUiState = state.depthUiState.copy(
                                    isDownloadingModel = false,
                                    isModelDownloaded = true,
                                    downloadedModelSizeMb = sizeMb,
                                    downloadFraction = 1f,
                                    lastError = null,
                                ),
                            )
                        }
                    }
                    is ModelDownloadProgress.Failed -> {
                        _uiState.update { state ->
                            state.copy(
                                depthUiState = state.depthUiState.copy(
                                    isDownloadingModel = false,
                                    downloadFraction = -1f,
                                    lastError = progress.message,
                                ),
                            )
                        }
                    }
                }
            }
            if (result is ModelDownloadProgress.Completed) {
                emitMessage("${spec.displayName} ready for offline use")
            } else if (result is ModelDownloadProgress.Failed) {
                emitMessage(result.message)
            }
        }
    }

    fun cancelDepthModelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        _uiState.update { state ->
            state.copy(
                depthUiState = state.depthUiState.copy(
                    isDownloadingModel = false,
                    downloadFraction = -1f,
                ),
            )
        }
        emitMessage("Model download cancelled")
    }

    fun deleteDepthModel() {
        val spec = _uiState.value.depthUiState.selectedModel
        depthModelManager.deleteModel(spec)
        _uiState.update { state ->
            state.copy(
                depthUiState = state.depthUiState.copy(
                    isModelDownloaded = false,
                    downloadedModelSizeMb = 0f,
                    lastError = null,
                ),
            )
        }
        emitMessage("Removed downloaded AI model")
    }

    fun generateDepthMap() {
        if (generationJob?.isActive == true) return
        val snapshot = _uiState.value.settings
        val activeConfig = snapshot.configFor(snapshot.activeScreen)
        if (activeConfig.preset == WallpaperPreset.SOLID) {
            emitMessage("Choose a wallpaper photo first")
            return
        }
        val spec = findDepthModelSpec(activeConfig.depth.selectedModelId)
        if (!depthModelManager.isModelDownloaded(spec)) {
            emitMessage("Download the depth model first")
            return
        }

        generationJob = viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    depthUiState = state.depthUiState.copy(
                        isGeneratingDepth = true,
                        generationStage = "Decoding wallpaper…",
                        lastError = null,
                    ),
                )
            }
            try {
                val modelFile = depthModelManager.getModelFile(spec)
                val sourceBmp = withContext(Dispatchers.IO) {
                    decodeWallpaperForInference(activeConfig)
                } ?: throw IllegalStateException("Could not decode selected wallpaper")

                val estimator = DepthEstimatorFactory.create(spec)
                val depthBitmap = try {
                    estimator.estimateDepth(sourceBmp, modelFile) { stage ->
                        _uiState.update { state ->
                            state.copy(
                                depthUiState = state.depthUiState.copy(generationStage = stage),
                            )
                        }
                    }
                } finally {
                    if (!sourceBmp.isRecycled) sourceBmp.recycle()
                }

                val savedFile = withContext(Dispatchers.IO) {
                    depthMapStore.saveDepthMap(activeConfig, depthBitmap)
                } ?: throw IllegalStateException("Failed to save depth map to storage")

                val thumb = withContext(Dispatchers.Default) {
                    val thumbH = 128
                    val thumbW = ((depthBitmap.width.toFloat() / depthBitmap.height.toFloat()) * thumbH)
                        .toInt()
                        .coerceIn(48, 128)
                    Bitmap.createScaledBitmap(depthBitmap, thumbW, thumbH, true)
                }
                if (!depthBitmap.isRecycled) depthBitmap.recycle()

                // Enable depth effect on the active screen cleanly now that a real map exists
                updateActiveScreenConfig { cfg ->
                    cfg.copy(depth = cfg.depth.copy(enabled = true))
                }
                _uiState.update { state ->
                    state.copy(
                        depthUiState = state.depthUiState.copy(
                            isGeneratingDepth = false,
                            generationStage = "",
                            hasDepthMapForActiveScreen = savedFile.exists(),
                            depthPreviewThumbnail = thumb,
                            depthRevision = state.depthUiState.depthRevision + 1,
                            lastError = null,
                        ),
                    )
                }
                emitMessage("Depth map generated and cached")
            } catch (e: kotlinx.coroutines.CancellationException) {
                _uiState.update { state ->
                    state.copy(depthUiState = state.depthUiState.copy(isGeneratingDepth = false, generationStage = ""))
                }
                throw e
            } catch (e: Exception) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "Depth map generation failed"
                _uiState.update { state ->
                    state.copy(
                        depthUiState = state.depthUiState.copy(
                            isGeneratingDepth = false,
                            generationStage = "",
                            lastError = msg,
                        ),
                    )
                }
                emitMessage(msg)
            }
        }
    }

    fun removeDepthMap() {
        val activeConfig = _uiState.value.settings.configFor(_uiState.value.settings.activeScreen)
        depthMapStore.deleteDepthMap(activeConfig)
        _uiState.update { state ->
            state.copy(
                depthUiState = state.depthUiState.copy(
                    hasDepthMapForActiveScreen = false,
                    depthPreviewThumbnail = null,
                    showDepthMapPreview = false,
                    depthRevision = state.depthUiState.depthRevision + 1,
                ),
            )
        }
        emitMessage("Depth map removed")
    }

    private fun refreshDepthStatusForActiveScreen(clearPreview: Boolean) {
        viewModelScope.launch {
            val state = _uiState.value
            val config = state.settings.configFor(state.settings.activeScreen)
            val nextRevision = state.depthUiState.depthRevision
            val refreshed = withContext(Dispatchers.IO) {
                buildDepthUiState(config, nextRevision)
            }
            _uiState.update { current ->
                current.copy(
                    depthUiState = current.depthUiState.copy(
                        selectedModel = refreshed.selectedModel,
                        isModelDownloaded = refreshed.isModelDownloaded,
                        downloadedModelSizeMb = refreshed.downloadedModelSizeMb,
                        hasDepthMapForActiveScreen = refreshed.hasDepthMapForActiveScreen,
                        depthPreviewThumbnail = refreshed.depthPreviewThumbnail,
                        showDepthMapPreview = if (clearPreview || !refreshed.hasDepthMapForActiveScreen) {
                            false
                        } else {
                            current.depthUiState.showDepthMapPreview
                        },
                    ),
                )
            }
        }
    }

    private fun buildDepthUiState(config: WallpaperScreenConfig, revision: Int): DepthUiState {
        val spec = findDepthModelSpec(config.depth.selectedModelId)
        val downloaded = depthModelManager.isModelDownloaded(spec)
        val sizeMb = depthModelManager.getDownloadedSizeBytes(spec) / (1024f * 1024f)
        val hasMap = depthMapStore.hasDepthMap(config)
        val thumb = if (hasMap) {
            depthMapStore.loadDepthMapBitmap(config)?.let { full ->
                val thumbH = 128
                val thumbW = ((full.width.toFloat() / full.height.toFloat()) * thumbH).toInt().coerceIn(48, 128)
                val scaled = Bitmap.createScaledBitmap(full, thumbW, thumbH, true)
                if (scaled !== full) full.recycle()
                scaled
            }
        } else {
            null
        }
        return DepthUiState(
            selectedModel = spec,
            isModelDownloaded = downloaded,
            downloadedModelSizeMb = sizeMb,
            hasDepthMapForActiveScreen = hasMap,
            depthPreviewThumbnail = thumb,
            depthRevision = revision,
        )
    }

    private fun decodeWallpaperForInference(config: WallpaperScreenConfig): Bitmap? {
        when {
            config.preset == WallpaperPreset.CUSTOM && !config.customImagePath.isNullOrBlank() -> {
                return ImageOrientation.decodeSampledFileWithExif(
                    path = config.customImagePath,
                    reqW = 1080,
                    reqH = 1080,
                    config = Bitmap.Config.ARGB_8888,
                )
            }
            config.preset.drawableRes != null -> {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeResource(getApplication<Application>().resources, config.preset.drawableRes, opts)
                var sample = 1
                while ((opts.outHeight / sample) > 1080 && (opts.outWidth / sample) > 1080) {
                    sample *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                return BitmapFactory.decodeResource(getApplication<Application>().resources, config.preset.drawableRes, decodeOpts)
            }
            else -> return null
        }
    }

    // --- Effects (IMP-02: strictly independent per screen, even when matchLockScreen == true) ---
    fun selectEffect(effect: WallpaperEffectType) {
        updateActiveScreenEffects { current ->
            current.withSelectedEffect(effect)
        }
    }

    fun updateEffectIntensity(intensity: Float) {
        updateActiveScreenEffects { current ->
            current.withEffectIntensity(current.activeEffect, intensity)
        }
    }

    fun updateBlurRadius(radius: Float) {
        val clamped = radius.coerceIn(0f, EffectsConfig.MAX_BLUR_RADIUS)
        updateActiveScreenEffects { current ->
            if (current.activeEffect == WallpaperEffectType.BLUR) {
                current.withEffectIntensity(
                    WallpaperEffectType.BLUR,
                    clamped / EffectsConfig.MAX_BLUR_RADIUS,
                )
            } else {
                current.copy(blurRadius = clamped)
            }
        }
    }

    fun updateEffects(transform: (EffectsConfig) -> EffectsConfig) {
        updateActiveScreenEffects(transform)
    }

    fun resetEffects() {
        updateActiveScreenEffects {
            EffectsConfig(
                activeEffect = WallpaperEffectType.NONE,
                effectIntensity = 0f,
                blurRadius = 0f,
                brightness = 1.0f,
                contrast = 1.0f,
                vignette = 0f,
                dimAmount = 0.08f,
                filmGrain = 0f,
            )
        }
    }

    // --- System Colours ---
    fun setUseSystemDynamicColor(enabled: Boolean) {
        updateSettings { it.copy(useSystemDynamicColor = enabled) }
    }

    fun applyPalettePreset(preset: SystemPalettePreset) {
        updateSettings { state ->
            val updateBg: (WallpaperScreenConfig) -> WallpaperScreenConfig = { cfg ->
                if (cfg.preset == WallpaperPreset.SOLID) {
                    cfg.copy(
                        solidBaseColor = preset.backdropBase,
                        solidSecondaryColor = preset.backdropSecondary,
                    )
                } else {
                    cfg
                }
            }
            state.copy(
                activePaletteId = preset.id,
                lockScreen = updateBg(state.lockScreen),
                homeScreen = updateBg(state.homeScreen),
                typography = state.typography.copy(clockColorHex = preset.clockColor),
            )
        }
    }

    fun setClockColor(hex: Long) {
        updateSettings { state ->
            state.copy(
                typography = state.typography.copy(
                    clockColorHex = hex,
                    autoContrastClock = false,
                ),
            )
        }
    }

    fun setAutoContrastClock(enabled: Boolean) {
        updateSettings { state ->
            state.copy(typography = state.typography.copy(autoContrastClock = enabled))
        }
    }

    // --- Per-screen independent clock controls (Lock Screen vs Home Screen) ---
    fun updateFontSize(sizeSp: Float) {
        updateActiveClock { clock ->
            clock.copy(fontSizeSp = sizeSp.coerceIn(44f, 160f))
        }
    }

    fun updatePosition(x: Float, y: Float) {
        updateActiveClock { clock ->
            clock.copy(
                positionX = x.coerceIn(0f, 1f),
                positionY = y.coerceIn(0.06f, 0.78f),
            )
        }
    }

    fun alignClockHorizontal(xFraction: Float) {
        updateActiveClock { clock ->
            clock.copy(positionX = xFraction.coerceIn(0f, 1f))
        }
    }

    /**
     * Maps the bottom-right curved handle drag gesture directly to real OpenType
     * variation axes (`HGHT` for vertical stretch, `fontSizeSp` for horizontal size).
     * Operates strictly on the active screen (Lock or Home).
     */
    fun onClockHandleDragged(dxFraction: Float, dyFraction: Float) {
        val metadata = _uiState.value.fontMetadata
        updateActiveClock { clock ->
            val updatedSize = (clock.fontSizeSp + dxFraction * 180f).coerceIn(44f, 160f)
            val updatedAxes = LinkedHashMap(clock.axisValues)

            val hghtAxis = metadata?.axes?.firstOrNull { it.tag.equals("HGHT", ignoreCase = true) }
            if (hghtAxis != null) {
                val currentH = updatedAxes[hghtAxis.tag] ?: hghtAxis.defaultValue
                val nextH = (currentH + dyFraction * (hghtAxis.maxValue - hghtAxis.minValue) * 2.1f)
                    .coerceIn(hghtAxis.minValue, hghtAxis.maxValue)
                updatedAxes[hghtAxis.tag] = nextH
            }

            clock.copy(
                fontSizeSp = updatedSize,
                axisValues = updatedAxes,
            )
        }
    }

    fun applyAxisPreset(weight: Float, height: Float) {
        val metadata = _uiState.value.fontMetadata ?: return
        updateActiveClock { clock ->
            val updated = LinkedHashMap(clock.axisValues)
            metadata.axes.forEach { spec ->
                when {
                    spec.tag.equals("wght", ignoreCase = true) -> {
                        updated[spec.tag] = weight.coerceIn(spec.minValue, spec.maxValue)
                    }
                    spec.tag.equals("HGHT", ignoreCase = true) -> {
                        updated[spec.tag] = height.coerceIn(spec.minValue, spec.maxValue)
                    }
                }
            }
            clock.copy(axisValues = updated)
        }
    }

    fun updateFontAxis(tag: String, value: Float) {
        updateActiveClock { clock ->
            val updatedAxes = LinkedHashMap(clock.axisValues)
            updatedAxes[tag] = value
            clock.copy(axisValues = updatedAxes)
        }
    }

    fun resetFontAxes() {
        val metadata = _uiState.value.fontMetadata ?: return
        val defaults = typographyEngine.getDefaultAxisMap(metadata)
        updateActiveClock { clock ->
            clock.copy(axisValues = defaults)
        }
    }

    fun updateLetterSpacing(em: Float) {
        updateActiveClock { clock ->
            clock.copy(letterSpacingEm = em.coerceIn(-0.10f, 0.16f))
        }
    }

    fun updateLineHeight(factor: Float) {
        updateActiveClock { clock ->
            clock.copy(lineHeightFactor = factor.coerceIn(0.72f, 1.12f))
        }
    }

    fun updateClockLayout(layout: ClockLayout) {
        updateActiveClock { clock ->
            clock.copy(layout = layout)
        }
    }

    // --- Shared Typography Style ---
    fun setShowDate(show: Boolean) {
        updateSettings { state ->
            state.copy(typography = state.typography.copy(showDate = show))
        }
    }

    fun setShowSeconds(show: Boolean) {
        updateSettings { state ->
            state.copy(typography = state.typography.copy(showSeconds = show))
        }
    }

    fun setTimeFormat(mode: TimeFormatMode) {
        updateSettings { state ->
            state.copy(typography = state.typography.copy(timeFormat = mode))
        }
    }

    fun setClockBackdropBlurEnabled(enabled: Boolean) {
        updateSettings { state ->
            state.copy(typography = state.typography.copy(clockBackdropBlurEnabled = enabled))
        }
    }

    fun updateClockBackdropBlurIntensity(intensity: Float) {
        updateSettings { state ->
            state.copy(
                typography = state.typography.copy(
                    clockBackdropBlurIntensity = intensity.coerceIn(2f, 28f),
                ),
            )
        }
    }

    fun updateClockGlassOpacity(opacity: Float) {
        updateSettings { state ->
            state.copy(
                typography = state.typography.copy(
                    clockGlassOpacity = opacity.coerceIn(0.15f, 0.95f),
                ),
            )
        }
    }

    fun setClockEdgeLightEnabled(enabled: Boolean) {
        updateSettings { state ->
            state.copy(typography = state.typography.copy(clockEdgeLightEnabled = enabled))
        }
    }

    fun updateClockEdgeLightIntensity(intensity: Float) {
        updateSettings { state ->
            state.copy(
                typography = state.typography.copy(
                    clockEdgeLightIntensity = intensity.coerceIn(0f, 1f),
                ),
            )
        }
    }

    fun setOnePlusRedEnabled(enabled: Boolean) {
        updateSettings { state ->
            state.copy(typography = state.typography.copy(onePlusRedEnabled = enabled))
        }
    }

    fun importFontFile(uri: Uri) {
        viewModelScope.launch {
            val fileName = queryDisplayName(uri) ?: "custom_clock_font.ttf"
            val ext = fileName.substringAfterLast('.', "ttf").lowercase()
            if (ext !in listOf("ttf", "otf", "ttc")) {
                emitMessage("Please choose a .ttf or .otf font file")
                return@launch
            }
            val savedPath = withContext(Dispatchers.IO) {
                copyUriToInternalFile(
                    uri = uri,
                    dirName = "fonts",
                    fileName = "imported_${System.currentTimeMillis()}.$ext",
                )
            }
            if (savedPath == null) {
                emitMessage("Could not read font file")
                return@launch
            }

            val metadata = withContext(Dispatchers.IO) {
                typographyEngine.ensureFontLoaded(
                    importedFontPath = savedPath,
                    importedFontFileName = fileName,
                )
            }
            val defaultAxes = typographyEngine.getDefaultAxisMap(metadata)
            _uiState.update { state ->
                val updatedSettings = state.settings.copy(
                    typography = state.settings.typography.copy(
                        importedFontPath = savedPath,
                        importedFontFileName = fileName,
                        lockClock = state.settings.typography.lockClock.copy(axisValues = defaultAxes),
                        homeClock = state.settings.typography.homeClock.copy(axisValues = defaultAxes),
                    ),
                )
                state.copy(
                    settings = updatedSettings,
                    fontMetadata = metadata,
                    isDirty = true,
                )
            }
            val axisSummary = if (metadata.isVariable) {
                metadata.axes.joinToString(", ") { it.tag }
            } else {
                "static"
            }
            emitMessage("Loaded ${metadata.familyName} ($axisSummary)")
        }
    }

    fun resetToBundledFont() {
        viewModelScope.launch {
            val metadata = withContext(Dispatchers.IO) {
                typographyEngine.ensureFontLoaded(importedFontPath = null, importedFontFileName = null)
            }
            val defaultAxes = typographyEngine.getDefaultAxisMap(metadata)
            val homeAxes = defaultAxes.mapValues { (tag, v) ->
                if (tag.equals("HGHT", ignoreCase = true)) (v * 0.35f).coerceAtLeast(1f) else v
            }
            _uiState.update { state ->
                val updatedSettings = state.settings.copy(
                    typography = state.settings.typography.copy(
                        importedFontPath = null,
                        importedFontFileName = null,
                        lockClock = state.settings.typography.lockClock.copy(axisValues = defaultAxes),
                        homeClock = state.settings.typography.homeClock.copy(axisValues = homeAxes),
                    ),
                )
                state.copy(
                    settings = updatedSettings,
                    fontMetadata = metadata,
                    isDirty = true,
                )
            }
            emitMessage("Using ${metadata.familyName}")
        }
    }

    // --- Top Bar Actions ---
    fun onCancelPressed() {
        if (_uiState.value.isDirty) {
            _uiState.update { it.copy(showDiscardDialog = true) }
        } else {
            emitMessage("No unsaved changes")
        }
    }

    fun dismissDiscardDialog() {
        _uiState.update { it.copy(showDiscardDialog = false) }
    }

    fun confirmDiscard() {
        viewModelScope.launch {
            val saved = _uiState.value.savedSettings
            val metadata = withContext(Dispatchers.IO) {
                typographyEngine.ensureFontLoaded(
                    importedFontPath = saved.typography.importedFontPath,
                    importedFontFileName = saved.typography.importedFontFileName,
                )
            }
            _uiState.update {
                it.copy(
                    settings = saved.copy(activeScreen = it.settings.activeScreen),
                    fontMetadata = metadata,
                    isDirty = false,
                    showDiscardDialog = false,
                )
            }
            emitMessage("Reverted changes")
        }
    }

    /**
     * BUG-06: Single-step Apply.
     * Always persists all settings to DataStore first (never depends on opening the picker),
     * then checks whether FluxClock is already the active live wallpaper.
     */
    fun onApplyPressed() {
        viewModelScope.launch {
            val snapshot = _uiState.value.settings
            repository.saveSettings(snapshot)
            _uiState.update {
                it.copy(
                    savedSettings = snapshot,
                    isDirty = false,
                )
            }
            if (isLiveWallpaperApplied()) {
                emitMessage(getApplication<Application>().getString(R.string.applied_updated_toast))
            } else {
                _events.emit(EditorUiEvent.OpenSystemWallpaperPicker)
            }
        }
    }

    private fun isLiveWallpaperApplied(): Boolean = try {
        val app = getApplication<Application>()
        val info = WallpaperManager.getInstance(app).wallpaperInfo
        info != null &&
            info.packageName == app.packageName &&
            info.serviceName == DynamicClockWallpaperService::class.java.name
    } catch (_: Exception) {
        false
    }

    private fun updateActiveClock(transform: (com.example.model.ClockScreenTransform) -> com.example.model.ClockScreenTransform) {
        updateSettings { state ->
            state.copy(
                typography = state.typography.updateClockFor(state.activeScreen, transform),
            )
        }
    }

    private fun updateActiveScreenEffects(transform: (EffectsConfig) -> EffectsConfig) {
        updateSettings { state ->
            if (state.activeScreen == ScreenTarget.LOCK_SCREEN) {
                state.copy(lockScreen = state.lockScreen.copy(effects = transform(state.lockScreen.effects)))
            } else {
                state.copy(homeScreen = state.homeScreen.copy(effects = transform(state.homeScreen.effects)))
            }
        }
    }

    private fun updateActiveScreenConfig(transform: (WallpaperScreenConfig) -> WallpaperScreenConfig) {
        updateSettings { state ->
            when {
                state.activeScreen == ScreenTarget.LOCK_SCREEN || state.matchLockScreen -> {
                    val updated = transform(state.lockScreen)
                    state.copy(
                        lockScreen = updated,
                        homeScreen = if (state.matchLockScreen) {
                            updated.copy(effects = state.homeScreen.effects)
                        } else {
                            state.homeScreen
                        },
                    )
                }
                else -> state.copy(homeScreen = transform(state.homeScreen))
            }
        }
    }

    private fun updateSettings(
        markDirty: Boolean = true,
        transform: (WallpaperSettingsState) -> WallpaperSettingsState,
    ) {
        _uiState.update { current ->
            val updated = transform(current.settings)
            current.copy(
                settings = updated,
                isDirty = if (markDirty) true else current.isDirty,
            )
        }
    }

    private fun emitMessage(text: String) {
        viewModelScope.launch { _events.emit(EditorUiEvent.ShowMessage(text)) }
    }

    private fun copyUriToInternalFile(uri: Uri, dirName: String, fileName: String): String? {
        return try {
            val app = getApplication<Application>()
            val resolver = app.contentResolver
            try {
                resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
                // Photo Picker URIs may not support persistable grants; we copy internally anyway.
            }
            val dir = File(app.filesDir, dirName).apply { mkdirs() }
            val dest = File(dir, fileName)
            resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dest).use { output ->
                    input.copyTo(output)
                }
            } ?: return null
            if (dest.length() > 0L) dest.absolutePath else null
        } catch (_: Exception) {
            null
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            val resolver = getApplication<Application>().contentResolver
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    override fun onCleared() {
        downloadJob?.cancel()
        generationJob?.cancel()
        super.onCleared()
    }
}
