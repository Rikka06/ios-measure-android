package com.measure.ios

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.measure.ios.ar.HybridMeasureController
import com.measure.ios.audio.TactileAudioEngine
import com.measure.ios.level.LevelSensorEngine
import com.measure.ios.ui.components.LiquidGlassCircleButton
import com.measure.ios.ui.components.LiquidGlassSegmentedPill
import com.measure.ios.ui.components.MeasureTab
import com.measure.ios.ui.screens.LevelScreen
import com.measure.ios.ui.screens.MeasureScreen
import com.measure.ios.ui.theme.IOSMeasureTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            IOSMeasureTheme {
                MeasureApp()
            }
        }
    }
}

@Composable
private fun MeasureApp() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    // Re-check camera permission on resume (e.g., if granted via system Settings)
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasCameraPermission = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.CAMERA
                ) == PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val audioEngine = remember { TactileAudioEngine(context) }
    val hybridController = remember { HybridMeasureController(context, audioEngine) }
    val levelEngine = remember {
        LevelSensorEngine(context, onZeroLocked = { audioEngine.playLevelLock() })
    }

    DisposableEffect(Unit) {
        onDispose {
            hybridController.onDestroy()
            levelEngine.stop()
        }
    }

    var selectedTab by remember { mutableStateOf(MeasureTab.MEASURE) }
    val navPad = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        Crossfade(
            targetState = selectedTab,
            animationSpec = tween(220),
            label = "tabCrossfade"
        ) { tab ->
            when (tab) {
                MeasureTab.MEASURE -> {
                    if (hasCameraPermission) {
                        MeasureScreen(
                            controller = hybridController,
                            audioEngine = audioEngine
                        )
                    } else {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black)
                        ) {
                            LiquidGlassCircleButton(
                                onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                                size = 68.dp
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CameraAlt,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(30.dp)
                                )
                            }
                        }
                    }
                }

                MeasureTab.LEVEL -> {
                    LevelScreen(sensorEngine = levelEngine)
                }
            }
        }

        // Bottom Liquid Glass Segmented Pill (测距仪 | 水平仪)
        LiquidGlassSegmentedPill(
            selectedTab = selectedTab,
            onSelectTab = { newTab ->
                if (newTab != selectedTab) {
                    audioEngine.playSnapDetent(false)
                    selectedTab = newTab
                }
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = navPad + 14.dp)
        )
    }
}
