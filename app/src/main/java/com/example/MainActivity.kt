package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.WallpaperEditorScreen
import com.example.ui.WallpaperEditorViewModel
import com.example.ui.theme.FluxClockTheme

class MainActivity : ComponentActivity() {

    private val viewModel: WallpaperEditorViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            FluxClockTheme(
                dynamicColor = uiState.settings.useSystemDynamicColor,
            ) {
                WallpaperEditorScreen(viewModel = viewModel)
            }
        }
    }
}
