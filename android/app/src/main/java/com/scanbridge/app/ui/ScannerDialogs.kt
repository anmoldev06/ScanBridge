package com.scanbridge.app.ui

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scanbridge.app.core.ConnectionState
import com.scanbridge.app.updater.UpdateStatus
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Apple-Grade iOS Settings Inset Grouped Dialog.
 * Styled matching the dark glassmorphic camera HUD with squircle icon badges,
 * smooth toggles, and grouped section cards.
 */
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
        containerColor = Color(0xFF1C1C1E),
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier.border(1.dp, AppleGlassBorder, RoundedCornerShape(22.dp)),
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Settings",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppleLabelPrimary,
                    letterSpacing = (-0.5).sp
                )
                TextButton(
                    onClick = onClose,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "Done",
                        color = AppleCameraOrange,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // ==========================================
                // SECTION 1: SCANNING ENGINE
                // ==========================================
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SettingsSectionHeader("SCANNING ENGINE")
                    SettingsGroupCard {
                        // 1. Auto Zoom
                        SettingsToggleRow(
                            icon = Icons.Default.ZoomIn,
                            iconBg = AppleSystemBlue,
                            title = "Auto Zoom on Distance",
                            subtitle = "Zooms camera on far barcodes",
                            checked = uiState.isAutoZoomEnabled,
                            onCheckedChange = { onToggleAutoZoom() }
                        )

                        SettingsDivider()

                        // 2. Beep on Scan
                        SettingsToggleRow(
                            icon = Icons.Default.VolumeUp,
                            iconBg = AppleCameraYellow,
                            iconTint = Color.Black,
                            title = "Beep on Scan",
                            subtitle = "Loud 2800 Hz scanner acoustic beep",
                            checked = uiState.settings.beepEnabled,
                            onCheckedChange = { onToggleBeep() }
                        )

                        SettingsDivider()

                        // 3. Haptic Feedback
                        SettingsToggleRow(
                            icon = Icons.Default.Vibration,
                            iconBg = AppleCameraOrange,
                            title = "Haptic Feedback",
                            subtitle = "Tactile pulse on decode & touch",
                            checked = uiState.settings.vibrationEnabled,
                            onCheckedChange = { onToggleVibration() }
                        )

                        SettingsDivider()

                        // 4. Viewfinder Dimensions
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                SettingsIconBadge(
                                    icon = Icons.Default.CropFree,
                                    bgColor = AppleSystemGreen
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column {
                                    Text(
                                        text = "Viewfinder Dimensions",
                                        color = AppleLabelPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = "${uiState.viewfinderWidthDp.toInt()} × ${uiState.viewfinderHeightDp.toInt()} dp" +
                                                if (uiState.isCustomViewfinderSize) " • Custom" else " • Standard",
                                        color = AppleLabelSecondary,
                                        fontSize = 11.sp
                                    )
                                }
                            }

                            if (uiState.isCustomViewfinderSize) {
                                Button(
                                    onClick = onResetViewfinder,
                                    colors = ButtonDefaults.buttonColors(containerColor = AppleCameraYellow.copy(alpha = 0.18f)),
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                    modifier = Modifier.height(28.dp)
                                ) {
                                    Text(
                                        text = "Reset",
                                        color = AppleCameraYellow,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }

                // ==========================================
                // SECTION 2: DEVICE & CONNECTION
                // ==========================================
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SettingsSectionHeader("DEVICE & CONNECTION")
                    SettingsGroupCard {
                        // 1. Scanner Device Name
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SettingsIconBadge(
                                    icon = Icons.Default.Smartphone,
                                    bgColor = AppleSystemCyan
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column {
                                    Text(
                                        text = "Scanner Device Name",
                                        color = AppleLabelPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = "Displayed on Windows PC when connected",
                                        color = AppleLabelSecondary,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = deviceNameInput,
                                onValueChange = {
                                    deviceNameInput = it
                                    onUpdateDeviceName(it)
                                },
                                placeholder = {
                                    Text(
                                        text = uiState.defaultDeviceName,
                                        color = AppleLabelTertiary,
                                        fontSize = 13.sp
                                    )
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(10.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = Color(0xFF1E1E20),
                                    unfocusedContainerColor = Color(0xFF1E1E20),
                                    focusedBorderColor = AppleCameraOrange,
                                    unfocusedBorderColor = Color(0xFF38383A),
                                    focusedTextColor = AppleLabelPrimary,
                                    unfocusedTextColor = AppleLabelPrimary
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        SettingsDivider()

                        // 2. Connected PC Status & Actions
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    SettingsIconBadge(
                                        icon = Icons.Default.Computer,
                                        bgColor = AppleSystemIndigo
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column {
                                        Text(
                                            text = "Connected PC",
                                            color = AppleLabelPrimary,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                        Text(
                                            text = uiState.pairedPc?.name ?: "No PC Connected",
                                            color = if (uiState.connectionState == ConnectionState.CONNECTED) AppleSystemGreen else AppleLabelSecondary,
                                            fontSize = 11.sp,
                                            fontWeight = if (uiState.connectionState == ConnectionState.CONNECTED) FontWeight.SemiBold else FontWeight.Normal
                                        )
                                    }
                                }

                                // Status Dot
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .background(
                                            if (uiState.connectionState == ConnectionState.CONNECTED) AppleSystemGreen else AppleSystemRed,
                                            CircleShape
                                        )
                                )
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = onReconnect,
                                    colors = ButtonDefaults.buttonColors(containerColor = AppleCameraOrange),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(vertical = 8.dp),
                                    modifier = Modifier.weight(1f).height(36.dp)
                                ) {
                                    Text("Reconnect", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }

                                if (uiState.pairedPc != null) {
                                    Button(
                                        onClick = onClearPairing,
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF381E1E)),
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(vertical = 8.dp),
                                        modifier = Modifier.weight(1f).height(36.dp)
                                    ) {
                                        Text("Unpair", color = AppleSystemRed, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    }
                }

                // ==========================================
                // SECTION 3: SYSTEM & ABOUT
                // ==========================================
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SettingsSectionHeader("SYSTEM & ABOUT")
                    SettingsGroupCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                SettingsIconBadge(
                                    icon = Icons.Default.SystemUpdate,
                                    bgColor = AppleSystemPurple
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column {
                                    Text(
                                        text = "ScanBridge Android",
                                        color = AppleLabelPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = "Version 1.4.3 (Build 13)",
                                        color = AppleLabelSecondary,
                                        fontSize = 11.sp
                                    )
                                }
                            }

                            Button(
                                onClick = onCheckUpdates,
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3A3A3C)),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                                modifier = Modifier.height(28.dp)
                            ) {
                                Text(
                                    text = "Check",
                                    color = AppleCameraOrange,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {}
    )
}

/**
 * Apple-Grade iOS Inset History Bottom Sheet.
 */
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
            .background(Color.Black.copy(alpha = 0.65f))
            .clickable { onClose() },
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.80f)
                .clickable(enabled = false) {}
                .background(Color(0xFF141416), RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .border(1.dp, AppleGlassBorder, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .padding(horizontal = 18.dp, vertical = 12.dp)
        ) {
            // Drag handle
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(36.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF48484A))
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Sheet Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Scan History",
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppleLabelPrimary,
                        letterSpacing = (-0.4).sp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF2C2C2E))
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "${scans.size}",
                            color = AppleCameraOrange,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (scans.isNotEmpty()) {
                        TextButton(onClick = onClear) {
                            Text("Clear All", color = AppleSystemRed, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF2C2C2E))
                            .clickable { onClose() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = AppleLabelSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Search Bar
            OutlinedTextField(
                value = searchQuery,
                onValueChange = {
                    searchQuery = it
                    onSearch(it)
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = "Search",
                        tint = AppleLabelSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = {
                            searchQuery = ""
                            onSearch("")
                        }) {
                            Icon(Icons.Default.Clear, contentDescription = "Clear", tint = AppleLabelSecondary, modifier = Modifier.size(16.dp))
                        }
                    }
                },
                placeholder = { Text("Search scans...", color = AppleLabelTertiary, fontSize = 13.sp) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = AppleLabelPrimary,
                    unfocusedTextColor = AppleLabelPrimary,
                    focusedBorderColor = AppleCameraOrange,
                    unfocusedBorderColor = Color(0xFF38383A),
                    focusedContainerColor = Color(0xFF1E1E20),
                    unfocusedContainerColor = Color(0xFF1E1E20)
                ),
                singleLine = true
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Content List
            if (scans.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Default.QrCodeScanner,
                            contentDescription = null,
                            tint = AppleLabelTertiary,
                            modifier = Modifier.size(44.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = if (searchQuery.isNotEmpty()) "No matching scans found" else "No scans recorded yet",
                            color = AppleLabelSecondary,
                            fontSize = 14.sp
                        )
                    }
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
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF1E1E20))
                                .border(1.dp, AppleGlassBorder, RoundedCornerShape(12.dp))
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = scan.value,
                                    color = AppleLabelPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    // Format Pill
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(if (scan.format == "OCR") AppleSystemCyan.copy(alpha = 0.18f) else AppleCameraYellow.copy(alpha = 0.18f))
                                            .padding(horizontal = 5.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = scan.format,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (scan.format == "OCR") AppleSystemCyan else AppleCameraYellow
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = dateFormat.format(Date(scan.timestamp)),
                                        fontSize = 11.sp,
                                        color = AppleLabelSecondary
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "• " + scan.status,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (scan.status == "SENT") AppleSystemGreen else AppleCameraOrange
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
                                    tint = AppleLabelSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }

                            // Delete button
                            IconButton(onClick = { onDelete(scan.scanId) }) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = "Delete",
                                    tint = AppleSystemRed,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Apple-Grade iOS Update Dialog.
 */
@Composable
fun UpdateDialog(
    status: UpdateStatus,
    onDownload: (String) -> Unit,
    onInstall: (File) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = {
            if (status !is UpdateStatus.Downloading) onDismiss()
        },
        containerColor = Color(0xFF1C1C1E),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.border(1.dp, AppleGlassBorder, RoundedCornerShape(20.dp)),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SettingsIconBadge(
                    icon = Icons.Default.SystemUpdate,
                    bgColor = AppleCameraOrange
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = when (status) {
                        is UpdateStatus.Checking -> "Checking Updates..."
                        is UpdateStatus.UpdateAvailable -> "Update Available"
                        is UpdateStatus.Downloading -> "Downloading..."
                        is UpdateStatus.ReadyToInstall -> "Download Ready"
                        is UpdateStatus.UpToDate -> "Up to Date"
                        is UpdateStatus.Error -> "Update Check"
                        else -> "App Update"
                    },
                    color = AppleLabelPrimary,
                    fontWeight = FontWeight.Bold,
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
                                color = AppleCameraOrange,
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.5.dp
                            )
                            Text("Checking GitHub for updates...", color = AppleLabelSecondary, fontSize = 13.sp)
                        }
                    }
                    is UpdateStatus.UpdateAvailable -> {
                        Text(
                            text = "A new version (v${status.latestVersion}) is available. Current installed: v${status.currentVersion}",
                            color = AppleLabelSecondary,
                            fontSize = 13.sp
                        )
                        if (status.apkSizeMb > 0) {
                            Text(
                                text = "Package Size: %.1f MB".format(status.apkSizeMb),
                                color = AppleLabelTertiary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        if (status.releaseNotes.isNotBlank()) {
                            Text(
                                text = "What's New:",
                                color = AppleLabelPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF2C2C2E))
                                    .padding(10.dp)
                            ) {
                                Text(
                                    text = status.releaseNotes,
                                    color = AppleLabelSecondary,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                    is UpdateStatus.Downloading -> {
                        Text(
                            text = "Downloading ScanBridge update (${status.progressPercent}%)...",
                            color = AppleLabelSecondary,
                            fontSize = 13.sp
                        )
                        LinearProgressIndicator(
                            progress = { status.progressPercent / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = AppleCameraOrange,
                            trackColor = Color(0xFF38383A)
                        )
                    }
                    is UpdateStatus.ReadyToInstall -> {
                        Text(
                            text = "Download finished. Tap Install below to upgrade ScanBridge.",
                            color = AppleLabelSecondary,
                            fontSize = 13.sp
                        )
                    }
                    is UpdateStatus.UpToDate -> {
                        Text(
                            text = "You are already using the latest version of ScanBridge. No update needed!",
                            color = AppleLabelSecondary,
                            fontSize = 13.sp
                        )
                    }
                    is UpdateStatus.Error -> {
                        Text(
                            text = status.message,
                            color = AppleSystemRed,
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
                        colors = ButtonDefaults.buttonColors(containerColor = AppleCameraOrange),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Update Now", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
                is UpdateStatus.ReadyToInstall -> {
                    Button(
                        onClick = { onInstall(status.apkFile) },
                        colors = ButtonDefaults.buttonColors(containerColor = AppleCameraOrange),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Install", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
                is UpdateStatus.UpToDate, is UpdateStatus.Error -> {
                    TextButton(onClick = onDismiss) {
                        Text("OK", color = AppleCameraOrange, fontWeight = FontWeight.Bold)
                    }
                }
                else -> {}
            }
        },
        dismissButton = {
            if (status is UpdateStatus.UpdateAvailable) {
                TextButton(onClick = onDismiss) {
                    Text("Later", color = AppleLabelSecondary)
                }
            }
        }
    )
}

// ==========================================
// PRIVATE REUSABLE APPLE SETTINGS COMPONENTS
// ==========================================

@Composable
private fun SettingsSectionHeader(title: String) {
    Text(
        text = title,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        color = AppleLabelSecondary,
        letterSpacing = 0.8.sp,
        modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 2.dp)
    )
}

@Composable
private fun SettingsGroupCard(
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF2C2C2E))
            .border(1.dp, AppleGlassBorder, RoundedCornerShape(14.dp)),
        content = content
    )
}

@Composable
private fun SettingsIconBadge(
    icon: ImageVector,
    bgColor: Color,
    iconTint: Color = Color.White,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(30.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(bgColor),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(17.dp)
        )
    }
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 50.dp, end = 12.dp),
        thickness = 0.5.dp,
        color = AppleDivider
    )
}

@Composable
private fun SettingsToggleRow(
    icon: ImageVector,
    iconBg: Color,
    iconTint: Color = Color.White,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f).padding(end = 8.dp)
        ) {
            SettingsIconBadge(icon = icon, bgColor = iconBg, iconTint = iconTint)
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    text = title,
                    color = AppleLabelPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = subtitle,
                    color = AppleLabelSecondary,
                    fontSize = 11.sp
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = AppleCameraOrange,
                uncheckedThumbColor = Color(0xFFEBEBF5),
                uncheckedTrackColor = Color(0xFF38383A)
            )
        )
    }
}