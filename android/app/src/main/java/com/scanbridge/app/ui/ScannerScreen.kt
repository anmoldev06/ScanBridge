package com.scanbridge.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Main Scanner Screen.
 * Runs the Apple-grade fluid camera scanner HUD with edge-to-edge camera canvas,
 * dynamic island status capsule, physical shutter physics, and iOS grouped settings.
 */
@Composable
fun ScannerScreen(
    viewModel: ScannerViewModel,
    modifier: Modifier = Modifier
) {
    ScannerScreenModern(
        viewModel = viewModel,
        modifier = modifier
    )
}
