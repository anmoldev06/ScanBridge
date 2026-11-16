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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.scanbridge.app.core.ConnectionState
import com.scanbridge.app.scanner.BarcodeAnalyzer
import com.scanbridge.app.updater.UpdateStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

// Claude Design System Palette (from DESIGN-claude.md)
private val ClaudeCanvas = Color(0xFFFAF9F5)
private val ClaudeCoral = Color(0xFFCC785C)
private val ClaudeCoralActive = Color(0xFF9A4F38)
private val ClaudeSurfaceDark = Color(0xFF181715)
private val ClaudeSurfaceDarkElevated = Color(0xFF252320)
private val ClaudeSurfaceCard = Color(0xFFEFE9DE)
private val ClaudeInk = Color(0xFF141413)
private val ClaudeBody = Color(0xFF333331)
private val ClaudeMuted = Color(0xFF58575A)
private val ClaudeHairline = Color(0xFFE6DFD8)
private val ClaudeSuccess = Color(0xFF5DB872)

@OptIn(ExperimentalComposeUiApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ScannerScreen(
    viewModel: ScannerViewModel,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val cameraExecutor = remember { Executors.newSingleThreadExecutor() }
    val isScanningActive = uiState.isTriggerHeld || uiState.isHandsFreeLocked || uiState.isPairingMode

    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val screenWidthPx = with(density) { configuration.screenWidthDp.dp.toPx() }
    val screenHeightPx = with(density) { configuration.screenHeightDp.dp.toPx() }

    // Viewfinder laser animation when scanning is active
    val infiniteTransition = rememberInfiniteTransition(label = "laser")
    val laserOffset by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "laser_pos"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ClaudeSurfaceDark)
    ) {
        // 1. Live Camera Preview with CameraX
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

                    // Full HD 1080p resolution for high-clarity long-distance barcode decoding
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
                    } catch (e: Exception) { }
                }, ContextCompat.getMainExecutor(ctx))

                previewView
            },
            modifier = Modifier.fillMaxSize()
        )

        // 2. Viewfinder Target Frame (Adjustable Boundary with Drag Resize & Darkened Mask)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = 140.dp),
            contentAlignment = Alignment.Center
        ) {
            // Darkened Vignette Mask (darkens camera feed outside the adjustable target)
            androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
                val boxWidthPx = with(density) { uiState.viewfinderWidthDp.dp.toPx() }
                val boxHeightPx = with(density) { uiState.viewfinderHeightDp.dp.toPx() }
                val left = (size.width - boxWidthPx) / 2f
                val top = (size.height - boxHeightPx) / 2f
                val right = left + boxWidthPx
                val bottom = top + boxHeightPx
                val maskColor = Color.Black.copy(alpha = 0.52f)

                // Top mask
                drawRect(maskColor, androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Size(size.width, top))
                // Bottom mask
                drawRect(maskColor, androidx.compose.ui.geometry.Offset(0f, bottom), androidx.compose.ui.geometry.Size(size.width, size.height - bottom))
                // Left mask
                drawRect(maskColor, androidx.compose.ui.geometry.Offset(0f, top), androidx.compose.ui.geometry.Size(left, boxHeightPx))
                // Right mask
                drawRect(maskColor, androidx.compose.ui.geometry.Offset(right, top), androidx.compose.ui.geometry.Size(size.width - right, boxHeightPx))
            }

            val frameBorderColor = when {
                uiState.isPairingMode -> Color(0xFF38BDF8)
                isScanningActive -> ClaudeCoral
                else -> Color.White.copy(alpha = 0.40f)
            }

            // Adjustable Scanner Viewfinder Box
            Box(
                modifier = Modifier
                    .size(width = uiState.viewfinderWidthDp.dp, height = uiState.viewfinderHeightDp.dp)
                    .onGloballyPositioned { coordinates ->
                        val pos = coordinates.positionInRoot()
                        val size = coordinates.size
                        viewModel.updateViewfinderScreenBounds(
                            screenWidth = screenWidthPx,
                            screenHeight = screenHeightPx,
                            boxLeft = pos.x,
                            boxTop = pos.y,
                            boxRight = pos.x + size.width,
                            boxBottom = pos.y + size.height
                        )
                    }
                    .background(
                        color = if (isScanningActive) ClaudeCoral.copy(alpha = 0.04f) else Color.Transparent,
                        shape = RoundedCornerShape(18.dp)
                    )
                    .border(
                        width = 1.dp,
                        color = Color.White.copy(alpha = 0.18f),
                        shape = RoundedCornerShape(18.dp)
                    )
            ) {
                // 4 Distinct Scanner Corner Brackets
                androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
                    val strokeW = 4.dp.toPx()
                    val cornerLen = 28.dp.toPx()
                    val r = 18.dp.toPx()

                    // Top-Left Corner
                    drawLine(frameBorderColor, androidx.compose.ui.geometry.Offset(0f, cornerLen), androidx.compose.ui.geometry.Offset(0f, r), strokeW)
                    drawArc(
                        color = frameBorderColor,
                        startAngle = 180f,
                        sweepAngle = 90f,
                        useCenter = false,
                        topLeft = androidx.compose.ui.geometry.Offset(0f, 0f),
                        size = androidx.compose.ui.geometry.Size(r * 2, r * 2),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(strokeW)
                    )
                    drawLine(frameBorderColor, androidx.compose.ui.geometry.Offset(r, 0f), androidx.compose.ui.geometry.Offset(cornerLen, 0f), strokeW)

                    // Top-Right Corner
                    drawLine(frameBorderColor, androidx.compose.ui.geometry.Offset(size.width - cornerLen, 0f), androidx.compose.ui.geometry.Offset(size.width - r, 0f), strokeW)
                    drawArc(
                        color = frameBorderColor,
                        startAngle = 270f,
                        sweepAngle = 90f,
                        useCenter = false,
                        topLeft = androidx.compose.ui.geometry.Offset(size.width - r * 2, 0f),
                        size = androidx.compose.ui.geometry.Size(r * 2, r * 2),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(strokeW)
                    )
                    drawLine(frameBorderColor, androidx.compose.ui.geometry.Offset(size.width, r), androidx.compose.ui.geometry.Offset(size.width, cornerLen), strokeW)

                    // Bottom-Left Corner
                    drawLine(frameBorderColor, androidx.compose.ui.geometry.Offset(0f, size.height - cornerLen), androidx.compose.ui.geometry.Offset(0f, size.height - r), strokeW)
                    drawArc(
                        color = frameBorderColor,
                        startAngle = 90f,
                        sweepAngle = 90f,
                        useCenter = false,
                        topLeft = androidx.compose.ui.geometry.Offset(0f, size.height - r * 2),
                        size = androidx.compose.ui.geometry.Size(r * 2, r * 2),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(strokeW)
                    )
                    drawLine(frameBorderColor, androidx.compose.ui.geometry.Offset(r, size.height), androidx.compose.ui.geometry.Offset(cornerLen, size.height), strokeW)

                    // Bottom-Right Corner
                    drawLine(frameBorderColor, androidx.compose.ui.geometry.Offset(size.width - cornerLen, size.height), androidx.compose.ui.geometry.Offset(size.width - r, size.height), strokeW)
                    drawArc(
                        color = frameBorderColor,
                        startAngle = 0f,
                        sweepAngle = 90f,
                        useCenter = false,
                        topLeft = androidx.compose.ui.geometry.Offset(size.width - r * 2, size.height - r * 2),
                        size = androidx.compose.ui.geometry.Size(r * 2, r * 2),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(strokeW)
                    )
                    drawLine(frameBorderColor, androidx.compose.ui.geometry.Offset(size.width, size.height - cornerLen), androidx.compose.ui.geometry.Offset(size.width, size.height - r), strokeW)
                }

                // Red Laser Scan Line sweeping vertically inside the custom box
                if (isScanningActive && !uiState.isPairingMode) {
                    val maxLaserY = (uiState.viewfinderHeightDp - 25).coerceAtLeast(10f)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp)
                            .height(2.5.dp)
                            .align(Alignment.TopCenter)
                            .offset(y = (laserOffset * maxLaserY).dp)
                            .background(ClaudeCoral)
                    )
                }

                // Boundary Guide Text
                Text(
                    text = when {
                        uiState.isPairingMode -> "Scan Windows QR Code"
                        isScanningActive -> "Scanning inside boundary..."
                        else -> "Hold button below to scan"
                    },
                    color = if (isScanningActive) ClaudeCoral else Color.White.copy(alpha = 0.8f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 10.dp)
                        .background(ClaudeSurfaceDark.copy(alpha = 0.85f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 10.dp, vertical = 3.dp)
                )

                // Tactile Drag Handle at Bottom-Right Corner to Resize Viewfinder Freely
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = 6.dp, y = 6.dp)
                        .size(34.dp)
                        .background(ClaudeCoral, RoundedCornerShape(10.dp))
                        .border(1.5.dp, Color.White, RoundedCornerShape(10.dp))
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
                        contentDescription = "Drag to Resize Viewfinder",
                        tint = Color.White,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }

            // Quick Presets & Reset Viewfinder Pill Bar
            Row(
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset(y = ((uiState.viewfinderHeightDp / 2f) + 26).dp)
                    .background(ClaudeSurfaceDark.copy(alpha = 0.88f), RoundedCornerShape(20.dp))
                    .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(20.dp))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // 1D Barcode preset
                val is1D = (uiState.viewfinderWidthDp == 320f && uiState.viewfinderHeightDp == 130f)
                Text(
                    text = "1D Barcode",
                    fontSize = 11.sp,
                    fontWeight = if (is1D) FontWeight.Bold else FontWeight.Medium,
                    color = if (is1D) ClaudeCoral else Color.White.copy(alpha = 0.8f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { viewModel.setViewfinderDimensions(320f, 130f) }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )

                Text("•", color = Color.White.copy(alpha = 0.3f), fontSize = 10.sp)

                // Square QR preset
                val isSquare = (uiState.viewfinderWidthDp == 260f && uiState.viewfinderHeightDp == 260f)
                Text(
                    text = "Square QR",
                    fontSize = 11.sp,
                    fontWeight = if (isSquare) FontWeight.Bold else FontWeight.Medium,
                    color = if (isSquare) ClaudeCoral else Color.White.copy(alpha = 0.8f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { viewModel.resetViewfinderSize() }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )

                // Reset Button when user has customized the viewfinder
                if (uiState.isCustomViewfinderSize) {
                    Text("•", color = Color.White.copy(alpha = 0.3f), fontSize = 10.sp)

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(ClaudeCoral.copy(alpha = 0.25f))
                            .clickable { viewModel.resetViewfinderSize() }
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Reset",
                            tint = ClaudeCoral,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(
                            text = "Reset",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ClaudeCoral
                        )
                    }
                }
            }
        }

        // 3. Top Claude-Style Header Bar & Auto-Discovery Banner
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(16.dp)
        ) {
            // Main Top Bar Card (Claude Cream Palette)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ClaudeCanvas.copy(alpha = 0.96f), RoundedCornerShape(14.dp))
                    .border(1.dp, ClaudeHairline, RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Brand Title with Claude typography
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            painter = painterResource(id = com.scanbridge.app.R.drawable.scanbridge_logo),
                            contentDescription = "ScanBridge Logo",
                            modifier = Modifier
                                .size(30.dp)
                                .clip(RoundedCornerShape(6.dp))
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "ScanBridge",
                            fontWeight = FontWeight.SemiBold,
                            color = ClaudeInk,
                            fontSize = 17.sp,
                            fontFamily = FontFamily.Serif
                        )
                    }
                    Text(
                        text = uiState.pairedPc?.name ?: "No PC Connected",
                        color = ClaudeMuted,
                        fontSize = 11.sp
                    )
                }

                // Right Status Badge
                val (statusBg, statusText, statusColor) = when (uiState.connectionState) {
                    ConnectionState.CONNECTED -> Triple(ClaudeSuccess.copy(alpha = 0.15f), "CONNECTED", ClaudeSuccess)
                    ConnectionState.CONNECTING -> Triple(Color(0xFFFEF3C7), "CONNECTING", Color(0xFFD97706))
                    ConnectionState.DISCONNECTED -> Triple(Color(0xFFFEE2E2), "RECONNECT", Color(0xFFDC2626))
                    ConnectionState.ERROR -> Triple(Color(0xFFFEE2E2), "RECONNECT", Color(0xFFDC2626))
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(statusBg)
                        .clickable {
                            if (uiState.connectionState != ConnectionState.CONNECTED) {
                                viewModel.reconnect()
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .background(statusColor, CircleShape)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = statusText,
                        color = statusColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // Discovered PC Auto-Connect Banner
            val discovered = uiState.discoveredPc
            if (discovered != null && uiState.connectionState != ConnectionState.CONNECTED) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ClaudeSurfaceCard, RoundedCornerShape(12.dp))
                        .border(1.dp, ClaudeHairline, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Laptop,
                            contentDescription = "PC Found",
                            tint = ClaudeCoral,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "Found: ${discovered.name}",
                                color = ClaudeInk,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                            Text(
                                text = "${discovered.ip}:${discovered.port}",
                                color = ClaudeMuted,
                                fontSize = 11.sp
                            )
                        }
                    }

                    Button(
                        onClick = { viewModel.connectToDiscovered() },
                        colors = ButtonDefaults.buttonColors(containerColor = ClaudeCoral),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Text("CONNECT", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
            }
        }

        // 4. Last Scanned Barcode Hero Card (Dark Claude Surface)
        if (uiState.lastBarcode.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 150.dp, start = 16.dp, end = 16.dp)
                    .fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ClaudeSurfaceDark.copy(alpha = 0.95f), RoundedCornerShape(14.dp))
                        .border(1.dp, ClaudeHairline.copy(alpha = 0.2f), RoundedCornerShape(14.dp))
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "SCANNED & TYPED",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = ClaudeCoral
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = uiState.lastFormat,
                                fontSize = 9.sp,
                                color = Color.White.copy(alpha = 0.8f),
                                modifier = Modifier
                                    .background(ClaudeSurfaceDarkElevated, RoundedCornerShape(4.dp))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = uiState.lastBarcode,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            color = Color.White
                        )
                    }

                    // Scans Counter Badge
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "#${uiState.scanCount}",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = ClaudeSuccess
                        )
                        Text(
                            text = "total scans",
                            fontSize = 10.sp,
                            color = Color.White.copy(alpha = 0.5f)
                        )
                    }
                }
            }
        }

        // 5. Ergonomic Bottom Control Area: HOLD TO SCAN Trigger Button
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
            color = ClaudeCanvas,
            tonalElevation = 8.dp,
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                // Distance Zoom Selector ([ AUTO ] [ 1x ] [ 1.5x ] [ 2x ] [ 3x ])
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // AUTO Zoom Toggle Pill
                    Box(
                        modifier = Modifier
                            .padding(end = 8.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (uiState.isAutoZoomEnabled) ClaudeCoral else ClaudeSurfaceCard)
                            .clickable { viewModel.toggleAutoZoom() }
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (uiState.isAutoZoomEnabled) "⚡ AUTO" else "AUTO",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (uiState.isAutoZoomEnabled) Color.White else ClaudeInk
                        )
                    }

                    // Manual Zoom Level Pills
                    listOf(1.0f to "1x", 1.5f to "1.5x", 2.0f to "2x", 3.0f to "3x").forEach { (ratio, label) ->
                        val isSelected = !uiState.isAutoZoomEnabled && uiState.zoomRatio == ratio
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 3.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isSelected) ClaudeCoral else ClaudeSurfaceCard)
                                .clickable { viewModel.setManualZoom(ratio) }
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                fontSize = 11.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) Color.White else ClaudeInk
                            )
                        }
                    }
                }

                // Top row: Flashlight, Camera Flip, Hands-Free Lock, QR Pair, History, Settings
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { viewModel.toggleTorch() }) {
                        Icon(
                            imageVector = if (uiState.isTorchOn) Icons.Default.FlashOn else Icons.Default.FlashOff,
                            contentDescription = "Flashlight",
                            tint = if (uiState.isTorchOn) ClaudeCoral else ClaudeMuted
                        )
                    }

                    IconButton(onClick = { viewModel.switchCamera() }) {
                        Icon(
                            imageVector = Icons.Default.FlipCameraAndroid,
                            contentDescription = "Flip Camera",
                            tint = ClaudeMuted
                        )
                    }

                    // Hands-Free Lock Toggle
                    FilterChip(
                        selected = uiState.isHandsFreeLocked,
                        onClick = { viewModel.toggleHandsFreeLock() },
                        label = {
                            Text(
                                if (uiState.isHandsFreeLocked) "Lock: ON" else "Hold Mode",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        },
                        leadingIcon = {
                            Icon(
                                if (uiState.isHandsFreeLocked) Icons.Default.Lock else Icons.Default.LockOpen,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp)
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = ClaudeCoral.copy(alpha = 0.15f),
                            selectedLabelColor = ClaudeCoral,
                            selectedLeadingIconColor = ClaudeCoral
                        )
                    )

                    IconButton(onClick = { viewModel.openPairingMode(!uiState.isPairingMode) }) {
                        Icon(
                            imageVector = Icons.Default.QrCodeScanner,
                            contentDescription = "QR Pair",
                            tint = if (uiState.isPairingMode) ClaudeCoral else ClaudeMuted
                        )
                    }

                    IconButton(onClick = { viewModel.openHistory(true) }) {
                        Icon(
                            imageVector = Icons.Default.History,
                            contentDescription = "History",
                            tint = ClaudeMuted
                        )
                    }

                    IconButton(onClick = { viewModel.openSettings(true) }) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "Settings",
                            tint = ClaudeMuted
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // The Big "HOLD TO SCAN" Ergonomic Trigger Button!
                // Touch down starts scanning, touch up pauses scanning.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            when {
                                uiState.isHandsFreeLocked -> ClaudeSuccess
                                uiState.isTriggerHeld -> ClaudeCoralActive
                                else -> ClaudeCoral
                            }
                        )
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
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = when {
                                uiState.isHandsFreeLocked -> Icons.Default.CheckCircle
                                uiState.isTriggerHeld -> Icons.Default.Sensors
                                else -> Icons.Default.TouchApp
                            },
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = when {
                                uiState.isHandsFreeLocked -> "HANDS-FREE ACTIVE (SCANNING)"
                                uiState.isTriggerHeld -> "SCANNING... RELEASE TO STOP"
                                else -> "HOLD TO SCAN"
                            },
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.5.sp
                        )
                    }
                }
            }
        }

        // 6. History Bottom Sheet (Claude Warm Cream Styling)
        if (uiState.isHistoryOpen) {
            HistorySheet(
                scans = uiState.historyScans,
                onClose = { viewModel.openHistory(false) },
                onClear = { viewModel.clearHistory() },
                onDelete = { scanId -> viewModel.deleteScan(scanId) },
                onSearch = { query -> viewModel.loadHistory(query) }
            )
        }

        // 7. Settings Dialog (Claude Warm Styling)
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

        // 8. In-App Update Dialog (Self-Updating OTA Dialog)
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

@Composable
fun HistorySheet(
    scans: List<com.scanbridge.app.database.ScanRecord>,
    onClose: () -> Unit,
    onClear: () -> Unit,
    onDelete: (String) -> Unit,
    onSearch: (String) -> Unit
) {
    val clipboardManager = LocalClipboardManager.current
    var searchQuery by remember { mutableStateOf("") }
    val dateFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.5f))
            .clickable { onClose() },
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.75f)
                .clickable(enabled = false) {}
                .background(ClaudeCanvas, RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .border(1.dp, ClaudeHairline, RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .padding(20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Scan History (${scans.size})",
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Serif,
                    color = ClaudeInk
                )
                Row {
                    if (scans.isNotEmpty()) {
                        TextButton(onClick = onClear) {
                            Text("Clear All", color = Color(0xFFDC2626), fontSize = 13.sp)
                        }
                    }
                    IconButton(onClick = onClose) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = ClaudeInk)
                    }
                }
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = {
                    searchQuery = it
                    onSearch(it)
                },
                placeholder = { Text("Search scans...", color = ClaudeMuted) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp),
                shape = RoundedCornerShape(8.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = ClaudeInk,
                    unfocusedTextColor = ClaudeInk,
                    focusedBorderColor = ClaudeCoral,
                    unfocusedBorderColor = ClaudeHairline,
                    focusedContainerColor = Color.White,
                    unfocusedContainerColor = Color.White
                ),
                singleLine = true
            )

            if (scans.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No scans yet",
                        color = ClaudeMuted,
                        fontSize = 14.sp
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(scans, key = { it.scanId }) { scan ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color.White, RoundedCornerShape(10.dp))
                                .border(1.dp, ClaudeHairline, RoundedCornerShape(10.dp))
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = scan.value,
                                    color = ClaudeInk,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Row {
                                    Text(
                                        text = scan.format,
                                        fontSize = 11.sp,
                                        color = ClaudeCoral
                                    )
                                    Text(
                                        text = " • " + dateFormat.format(Date(scan.timestamp)),
                                        fontSize = 11.sp,
                                        color = ClaudeMuted
                                    )
                                    Text(
                                        text = " • " + scan.status,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (scan.status == "SENT") ClaudeSuccess else Color(0xFFD97706)
                                    )
                                }
                            }

                            // Copy button
                            IconButton(onClick = {
                                clipboardManager.setText(AnnotatedString(scan.value))
                            }) {
                                Icon(
                                    Icons.Default.ContentCopy,
                                    contentDescription = "Copy",
                                    tint = ClaudeMuted,
                                    modifier = Modifier.size(20.dp)
                                )
                            }

                            // Delete button
                            IconButton(onClick = { onDelete(scan.scanId) }) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = "Delete",
                                    tint = Color(0xFFDC2626),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsDialog(
    uiState: ScannerUiState,
    onClose: () -> Unit,
    onToggleBeep: () -> Unit,
    onToggleVibration: () -> Unit,
    onToggleAutoZoom: () -> Unit,
    onResetViewfinder: () -> Unit,
    onUpdateDeviceName: (String) -> Unit,
    onCheckUpdates: () -> Unit,
    onReconnect: () -> Unit,
    onClearPairing: () -> Unit
) {
    var deviceNameInput by remember(uiState.customDeviceName) { mutableStateOf(uiState.customDeviceName) }

    AlertDialog(
        onDismissRequest = onClose,
        containerColor = ClaudeCanvas,
        title = {
            Text(
                "Scanner Settings",
                color = ClaudeInk,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Serif
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Auto Zoom on Distance
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Auto Zoom on Distance", color = ClaudeInk, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text("Auto zooms in on far codes & resets when done", color = ClaudeMuted, fontSize = 11.sp)
                    }
                    Switch(
                        checked = uiState.isAutoZoomEnabled,
                        onCheckedChange = { onToggleAutoZoom() },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = ClaudeCoral
                        )
                    )
                }

                // Audio Beep
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Beep on Scan", color = ClaudeInk, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text("Plays loud scanner beep", color = ClaudeMuted, fontSize = 11.sp)
                    }
                    Switch(
                        checked = uiState.settings.beepEnabled,
                        onCheckedChange = { onToggleBeep() },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = ClaudeCoral
                        )
                    )
                }

                // Vibration
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Haptic Feedback", color = ClaudeInk, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text("Vibrates on scan & touch", color = ClaudeMuted, fontSize = 11.sp)
                    }
                    Switch(
                        checked = uiState.settings.vibrationEnabled,
                        onCheckedChange = { onToggleVibration() },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = ClaudeCoral
                        )
                    )
                }

                HorizontalDivider(color = ClaudeHairline)

                // Viewfinder Size Setting & Reset
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Scanner Viewfinder", color = ClaudeInk, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(
                            text = "${uiState.viewfinderWidthDp.toInt()} × ${uiState.viewfinderHeightDp.toInt()} dp" +
                                    if (uiState.isCustomViewfinderSize) " (Custom Size)" else " (Standard Square)",
                            color = ClaudeMuted,
                            fontSize = 11.sp
                        )
                    }
                    if (uiState.isCustomViewfinderSize) {
                        OutlinedButton(
                            onClick = onResetViewfinder,
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text("Reset", color = ClaudeCoral, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                HorizontalDivider(color = ClaudeHairline)

                // Scanner Device Name Setting
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text("Scanner Device Name", color = ClaudeInk, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text("Name displayed on Windows PC when connected", color = ClaudeMuted, fontSize = 11.sp)
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = deviceNameInput,
                        onValueChange = {
                            deviceNameInput = it
                            onUpdateDeviceName(it)
                        },
                        placeholder = {
                            Text(uiState.defaultDeviceName, color = ClaudeMuted.copy(alpha = 0.6f), fontSize = 12.sp)
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(8.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ClaudeCoral,
                            unfocusedBorderColor = ClaudeHairline,
                            focusedTextColor = ClaudeInk,
                            unfocusedTextColor = ClaudeInk
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                HorizontalDivider(color = ClaudeHairline)

                // In-App Updates Setting
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("App Updates", color = ClaudeInk, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text("Current version: v1.1.0", color = ClaudeMuted, fontSize = 11.sp)
                    }
                    OutlinedButton(
                        onClick = onCheckUpdates,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Text("Check Now", color = ClaudeCoral, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                HorizontalDivider(color = ClaudeHairline)

                // Connected PC info
                Text(
                    text = "Connected PC: " + (uiState.pairedPc?.name ?: "None"),
                    color = ClaudeMuted,
                    fontSize = 12.sp
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onReconnect,
                        colors = ButtonDefaults.buttonColors(containerColor = ClaudeCoral),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Reconnect", color = Color.White, fontSize = 12.sp)
                    }

                    if (uiState.pairedPc != null) {
                        Button(
                            onClick = onClearPairing,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Unpair", color = Color.White, fontSize = 12.sp)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onClose) {
                Text("Done", color = ClaudeCoral, fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
fun UpdateDialog(
    status: UpdateStatus,
    onDownload: (String) -> Unit,
    onInstall: (java.io.File) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = {
            if (status !is UpdateStatus.Downloading) onDismiss()
        },
        containerColor = ClaudeCanvas,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.SystemUpdate,
                    contentDescription = null,
                    tint = ClaudeCoral,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = when (status) {
                        is UpdateStatus.Checking -> "Checking for Updates..."
                        is UpdateStatus.UpdateAvailable -> "New Update Available!"
                        is UpdateStatus.Downloading -> "Downloading Update..."
                        is UpdateStatus.ReadyToInstall -> "Download Complete"
                        is UpdateStatus.UpToDate -> "ScanBridge is Up to Date"
                        is UpdateStatus.Error -> "Update Check"
                        else -> "App Update"
                    },
                    color = ClaudeInk,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Serif,
                    fontSize = 18.sp
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (status) {
                    is UpdateStatus.Checking -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(
                                color = ClaudeCoral,
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 2.5.dp
                            )
                            Text("Checking GitHub for latest release...", color = ClaudeBody, fontSize = 13.sp)
                        }
                    }
                    is UpdateStatus.UpdateAvailable -> {
                        Text(
                            text = "A new version (v${status.latestVersion}) is available. Current installed: v${status.currentVersion}",
                            color = ClaudeBody,
                            fontSize = 13.sp
                        )
                        if (status.apkSizeMb > 0) {
                            Text(
                                text = "Package Size: %.1f MB".format(status.apkSizeMb),
                                color = ClaudeMuted,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        if (status.releaseNotes.isNotBlank()) {
                            Text(
                                text = "What's New:",
                                color = ClaudeInk,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(ClaudeSurfaceCard, RoundedCornerShape(8.dp))
                                    .padding(10.dp)
                            ) {
                                Text(
                                    text = status.releaseNotes,
                                    color = ClaudeBody,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                    is UpdateStatus.Downloading -> {
                        Text(
                            text = "Downloading ScanBridge update (${status.progressPercent}%)...",
                            color = ClaudeBody,
                            fontSize = 13.sp
                        )
                        LinearProgressIndicator(
                            progress = { status.progressPercent / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = ClaudeCoral,
                            trackColor = ClaudeHairline
                        )
                    }
                    is UpdateStatus.ReadyToInstall -> {
                        Text(
                            text = "Download finished successfully. Tap Install below to upgrade ScanBridge.",
                            color = ClaudeBody,
                            fontSize = 13.sp
                        )
                    }
                    is UpdateStatus.UpToDate -> {
                        Text(
                            text = "You are already using the latest version of ScanBridge. No update needed!",
                            color = ClaudeBody,
                            fontSize = 13.sp
                        )
                    }
                    is UpdateStatus.Error -> {
                        Text(
                            text = status.message,
                            color = Color(0xFFDC2626),
                            fontSize = 13.sp
                        )
                    }
                    else -> {}
                }
            }
        },
        confirmButton = {
            when (status) {
                is UpdateStatus.UpdateAvailable -> {
                    Button(
                        onClick = { onDownload(status.downloadUrl) },
                        colors = ButtonDefaults.buttonColors(containerColor = ClaudeCoral),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text("Update Now", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
                is UpdateStatus.ReadyToInstall -> {
                    Button(
                        onClick = { onInstall(status.apkFile) },
                        colors = ButtonDefaults.buttonColors(containerColor = ClaudeCoral),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text("Install", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
                is UpdateStatus.UpToDate, is UpdateStatus.Error -> {
                    TextButton(onClick = onDismiss) {
                        Text("OK", color = ClaudeCoral, fontWeight = FontWeight.Bold)
                    }
                }
                else -> {}
            }
        },
        dismissButton = {
            if (status is UpdateStatus.UpdateAvailable) {
                TextButton(onClick = onDismiss) {
                    Text("Later", color = ClaudeMuted)
                }
            }
        }
    )
}
