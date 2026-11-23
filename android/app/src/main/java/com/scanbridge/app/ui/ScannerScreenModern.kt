package com.scanbridge.app.ui

import android.view.MotionEvent
import android.view.ViewGroup
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.scanbridge.app.R
import com.scanbridge.app.core.ConnectionState
import com.scanbridge.app.core.ScannerMode
import com.scanbridge.app.scanner.BarcodeAnalyzer
import java.util.concurrent.Executors

/**
 * Apple-Grade Industrial Scanner HUD (Modern Redesign).
 * Designed following Apple Human Interface Guidelines and Emil Kowalski's animation physics:
 * - Edge-to-edge camera canvas with ultra-restrained framing reticle
 * - Dynamic Island status capsule with live connection indicator
 * - Physical-feeling camera shutter trigger with pointer-down spring depression
 * - Lens dial zoom selector and horizontal mode carousel
 * - Apple QR Code capsule for instant result review & 1-tap copy
 */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ScannerScreenModern(
    viewModel: ScannerViewModel,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val clipboardManager = LocalClipboardManager.current

    val cameraExecutor = remember { Executors.newSingleThreadExecutor() }
    val isScanningActive = uiState.isTriggerHeld || uiState.isHandsFreeLocked || uiState.isPairingMode

    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val screenWidthPx = with(density) { configuration.screenWidthDp.dp.toPx() }
    val screenHeightPx = with(density) { configuration.screenHeightDp.dp.toPx() }
    var actualScreenWidthPx by remember { mutableFloatStateOf(screenWidthPx) }
    var actualScreenHeightPx by remember { mutableFloatStateOf(screenHeightPx) }

    var isCopiedToastVisible by remember { mutableStateOf(false) }

    // Laser scanning animation with smooth sinusoidal sweep
    val infiniteTransition = rememberInfiniteTransition(label = "apple_laser")
    val laserOffset by infiniteTransition.animateFloat(
        initialValue = 0.08f,
        targetValue = 0.92f,
        animationSpec = infiniteRepeatable(
            animation = tween(1300, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "laser_sweep"
    )

    // Shutter button touch depression animation (instant feedback on pointer-down)
    val triggerScale by animateFloatAsState(
        targetValue = if (uiState.isTriggerHeld) 0.92f else 1.0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "trigger_spring"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(AppleOledBlack)
            .onGloballyPositioned { rootCoords ->
                if (rootCoords.size.width > 0 && rootCoords.size.height > 0) {
                    actualScreenWidthPx = rootCoords.size.width.toFloat()
                    actualScreenHeightPx = rootCoords.size.height.toFloat()
                }
            }
    ) {
        // 1. Edge-to-Edge Camera Preview
        AndroidView(
            factory = { ctx ->
                val previewView = PreviewView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                }

                val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                cameraProviderFuture.addListener({
                    val cameraProvider = cameraProviderFuture.get()
                    val targetRes = android.util.Size(1920, 1080)

                    val preview = Preview.Builder()
                        .setTargetResolution(targetRes)
                        .build()
                        .also {
                            it.setSurfaceProvider(previewView.surfaceProvider)
                        }

                    val imageAnalysis = ImageAnalysis.Builder()
                        .setTargetResolution(targetRes)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()

                    val analyzer = BarcodeAnalyzer(
                        duplicateWindowMs = uiState.settings.duplicateWindowMs,
                        onBarcodeDetected = { result ->
                            viewModel.onBarcodeDetected(result)
                        }
                    )
                    imageAnalysis.setAnalyzer(cameraExecutor, analyzer)
                    viewModel.registerAnalyzer(analyzer)

                    val cameraSelector = if (uiState.settings.isBackCamera) {
                        CameraSelector.DEFAULT_BACK_CAMERA
                    } else {
                        CameraSelector.DEFAULT_FRONT_CAMERA
                    }

                    try {
                        cameraProvider.unbindAll()
                        val camera = cameraProvider.bindToLifecycle(
                            lifecycleOwner,
                            cameraSelector,
                            preview,
                            imageAnalysis
                        )
                        viewModel.setCamera(camera)
                    } catch (ignored: Exception) { }
                }, ContextCompat.getMainExecutor(ctx))

                previewView
            },
            modifier = Modifier.fillMaxSize()
        )

        // Viewfinder vertical offset
        val viewfinderBottomPadding by animateDpAsState(
            targetValue = if (uiState.scannerMode == ScannerMode.OCR) 60.dp else 130.dp,
            animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
            label = "viewfinder_offset"
        )

        // 2. Precision Optics Reticle with Apple-Style Corner Brackets
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = viewfinderBottomPadding),
            contentAlignment = Alignment.Center
        ) {
            // Gentle ambient vignette mask (subtle darkness outside active target)
            Canvas(modifier = Modifier.fillMaxSize()) {
                val boxWPx = with(density) { uiState.viewfinderWidthDp.dp.toPx() }
                val boxHPx = with(density) { uiState.viewfinderHeightDp.dp.toPx() }
                val left = (size.width - boxWPx) / 2f
                val top = (size.height - boxHPx) / 2f
                val right = left + boxWPx
                val bottom = top + boxHPx
                val maskColor = Color.Black.copy(alpha = 0.38f)

                drawRect(maskColor, Offset(0f, 0f), Size(size.width, top))
                drawRect(maskColor, Offset(0f, bottom), Size(size.width, size.height - bottom))
                drawRect(maskColor, Offset(0f, top), Size(left, boxHPx))
                drawRect(maskColor, Offset(right, top), Size(size.width - right, boxHPx))
            }

            val reticleColor = when {
                uiState.isPairingMode -> AppleSystemCyan
                uiState.scannerMode == ScannerMode.OCR -> if (uiState.isOcrProcessing) AppleCameraOrange else AppleSystemCyan
                isScanningActive -> AppleCameraYellow
                else -> Color.White.copy(alpha = 0.70f)
            }

            // Viewfinder Target Frame
            Box(
                modifier = Modifier
                    .size(width = uiState.viewfinderWidthDp.dp, height = uiState.viewfinderHeightDp.dp)
                    .onGloballyPositioned { coordinates ->
                        val pos = coordinates.positionInRoot()
                        val size = coordinates.size
                        viewModel.updateViewfinderScreenBounds(
                            screenWidth = actualScreenWidthPx,
                            screenHeight = actualScreenHeightPx,
                            boxLeft = pos.x,
                            boxTop = pos.y,
                            boxRight = pos.x + size.width,
                            boxBottom = pos.y + size.height
                        )
                    }
            ) {
                // Precision Reticle Canvas: Crisp 2.5dp Corner Brackets + Center Tick
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val bracketLen = 24.dp.toPx().coerceAtMost(minOf(w, h) / 3.5f)
                    val strokeW = 2.5.dp.toPx()
                    val cornerRadius = 14.dp.toPx()

                    // Faint hairline perimeter
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.14f),
                        size = size,
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(cornerRadius, cornerRadius),
                        style = Stroke(width = 1.dp.toPx())
                    )

                    val stroke = Stroke(width = strokeW, cap = StrokeCap.Round)

                    // Top-Left Corner
                    val pathTL = Path().apply {
                        moveTo(0f, bracketLen)
                        lineTo(0f, cornerRadius)
                        quadraticTo(0f, 0f, cornerRadius, 0f)
                        lineTo(bracketLen, 0f)
                    }
                    drawPath(pathTL, reticleColor, style = stroke)

                    // Top-Right Corner
                    val pathTR = Path().apply {
                        moveTo(w - bracketLen, 0f)
                        lineTo(w - cornerRadius, 0f)
                        quadraticTo(w, 0f, w, cornerRadius)
                        lineTo(w, bracketLen)
                    }
                    drawPath(pathTR, reticleColor, style = stroke)

                    // Bottom-Left Corner
                    val pathBL = Path().apply {
                        moveTo(0f, h - bracketLen)
                        lineTo(0f, h - cornerRadius)
                        quadraticTo(0f, h, cornerRadius, h)
                        lineTo(bracketLen, h)
                    }
                    drawPath(pathBL, reticleColor, style = stroke)

                    // Bottom-Right Corner
                    val pathBR = Path().apply {
                        moveTo(w - bracketLen, h)
                        lineTo(w - cornerRadius, h)
                        quadraticTo(w, h, w - cornerRadius, h)
                        lineTo(w - bracketLen, h)
                    }
                    drawPath(pathBR, reticleColor, style = stroke)

                    // Subtle Center Autofocus Crosshair
                    val crossLen = 5.dp.toPx()
                    val midX = w / 2f
                    val midY = h / 2f
                    drawLine(reticleColor.copy(alpha = 0.35f), Offset(midX - crossLen, midY), Offset(midX + crossLen, midY), 1.2f)
                    drawLine(reticleColor.copy(alpha = 0.35f), Offset(midX, midY - crossLen), Offset(midX, midY + crossLen), 1.2f)

                    // Active Laser Scanning Beam
                    if (isScanningActive && uiState.scannerMode == ScannerMode.BARCODE) {
                        val laserY = h * laserOffset
                        val laserBrush = Brush.horizontalGradient(
                            colors = listOf(
                                Color.Transparent,
                                reticleColor.copy(alpha = 0.85f),
                                Color.White,
                                reticleColor.copy(alpha = 0.85f),
                                Color.Transparent
                            )
                        )
                        drawLine(
                            brush = laserBrush,
                            start = Offset(6f, laserY),
                            end = Offset(w - 6f, laserY),
                            strokeWidth = 2.dp.toPx()
                        )
                    }
                }

                // Drag Resize Handle at Bottom-Right
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = 6.dp, y = 6.dp)
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.65f))
                        .border(1.5.dp, reticleColor, CircleShape)
                        .pointerInput(density) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                val deltaX = dragAmount.x / density.density
                                val deltaY = dragAmount.y / density.density
                                viewModel.adjustViewfinderSize(deltaX, deltaY)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.OpenInFull,
                        contentDescription = "Resize Viewfinder",
                        tint = Color.White,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }

            // Quick Preset Chips (Floating Under Viewfinder)
            Row(
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset(y = ((uiState.viewfinderHeightDp / 2f) + 24).dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.Black.copy(alpha = 0.68f))
                    .border(1.dp, AppleGlassBorder, RoundedCornerShape(18.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val is1D = (uiState.viewfinderWidthDp == 320f && uiState.viewfinderHeightDp == 130f)
                Text(
                    text = "1D Wide",
                    fontSize = 11.sp,
                    fontWeight = if (is1D) FontWeight.Bold else FontWeight.Medium,
                    color = if (is1D) AppleCameraYellow else AppleLabelSecondary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { viewModel.setViewfinderDimensions(320f, 130f) }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )

                Text("•", color = AppleLabelTertiary, fontSize = 10.sp)

                val isSquare = (uiState.viewfinderWidthDp == 260f && uiState.viewfinderHeightDp == 260f)
                Text(
                    text = "Square QR",
                    fontSize = 11.sp,
                    fontWeight = if (isSquare) FontWeight.Bold else FontWeight.Medium,
                    color = if (isSquare) AppleCameraYellow else AppleLabelSecondary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { viewModel.resetViewfinderSize() }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )

                if (uiState.isCustomViewfinderSize) {
                    Text("•", color = AppleLabelTertiary, fontSize = 10.sp)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(AppleCameraYellow.copy(alpha = 0.18f))
                            .clickable { viewModel.resetViewfinderSize() }
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Reset Box",
                            tint = AppleCameraYellow,
                            modifier = Modifier.size(11.dp)
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(
                            text = "Reset",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppleCameraYellow
                        )
                    }
                }
            }
        }

        // 3. Floating Apple Dynamic Island (Top Status Bar)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 6.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color.Black.copy(alpha = 0.72f))
                    .border(1.dp, AppleGlassBorder, RoundedCornerShape(22.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Left Brand Pill with Pulse Connection Indicator
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        painter = painterResource(id = R.drawable.scanbridge_logo),
                        contentDescription = "Logo",
                        modifier = Modifier
                            .size(26.dp)
                            .clip(RoundedCornerShape(6.dp))
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "ScanBridge",
                                fontWeight = FontWeight.Bold,
                                color = AppleLabelPrimary,
                                fontSize = 14.sp,
                                letterSpacing = (-0.3).sp
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            // Live Status Beacon Dot
                            val isConnected = uiState.connectionState == ConnectionState.CONNECTED
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .background(if (isConnected) AppleSystemGreen else AppleSystemRed, CircleShape)
                            )
                        }
                        Text(
                            text = uiState.pairedPc?.name ?: "No PC Connected",
                            color = AppleLabelSecondary,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Right Utility Capsule
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Flashlight
                    IconButton(
                        onClick = { viewModel.toggleTorch() },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = if (uiState.isTorchOn) Icons.Default.FlashOn else Icons.Default.FlashOff,
                            contentDescription = "Flashlight",
                            tint = if (uiState.isTorchOn) AppleCameraYellow else AppleLabelSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(4.dp))

                    // Settings Button
                    IconButton(
                        onClick = { viewModel.openSettings(true) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "Settings",
                            tint = AppleLabelSecondary,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            }

            // Discovered PCs Floating Banner (if disconnected and PC beacon detected)
            val discoveredList = uiState.discoveredPcs
            if (discoveredList.isNotEmpty() && uiState.connectionState != ConnectionState.CONNECTED) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF1C1C1E))
                        .border(1.dp, AppleGlassBorder, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = "🖥️ ${discoveredList.first().name}",
                            color = AppleLabelPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "${discoveredList.first().ip}:${discoveredList.first().port}",
                            color = AppleLabelSecondary,
                            fontSize = 10.sp
                        )
                    }
                    Button(
                        onClick = { viewModel.connectToPc(discoveredList.first()) },
                        colors = ButtonDefaults.buttonColors(containerColor = AppleCameraOrange),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                        modifier = Modifier.height(26.dp)
                    ) {
                        Text("CONNECT", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
            }
        }

        // 4 & 5. Bottom Controls & Scanned Result Capsule
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
        ) {
            // 4. Apple QR / Barcode Result Capsule (Floats Above Shutter)
            AnimatedVisibility(
                visible = uiState.lastBarcode.isNotEmpty(),
                enter = fadeIn() + slideInVertically(initialOffsetY = { 60 }),
                exit = fadeOut() + slideOutVertically(targetOffsetY = { 60 })
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0xFF1C1C1E).copy(alpha = 0.95f))
                            .border(1.dp, AppleGlassBorder, RoundedCornerShape(16.dp))
                            .clickable { viewModel.dismissLastBarcode() }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Format Badge
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (uiState.lastFormat == "OCR") AppleSystemCyan.copy(alpha = 0.20f) else AppleCameraYellow.copy(alpha = 0.20f))
                                .padding(horizontal = 6.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = uiState.lastFormat,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (uiState.lastFormat == "OCR") AppleSystemCyan else AppleCameraYellow,
                                letterSpacing = 0.4.sp
                            )
                        }

                        Spacer(modifier = Modifier.width(10.dp))

                        // Decoded Content
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = uiState.lastBarcode,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = FontFamily.Monospace,
                                color = AppleLabelPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Spacer(modifier = Modifier.width(8.dp))

                        // Copy Action Button
                        IconButton(
                            onClick = {
                                clipboardManager.setText(AnnotatedString(uiState.lastBarcode))
                                isCopiedToastVisible = true
                            },
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(
                                imageVector = if (isCopiedToastVisible) Icons.Default.Check else Icons.Default.ContentCopy,
                                contentDescription = "Copy",
                                tint = if (isCopiedToastVisible) AppleSystemGreen else AppleLabelSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }

                        // Total Scans Badge
                        Text(
                            text = "#${uiState.scanCount}",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppleSystemGreen,
                            modifier = Modifier.padding(start = 4.dp)
                        )
                    }
                }
            }

            // 5. Apple Camera Bottom Deck (Dark Gradient with Physical Shutter)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.75f),
                                Color.Black.copy(alpha = 0.95f),
                                Color.Black
                            )
                        )
                    )
                    .navigationBarsPadding()
                    .padding(bottom = 12.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Layer A: Circular Lens Dial (Zoom Selector)
                    if (uiState.scannerMode == ScannerMode.BARCODE) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(bottom = 10.dp)
                        ) {
                            // AUTO Zoom Chip
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (uiState.isAutoZoomEnabled) AppleCameraYellow else Color.Black.copy(alpha = 0.55f))
                                    .border(1.dp, if (uiState.isAutoZoomEnabled) AppleCameraYellow else AppleGlassBorder, CircleShape)
                                    .clickable { viewModel.toggleAutoZoom() }
                                    .padding(horizontal = 9.dp, vertical = 4.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "AUTO",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (uiState.isAutoZoomEnabled) Color.Black else AppleLabelSecondary
                                )
                            }

                            // Lens Steps (.5, 1x, 1.5x, 2x, 3x)
                            listOf(1.0f to "1x", 1.5f to "1.5x", 2.0f to "2x", 3.0f to "3x").forEach { (ratio, label) ->
                                val isSelected = !uiState.isAutoZoomEnabled && uiState.zoomRatio == ratio
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(if (isSelected) AppleCameraYellow else Color.Black.copy(alpha = 0.55f))
                                        .border(1.dp, if (isSelected) AppleCameraYellow else AppleGlassBorder, CircleShape)
                                        .clickable { viewModel.setManualZoom(ratio) }
                                        .padding(2.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isSelected) Color.Black else AppleLabelSecondary
                                    )
                                }
                            }
                        }
                    }

                    // Layer B: Apple Camera Mode Carousel (Horizontal Text Row)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(28.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(bottom = 14.dp)
                    ) {
                        val isBarcode = uiState.scannerMode == ScannerMode.BARCODE
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.clickable { viewModel.setScannerMode(ScannerMode.BARCODE) }
                        ) {
                            Text(
                                text = "BARCODE",
                                fontSize = 12.sp,
                                fontWeight = if (isBarcode) FontWeight.Bold else FontWeight.Medium,
                                color = if (isBarcode) AppleCameraYellow else AppleLabelSecondary,
                                letterSpacing = 1.2.sp
                            )
                            if (isBarcode) {
                                Spacer(modifier = Modifier.height(3.dp))
                                Box(modifier = Modifier.size(4.dp).background(AppleCameraYellow, CircleShape))
                            }
                        }

                        val isOcr = uiState.scannerMode == ScannerMode.OCR
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.clickable { viewModel.setScannerMode(ScannerMode.OCR) }
                        ) {
                            Text(
                                text = "TEXT OCR",
                                fontSize = 12.sp,
                                fontWeight = if (isOcr) FontWeight.Bold else FontWeight.Medium,
                                color = if (isOcr) AppleSystemCyan else AppleLabelSecondary,
                                letterSpacing = 1.2.sp
                            )
                            if (isOcr) {
                                Spacer(modifier = Modifier.height(3.dp))
                                Box(modifier = Modifier.size(4.dp).background(AppleSystemCyan, CircleShape))
                            }
                        }
                    }

                    // Layer C: Physical Shutter / Trigger Deck
                    if (uiState.scannerMode == ScannerMode.BARCODE) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 28.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            // Left Auxiliary: Hands-Free Continuous Lock
                            Box(
                                modifier = Modifier
                                    .size(52.dp)
                                    .clip(CircleShape)
                                    .background(if (uiState.isHandsFreeLocked) AppleSystemGreen else Color(0xFF1C1C1E))
                                    .border(1.5.dp, if (uiState.isHandsFreeLocked) AppleSystemGreen else AppleGlassBorder, CircleShape)
                                    .clickable { viewModel.toggleHandsFreeLock() },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (uiState.isHandsFreeLocked) Icons.Default.Lock else Icons.Default.LockOpen,
                                    contentDescription = "Hands-Free Lock",
                                    tint = if (uiState.isHandsFreeLocked) Color.White else AppleLabelSecondary,
                                    modifier = Modifier.size(22.dp)
                                )
                            }

                            // Center: The Iconic Apple Shutter Trigger
                            Box(
                                modifier = Modifier
                                    .size(82.dp)
                                    .scale(triggerScale)
                                    .clip(CircleShape)
                                    .background(Color.Transparent)
                                    .border(3.5.dp, Color.White, CircleShape)
                                    .padding(4.5.dp)
                                    .pointerInteropFilter { motionEvent ->
                                        when (motionEvent.action) {
                                            MotionEvent.ACTION_DOWN -> {
                                                viewModel.setTriggerHeld(true)
                                                true
                                            }
                                            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                                viewModel.setTriggerHeld(false)
                                                true
                                            }
                                            else -> false
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(CircleShape)
                                        .background(
                                            when {
                                                uiState.isHandsFreeLocked -> AppleSystemGreen
                                                uiState.isTriggerHeld -> AppleCameraYellow
                                                else -> AppleCameraOrange
                                            }
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = when {
                                            uiState.isHandsFreeLocked -> Icons.Default.Check
                                            uiState.isTriggerHeld -> Icons.Default.Sensors
                                            else -> Icons.Default.TouchApp
                                        },
                                        contentDescription = "Trigger",
                                        tint = Color.White,
                                        modifier = Modifier.size(30.dp)
                                    )
                                }
                            }

                            // Right Auxiliary: Scan History Button with Badge
                            Box(
                                modifier = Modifier
                                    .size(52.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF1C1C1E))
                                    .border(1.5.dp, AppleGlassBorder, CircleShape)
                                    .clickable { viewModel.openHistory(true) },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.History,
                                    contentDescription = "History",
                                    tint = AppleLabelSecondary,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    } else {
                        // OCR Mode Shutter (Physical Camera Shutter)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 28.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            // Left: Flip Camera
                            Box(
                                modifier = Modifier
                                    .size(52.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF1C1C1E))
                                    .border(1.5.dp, AppleGlassBorder, CircleShape)
                                    .clickable { viewModel.switchCamera() },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.FlipCameraAndroid,
                                    contentDescription = "Flip",
                                    tint = AppleLabelSecondary,
                                    modifier = Modifier.size(22.dp)
                                )
                            }

                            // Center: Apple Solid White Camera Shutter
                            Box(
                                modifier = Modifier
                                    .size(82.dp)
                                    .scale(if (uiState.isOcrProcessing) 0.94f else 1.0f)
                                    .clip(CircleShape)
                                    .background(Color.Transparent)
                                    .border(3.5.dp, Color.White, CircleShape)
                                    .padding(4.5.dp)
                                    .clickable(enabled = !uiState.isOcrProcessing) {
                                        viewModel.triggerOcrCapture()
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(CircleShape)
                                        .background(if (uiState.isOcrProcessing) Color(0xFF636366) else Color.White),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (uiState.isOcrProcessing) {
                                        CircularProgressIndicator(
                                            color = Color.White,
                                            modifier = Modifier.size(26.dp),
                                            strokeWidth = 3.dp
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Default.CameraAlt,
                                            contentDescription = "Shutter",
                                            tint = Color.Black,
                                            modifier = Modifier.size(28.dp)
                                        )
                                    }
                                }
                            }

                            // Right: QR Pair
                            Box(
                                modifier = Modifier
                                    .size(52.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF1C1C1E))
                                    .border(1.5.dp, AppleGlassBorder, CircleShape)
                                    .clickable { viewModel.openPairingMode(!uiState.isPairingMode) },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.QrCodeScanner,
                                    contentDescription = "QR Pair",
                                    tint = if (uiState.isPairingMode) AppleCameraYellow else AppleLabelSecondary,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // 6. Shared History Bottom Sheet
        if (uiState.isHistoryOpen) {
            HistorySheet(
                scans = uiState.historyScans,
                onClose = { viewModel.openHistory(false) },
                onClear = { viewModel.clearHistory() },
                onDelete = { id -> viewModel.deleteScan(id) },
                onSearch = { query -> viewModel.loadHistory(query) }
            )
        }

        // 7. Shared Settings Dialog
        if (uiState.isSettingsOpen) {
            SettingsDialog(
                uiState = uiState,
                onClose = { viewModel.openSettings(false) },
                onToggleBeep = { viewModel.toggleBeep() },
                onToggleVibration = { viewModel.toggleVibration() },
                onToggleAutoZoom = { viewModel.toggleAutoZoom() },
                onResetViewfinder = { viewModel.resetViewfinderSize() },
                onUpdateDeviceName = { viewModel.setCustomDeviceName(it) },
                onCheckUpdates = { viewModel.checkUpdatesManual() },
                onReconnect = { viewModel.reconnect() },
                onClearPairing = { viewModel.clearSavedPairing() }
            )
        }

        // 8. Shared In-App Update Dialog
        if (uiState.isUpdateDialogVisible) {
            UpdateDialog(
                status = uiState.updateStatus,
                onDownload = { url -> viewModel.startUpdateDownload(url) },
                onInstall = { apkFile -> viewModel.appUpdater.triggerApkInstall(apkFile) },
                onDismiss = { viewModel.dismissUpdateDialog() }
            )
        }
    }
}
