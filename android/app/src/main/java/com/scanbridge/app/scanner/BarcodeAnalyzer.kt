package com.scanbridge.app.scanner

import android.graphics.Bitmap
import android.graphics.Matrix
import android.util.Log
import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlin.math.max

data class ScannedBarcodeResult(
    val rawValue: String,
    val format: String,
    val formatId: Int
)

class BarcodeAnalyzer(
    private var duplicateWindowMs: Long = 500L,
    private val onBarcodeDetected: (ScannedBarcodeResult) -> Unit
) : ImageAnalysis.Analyzer {

    @Volatile
    var isOcrCapturePending: Boolean = false

    var onOcrFrameCaptured: ((Bitmap) -> Unit)? = null

    @Volatile
    var isScanningActive: Boolean = false
        set(value) {
            field = value
            if (!value) {
                resetConsensus()
            }
        }

    // Real on-screen viewfinder geometry (in physical screen pixels)
    @Volatile
    var screenWidth: Float = 1080f
    @Volatile
    var screenHeight: Float = 2400f
    @Volatile
    var boxLeft: Float = 200f
    @Volatile
    var boxTop: Float = 600f
    @Volatile
    var boxRight: Float = 880f
    @Volatile
    var boxBottom: Float = 1280f

    // Multi-frame consensus debouncing state (Reread Redundancy Engine)
    @Volatile
    private var pendingCandidateValue: String? = null
    @Volatile
    private var pendingCandidateFormat: Int = 0
    @Volatile
    private var consecutiveMatchCount: Int = 0
    @Volatile
    private var lastCandidateTimestamp: Long = 0L

    fun resetConsensus() {
        pendingCandidateValue = null
        pendingCandidateFormat = 0
        consecutiveMatchCount = 0
        lastCandidateTimestamp = 0L
    }

    fun updateViewfinderGeometry(
        sWidth: Float,
        sHeight: Float,
        bLeft: Float,
        bTop: Float,
        bRight: Float,
        bBottom: Float
    ) {
        screenWidth = sWidth
        screenHeight = sHeight
        boxLeft = bLeft
        boxTop = bTop
        boxRight = bRight
        boxBottom = bBottom
    }

    private val options = BarcodeScannerOptions.Builder()
        .setBarcodeFormats(
            Barcode.FORMAT_CODE_128,
            Barcode.FORMAT_CODE_39,
            Barcode.FORMAT_ITF,
            Barcode.FORMAT_QR_CODE,
            Barcode.FORMAT_DATA_MATRIX,
            Barcode.FORMAT_EAN_13,
            Barcode.FORMAT_UPC_A,
            Barcode.FORMAT_CODABAR,
            Barcode.FORMAT_CODE_93,
            Barcode.FORMAT_EAN_8,
            Barcode.FORMAT_UPC_E,
            Barcode.FORMAT_PDF417,
            Barcode.FORMAT_AZTEC
        )
        .build()

    private val scanner = BarcodeScanning.getClient(options)

    private var lastBarcodeValue: String? = null
    private var lastBarcodeTimestamp: Long = 0L

    fun setDuplicateWindow(ms: Long) {
        duplicateWindowMs = ms
    }

    @OptIn(ExperimentalGetImage::class)
    override fun analyze(imageProxy: ImageProxy) {
        if (isOcrCapturePending) {
            isOcrCapturePending = false
            try {
                val rawBitmap = imageProxy.toBitmap()
                val rotation = imageProxy.imageInfo.rotationDegrees
                val orientedBitmap = if (rotation != 0) {
                    val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
                    Bitmap.createBitmap(rawBitmap, 0, 0, rawBitmap.width, rawBitmap.height, matrix, true).also {
                        if (it != rawBitmap) {
                            rawBitmap.recycle()
                        }
                    }
                } else {
                    rawBitmap
                }
                onOcrFrameCaptured?.invoke(orientedBitmap)
            } catch (e: Exception) {
                Log.e("ScanBridge", "Failed to convert ImageProxy to bitmap", e)
            }
            imageProxy.close()
            return
        }

        if (!isScanningActive) {
            imageProxy.close()
            return
        }

        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            imageProxy.close()
            return
        }

        val image = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)

        scanner.process(image)
            .addOnSuccessListener { barcodes ->
                if (!isScanningActive || barcodes.isEmpty()) return@addOnSuccessListener

                val imgW = image.width.toFloat()
                val imgH = image.height.toFloat()
                val sW = screenWidth
                val sH = screenHeight

                // Calculate exact PreviewView.ScaleType.FILL_CENTER transformation
                val scale = max(sW / imgW, sH / imgH)
                val scaledW = imgW * scale
                val scaledH = imgH * scale
                val offsetX = (sW - scaledW) / 2f
                val offsetY = (sH - scaledH) / 2f

                val bLeft = boxLeft
                val bTop = boxTop
                val bRight = boxRight
                val bBottom = boxBottom
                val boxCenterX = (bLeft + bRight) / 2f
                val boxCenterY = (bTop + bBottom) / 2f

                // Strict Viewfinder Enclosure: Barcode center MUST be inside the on-screen viewfinder boundary!
                val insideBoxBarcodes = barcodes.filter { barcode ->
                    val box = barcode.boundingBox ?: return@filter false
                    // Map barcode center from camera image coordinates to physical screen pixels
                    val screenX = box.centerX() * scale + offsetX
                    val screenY = box.centerY() * scale + offsetY

                    screenX in bLeft..bRight && screenY in bTop..bBottom
                }

                // If no barcode is inside the visible viewfinder box, DISCARD COMPLETELY!
                if (insideBoxBarcodes.isEmpty()) {
                    return@addOnSuccessListener
                }

                // Pick candidate closest to center crosshair among barcodes inside the box
                val targetBarcode: Barcode = insideBoxBarcodes.minByOrNull { barcode ->
                    val box = barcode.boundingBox ?: return@minByOrNull Float.MAX_VALUE
                    val screenX = box.centerX() * scale + offsetX
                    val screenY = box.centerY() * scale + offsetY
                    val dx = screenX - boxCenterX
                    val dy = screenY - boxCenterY
                    (dx * dx) + (dy * dy)
                } ?: return@addOnSuccessListener

                val rawValue = targetBarcode.rawValue
                if (rawValue.isNullOrBlank()) return@addOnSuccessListener
                val format = targetBarcode.format

                // Reject empty or obvious noise (e.g. ITF requires at least 4 digits)
                if (format == Barcode.FORMAT_ITF && rawValue.length < 4) {
                    return@addOnSuccessListener
                }

                val now = System.currentTimeMillis()

                // Multi-frame redundancy ONLY for checksum-less 1D barcodes (ITF and Codabar).
                // For all standard barcodes (QR, DataMatrix, Code 128, EAN, UPC, Code 93, Aztec, PDF417):
                // Instant 1-shot scan on the first frame!
                val requiredMatches = when (format) {
                    Barcode.FORMAT_ITF, Barcode.FORMAT_CODABAR -> 2
                    else -> 1
                }

                if (requiredMatches > 1) {
                    val sameCandidate = rawValue == pendingCandidateValue && format == pendingCandidateFormat
                    val withinInterFrameWindow = (now - lastCandidateTimestamp) < 1000L

                    if (sameCandidate && withinInterFrameWindow) {
                        consecutiveMatchCount++
                        lastCandidateTimestamp = now
                    } else {
                        pendingCandidateValue = rawValue
                        pendingCandidateFormat = format
                        consecutiveMatchCount = 1
                        lastCandidateTimestamp = now
                        return@addOnSuccessListener
                    }

                    if (consecutiveMatchCount < requiredMatches) {
                        return@addOnSuccessListener
                    }
                }

                // Consensus verified or 1-shot scan! Check duplicate suppression window
                val isSameBarcode = rawValue == lastBarcodeValue
                val withinSuppressionWindow = (now - lastBarcodeTimestamp) < duplicateWindowMs

                if (!isSameBarcode || !withinSuppressionWindow) {
                    lastBarcodeValue = rawValue
                    lastBarcodeTimestamp = now
                    resetConsensus()

                    val formatName = getFormatName(targetBarcode.format)
                    Log.d("ScanBridgeBarcode", "Triggering scan: $rawValue ($formatName)")
                    onBarcodeDetected(
                        ScannedBarcodeResult(
                            rawValue = rawValue,
                            format = formatName,
                            formatId = targetBarcode.format
                        )
                    )
                }
            }
            .addOnFailureListener {
                // Ignore
            }
            .addOnCompleteListener {
                imageProxy.close()
            }
    }

    private fun getFormatName(format: Int): String {
        return when (format) {
            Barcode.FORMAT_CODE_128 -> "CODE_128"
            Barcode.FORMAT_CODE_39 -> "CODE_39"
            Barcode.FORMAT_CODE_93 -> "CODE_93"
            Barcode.FORMAT_CODABAR -> "CODABAR"
            Barcode.FORMAT_EAN_8 -> "EAN_8"
            Barcode.FORMAT_EAN_13 -> "EAN_13"
            Barcode.FORMAT_QR_CODE -> "QR_CODE"
            Barcode.FORMAT_UPC_A -> "UPC_A"
            Barcode.FORMAT_UPC_E -> "UPC_E"
            Barcode.FORMAT_PDF417 -> "PDF417"
            Barcode.FORMAT_AZTEC -> "AZTEC"
            Barcode.FORMAT_DATA_MATRIX -> "DATA_MATRIX"
            Barcode.FORMAT_ITF -> "ITF-14"
            else -> "UNKNOWN"
        }
    }

    companion object {
        fun isValidEan13(s: String): Boolean {
            if (s.length != 13 || !s.all { it.isDigit() }) return false
            var sum = 0
            for (i in 0 until 12) {
                val d = s[i] - '0'
                sum += if (i % 2 == 0) d else d * 3
            }
            val check = (10 - (sum % 10)) % 10
            return check == (s[12] - '0')
        }

        fun isValidEan8(s: String): Boolean {
            if (s.length != 8 || !s.all { it.isDigit() }) return false
            var sum = 0
            for (i in 0 until 7) {
                val d = s[i] - '0'
                sum += if (i % 2 == 0) d * 3 else d
            }
            val check = (10 - (sum % 10)) % 10
            return check == (s[7] - '0')
        }

        fun isValidUpcA(s: String): Boolean {
            if (s.length != 12 || !s.all { it.isDigit() }) return false
            var sum = 0
            for (i in 0 until 11) {
                val d = s[i] - '0'
                sum += if (i % 2 == 0) d * 3 else d
            }
            val check = (10 - (sum % 10)) % 10
            return check == (s[11] - '0')
        }

        fun isValidItf(s: String): Boolean {
            if (s.length < 6 || s.length % 2 != 0 || !s.all { it.isDigit() }) return false
            if (s.length == 14) {
                var sum = 0
                for (i in 0 until 13) {
                    val d = s[i] - '0'
                    sum += if (i % 2 == 0) d * 3 else d
                }
                val check = (10 - (sum % 10)) % 10
                return check == (s[13] - '0')
            }
            return true
        }

        fun isValidCode39(s: String): Boolean {
            return s.length >= 2
        }

        fun isBarcodeFormatValid(format: Int, rawValue: String): Boolean {
            if (rawValue.isBlank()) return false
            return when (format) {
                Barcode.FORMAT_EAN_13 -> isValidEan13(rawValue)
                Barcode.FORMAT_EAN_8 -> isValidEan8(rawValue)
                Barcode.FORMAT_UPC_A -> isValidUpcA(rawValue)
                Barcode.FORMAT_ITF -> isValidItf(rawValue)
                Barcode.FORMAT_CODE_39 -> isValidCode39(rawValue)
                else -> true
            }
        }
    }
}
