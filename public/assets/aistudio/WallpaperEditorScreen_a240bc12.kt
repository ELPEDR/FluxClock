package com.example.ui

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Splitscreen
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.model.EditorCategory
import com.example.model.ScreenTarget
import com.example.model.WallpaperScreenConfig
import com.example.wallpaper.DynamicClockWallpaperService

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WallpaperEditorScreen(
    viewModel: WallpaperEditorViewModel,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var showAboutDialog by remember { mutableStateOf(false) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            viewModel.importWallpaperPhoto(uri)
        }
    }

    val fontPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.importFontFile(uri)
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is EditorUiEvent.ShowMessage -> snackbarHostState.showSnackbar(event.message)
                EditorUiEvent.OpenApplySheet -> viewModel.onApplyPressed()
                EditorUiEvent.OpenSystemWallpaperPicker -> {
                    val liveIntent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                        putExtra(
                            WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                            ComponentName(context, DynamicClockWallpaperService::class.java),
                        )
                    }
                    try {
                        context.startActivity(liveIntent)
                    } catch (_: Exception) {
                        val chooserIntent = Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)
                        try {
                            context.startActivity(chooserIntent)
                        } catch (_: Exception) {
                            snackbarHostState.showSnackbar(
                                "Live wallpaper picker is unavailable on this device. Settings saved.",
                            )
                        }
                    }
                }
            }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { innerPadding ->
        if (!uiState.isLoaded) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(strokeWidth = 2.5.dp)
            }
            return@Scaffold
        }

        val activeConfig = uiState.settings.configFor(uiState.settings.activeScreen)

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            val isExpanded = maxWidth >= 600.dp

            if (isExpanded) {
                Column(modifier = Modifier.fillMaxSize()) {
                    EditorTopBar(
                        activeScreen = uiState.settings.activeScreen,
                        onCancel = viewModel::onCancelPressed,
                        onAbout = { showAboutDialog = true },
                        onSelectScreen = viewModel::selectScreen,
                        onApply = viewModel::onApplyPressed,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 24.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        WallpaperPreview(
                            state = uiState.settings,
                            fontMetadata = uiState.fontMetadata,
                            typographyEngine = viewModel.typographyEngine,
                            previewTransitionCounter = uiState.previewTransitionCounter,
                            showSelectionFrame = true,
                            showDepthPreview = uiState.depthUiState.showDepthMapPreview,
                            depthRevision = uiState.depthUiState.depthRevision,
                            onSelectScreen = viewModel::selectScreen,
                            onClockDragged = { dx, dy ->
                                val active = uiState.settings.typography.clockFor(uiState.settings.activeScreen)
                                viewModel.updatePosition(active.positionX + dx, active.positionY + dy)
                            },
                            onClockHandleDragged = viewModel::onClockHandleDragged,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .padding(vertical = 8.dp),
                        )
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        ) {
                            Column(modifier = Modifier.fillMaxSize()) {
                                Box(modifier = Modifier.weight(1f)) {
                                    EditorCategoryContent(
                                        uiState = uiState,
                                        viewModel = viewModel,
                                        onLaunchPhotoPicker = {
                                            photoPickerLauncher.launch(
                                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                            )
                                        },
                                        onLaunchFontPicker = {
                                            fontPickerLauncher.launch(
                                                arrayOf("font/*", "application/x-font-ttf", "application/octet-stream"),
                                            )
                                        },
                                    )
                                }
                                CategoryCarouselBar(
                                    selectedCategory = uiState.selectedCategory,
                                    activeWallpaper = activeConfig,
                                    lockWallpaper = uiState.settings.lockScreen,
                                    onSelectCategory = viewModel::selectCategory,
                                )
                            }
                        }
                    }
                }
            } else {
                // Handheld ColorOS 17 vertical composition with peeking side cards
                Column(modifier = Modifier.fillMaxSize()) {
                    EditorTopBar(
                        activeScreen = uiState.settings.activeScreen,
                        onCancel = viewModel::onCancelPressed,
                        onAbout = { showAboutDialog = true },
                        onSelectScreen = viewModel::selectScreen,
                        onApply = viewModel::onApplyPressed,
                    )

                    WallpaperPreview(
                        state = uiState.settings,
                        fontMetadata = uiState.fontMetadata,
                        typographyEngine = viewModel.typographyEngine,
                        previewTransitionCounter = uiState.previewTransitionCounter,
                        showSelectionFrame = true,
                        showDepthPreview = uiState.depthUiState.showDepthMapPreview,
                        depthRevision = uiState.depthUiState.depthRevision,
                        onSelectScreen = viewModel::selectScreen,
                        onClockDragged = { dx, dy ->
                            val active = uiState.settings.typography.clockFor(uiState.settings.activeScreen)
                            viewModel.updatePosition(active.positionX + dx, active.positionY + dy)
                        },
                        onClockHandleDragged = viewModel::onClockHandleDragged,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                    )

                    // Collapsible contextual panel + ColorOS 17 circular bottom carousel
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding(),
                    ) {
                        AnimatedVisibility(
                            visible = uiState.panelExpanded,
                            enter = expandVertically(tween(220)) + fadeIn(tween(180)),
                            exit = shrinkVertically(tween(180)) + fadeOut(tween(120)),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                tonalElevation = 1.dp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp),
                            ) {
                                Column {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.Center,
                                    ) {
                                        IconButton(
                                            onClick = { viewModel.setPanelExpanded(false) },
                                            modifier = Modifier.testTag("toggle_panel_button"),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                                contentDescription = "Collapse controls",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 244.dp),
                                    ) {
                                        EditorCategoryContent(
                                            uiState = uiState,
                                            viewModel = viewModel,
                                            onLaunchPhotoPicker = {
                                                photoPickerLauncher.launch(
                                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                                )
                                            },
                                            onLaunchFontPicker = {
                                                fontPickerLauncher.launch(
                                                    arrayOf("font/*", "application/x-font-ttf", "application/octet-stream"),
                                                )
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        if (!uiState.panelExpanded) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                IconButton(
                                    onClick = { viewModel.setPanelExpanded(true) },
                                    modifier = Modifier.testTag("expand_panel_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.KeyboardArrowUp,
                                        contentDescription = "Expand controls",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }

                        CategoryCarouselBar(
                            selectedCategory = uiState.selectedCategory,
                            activeWallpaper = activeConfig,
                            lockWallpaper = uiState.settings.lockScreen,
                            onSelectCategory = viewModel::selectCategory,
                        )
                    }
                }
            }
        }
    }

    if (uiState.showDiscardDialog) {
        AlertDialog(
            onDismissRequest = viewModel::dismissDiscardDialog,
            title = { Text(stringResource(R.string.discard_dialog_title)) },
            text = { Text(stringResource(R.string.discard_dialog_message)) },
            confirmButton = {
                TextButton(
                    onClick = viewModel::confirmDiscard,
                    modifier = Modifier.testTag("confirm_discard_button"),
                ) {
                    Text(stringResource(R.string.action_discard))
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissDiscardDialog) {
                    Text(stringResource(R.string.action_keep_editing))
                }
            },
        )
    }

    if (uiState.showApplySheet) {
        ModalBottomSheet(
            onDismissRequest = viewModel::dismissApplySheet,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.apply_sheet_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.apply_sheet_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.apply_oem_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Button(
                    onClick = viewModel::saveAndOpenSystemPicker,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("apply_open_picker_button"),
                ) {
                    Text(stringResource(R.string.apply_open_system))
                }
                FilledTonalButton(
                    onClick = viewModel::saveSettingsOnly,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("apply_save_only_button"),
                ) {
                    Text(stringResource(R.string.apply_save_only))
                }
            }
        }
    }

    if (showAboutDialog) {
        AboutDialog(
            onDismiss = { showAboutDialog = false },
            onOpenUrl = { url ->
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                } catch (_: Exception) {
                    // Ignore if no browser is installed
                }
            },
        )
    }
}


@Composable
private fun EditorTopBar(
    activeScreen: ScreenTarget,
    onCancel: () -> Unit,
    onAbout: () -> Unit,
    onSelectScreen: (ScreenTarget) -> Unit,
    onApply: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // ColorOS 17 translucent Cancel pill
            Surface(
                onClick = onCancel,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.85f),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("cancel_button"),
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.action_cancel),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                }
            }

            // About button pill
            Surface(
                onClick = onAbout,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.85f),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("about_button"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = stringResource(R.string.action_about),
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.action_about),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                }
            }
        }

        // ColorOS 17 iconic dual-screen segmented pill (Lock / Home)
        ScreenTargetSegmentedControl(
            activeScreen = activeScreen,
            onSelect = onSelectScreen,
        )

        // ColorOS 17 bold accent Apply pill
        Button(
            onClick = onApply,
            shape = CircleShape,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp),
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("apply_button"),
        ) {
            Text(
                text = stringResource(R.string.action_apply),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun AboutDialog(
    onDismiss: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Outlined.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp),
            )
        },
        title = {
            Text(
                text = stringResource(R.string.about_title),
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(R.string.about_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource(R.string.about_created_by),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(2.dp))
                FilledTonalButton(
                    onClick = { onOpenUrl("https://github.com/ELPEDR/FluxClock") },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Code,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.about_github_label),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FilledTonalButton(
                    onClick = { onOpenUrl("https://www.tiktok.com/@s20fhype") },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.about_tiktok_label),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        },
    )
}

@Composable
private fun ScreenTargetSegmentedControl(
    activeScreen: ScreenTarget,
    onSelect: (ScreenTarget) -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier.padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ScreenTarget.entries.forEach { target ->
                val selected = activeScreen == target
                val bgColor by animateColorAsState(
                    targetValue = if (selected) {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    } else {
                        Color.Transparent
                    },
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "segBg",
                )
                val fgColor by animateColorAsState(
                    targetValue = if (selected) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "segFg",
                )
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(CircleShape)
                        .background(bgColor)
                        .clickable { onSelect(target) }
                        .padding(horizontal = 16.dp, vertical = 7.dp)
                        .testTag("segment_${target.name.lowercase()}"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (target == ScreenTarget.LOCK_SCREEN) {
                            Icons.Rounded.Smartphone
                        } else {
                            Icons.Rounded.Splitscreen
                        },
                        contentDescription = stringResource(target.labelRes),
                        tint = fgColor,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun EditorCategoryContent(
    uiState: EditorUiState,
    viewModel: WallpaperEditorViewModel,
    onLaunchPhotoPicker: () -> Unit,
    onLaunchFontPicker: () -> Unit,
) {
    val activeConfig = uiState.settings.configFor(uiState.settings.activeScreen)
    AnimatedContent(
        targetState = uiState.selectedCategory,
        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
        label = "editorPanelContent",
    ) { category ->
        when (category) {
            EditorCategory.MATCH -> MatchLockScreenPanel(
                state = uiState.settings,
                onToggleMatch = viewModel::setMatchLockScreen,
                onCopyNow = viewModel::copyLockToHome,
            )
            EditorCategory.WALLPAPER -> WallpaperPickerPanel(
                screenConfig = activeConfig,
                onSelectPreset = viewModel::selectWallpaperPreset,
                onImportPhoto = onLaunchPhotoPicker,
                onUpdateScale = viewModel::updateImageScale,
                onUpdateDim = { dim -> viewModel.updateEffects { it.copy(dimAmount = dim) } },
            )
            EditorCategory.DEPTH -> DepthPanel(
                preset = activeConfig.preset,
                depthConfig = activeConfig.depth,
                depthUiState = uiState.depthUiState,
                onDownloadModel = viewModel::downloadDepthModel,
                onCancelDownload = viewModel::cancelDepthModelDownload,
                onDeleteModel = viewModel::deleteDepthModel,
                onGenerateDepthMap = viewModel::generateDepthMap,
                onRemoveDepthMap = viewModel::removeDepthMap,
                onTogglePreviewMap = viewModel::setShowDepthMapPreview,
                onUpdateDepthConfig = viewModel::updateDepthConfig,
            )
            EditorCategory.EFFECTS -> EffectsPanel(
                effects = activeConfig.effects,
                onUpdateEffects = viewModel::updateEffects,
                onResetEffects = viewModel::resetEffects,
            )
            EditorCategory.COLOURS -> SystemColoursPanel(
                state = uiState.settings,
                onToggleSystemDynamic = viewModel::setUseSystemDynamicColor,
                onSelectPalette = viewModel::applyPalettePreset,
                onSelectClockColor = viewModel::setClockColor,
                onToggleAutoContrast = viewModel::setAutoContrastClock,
            )
            EditorCategory.TYPOGRAPHY -> TypographyPanel(
                state = uiState.settings,
                fontMetadata = uiState.fontMetadata,
                onImportFont = onLaunchFontPicker,
                onResetFont = viewModel::resetToBundledFont,
                onUpdateAxis = viewModel::updateFontAxis,
                onResetAxes = viewModel::resetFontAxes,
                onApplyAxisPreset = viewModel::applyAxisPreset,
                onUpdateSize = viewModel::updateFontSize,
                onUpdateLetterSpacing = viewModel::updateLetterSpacing,
                onUpdateLineHeight = viewModel::updateLineHeight,
                onUpdatePosition = viewModel::updatePosition,
                onAlignHorizontal = viewModel::alignClockHorizontal,
                onUpdateLayout = viewModel::updateClockLayout,
                onToggleDate = viewModel::setShowDate,
                onToggleSeconds = viewModel::setShowSeconds,
                onToggleClockBackdropBlur = viewModel::setClockBackdropBlurEnabled,
                onUpdateClockBackdropBlurIntensity = viewModel::updateClockBackdropBlurIntensity,
                onUpdateClockGlassOpacity = viewModel::updateClockGlassOpacity,
                onToggleClockEdgeLight = viewModel::setClockEdgeLightEnabled,
                onUpdateClockEdgeLightIntensity = viewModel::updateClockEdgeLightIntensity,
                onToggleOnePlusRed = viewModel::setOnePlusRedEnabled,
                onPreviewTransition = viewModel::triggerTransitionPreview,
            )
        }
    }
}

@Composable
private fun CategoryCarouselBar(
    selectedCategory: EditorCategory,
    activeWallpaper: WallpaperScreenConfig,
    lockWallpaper: WallpaperScreenConfig,
    onSelectCategory: (EditorCategory) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        EditorCategory.entries.forEach { category ->
            val selected = category == selectedCategory
            CircularCarouselItem(
                category = category,
                selected = selected,
                wallpaperConfig = when (category) {
                    EditorCategory.MATCH -> lockWallpaper
                    EditorCategory.WALLPAPER -> activeWallpaper
                    else -> null
                },
                onClick = { onSelectCategory(category) },
            )
        }
    }
}

@Composable
private fun CircularCarouselItem(
    category: EditorCategory,
    selected: Boolean,
    wallpaperConfig: WallpaperScreenConfig?,
    onClick: () -> Unit,
) {
    val ringColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onSurface else Color.Transparent,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "carouselRing",
    )

    Column(
        modifier = Modifier
            .width(68.dp)
            .clickable(onClick = onClick)
            .testTag("category_${category.name.lowercase()}"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .border(2.dp, ringColor, CircleShape)
                .padding(3.dp),
            contentAlignment = Alignment.Center,
        ) {
            when {
                wallpaperConfig != null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (wallpaperConfig.preset.drawableRes != null || !wallpaperConfig.customImagePath.isNullOrBlank()) {
                            SampledWallpaperImage(
                                drawableRes = wallpaperConfig.preset.drawableRes,
                                filePath = if (wallpaperConfig.preset.drawableRes == null) wallpaperConfig.customImagePath else null,
                                contentDescription = stringResource(category.labelRes),
                                maxDimPx = 128,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.linearGradient(
                                            listOf(
                                                Color(wallpaperConfig.solidBaseColor),
                                                Color(wallpaperConfig.solidSecondaryColor),
                                            ),
                                        ),
                                    ),
                            )
                        }
                        if (category == EditorCategory.WALLPAPER) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = 0.25f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    }
                }
                else -> {
                    val icon = when (category) {
                        EditorCategory.DEPTH -> if (selected) Icons.Rounded.Layers else Icons.Outlined.Layers
                        EditorCategory.EFFECTS -> Icons.Rounded.Contrast
                        EditorCategory.COLOURS -> if (selected) Icons.Rounded.Palette else Icons.Outlined.Palette
                        else -> if (selected) Icons.Rounded.TextFields else Icons.Outlined.TextFields
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = stringResource(category.labelRes),
                            tint = if (selected) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(23.dp),
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = stringResource(category.labelRes),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
