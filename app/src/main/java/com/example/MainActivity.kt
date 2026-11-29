package com.example

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.GatewayViewModel
import com.example.ui.RelayGateApp
import com.example.ui.display.DisplayCapabilities
import com.example.ui.display.DisplayRefreshRateManager
import com.example.ui.display.LocalDisplayCapabilities
import com.example.ui.theme.RelayGateTheme

class MainActivity : ComponentActivity() {

    private val viewModel: GatewayViewModel by viewModels()

    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val themeConfig by viewModel.appThemeConfig.collectAsStateWithLifecycle()
            val windowSizeClass = calculateWindowSizeClass(this)
            val latestRefreshRateMode by rememberUpdatedState(themeConfig.refreshRateMode)
            var displayCapabilities by remember {
                mutableStateOf(DisplayRefreshRateManager.inspectCapabilities(this, this))
            }

            LaunchedEffect(themeConfig.refreshRateMode) {
                displayCapabilities = DisplayRefreshRateManager.applyToActivity(
                    activity = this@MainActivity,
                    preference = themeConfig.refreshRateMode
                )
            }

            DisposableEffect(this) {
                val displayManager = getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
                val handler = Handler(Looper.getMainLooper())
                val listener = object : DisplayManager.DisplayListener {
                    override fun onDisplayAdded(displayId: Int) = Unit
                    override fun onDisplayRemoved(displayId: Int) = Unit
                    override fun onDisplayChanged(displayId: Int) {
                        val currentDisplayId = DisplayRefreshRateManager.resolveDisplay(
                            context = this@MainActivity,
                            activity = this@MainActivity
                        )?.displayId
                        if (currentDisplayId == null || currentDisplayId == displayId) {
                            displayCapabilities = DisplayRefreshRateManager.applyToActivity(
                                activity = this@MainActivity,
                                preference = latestRefreshRateMode
                            )
                        }
                    }
                }
                displayManager?.registerDisplayListener(listener, handler)
                onDispose {
                    displayManager?.unregisterDisplayListener(listener)
                }
            }

            CompositionLocalProvider(LocalDisplayCapabilities provides displayCapabilities) {
                RelayGateTheme(
                    themeMode = themeConfig.themeMode,
                    materialYouEnabled = themeConfig.materialYouEnabled,
                    amoledDarkWhenSystem = themeConfig.amoledDarkWhenSystem
                ) {
                    RelayGateApp(
                        viewModel = viewModel,
                        windowSizeClass = windowSizeClass
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshNetworkState()
    }
}
