package com.scanbridge.app.scanner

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
    var isScanningActive: Boolean = false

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

                // Inset padding (10px) to guarantee code is strictly inside the visible border
                val inset = 10f

                // Filter candidates: Barcode center MUST be inside the on-screen square boundary!
                val insideBoxBarcodes = barcodes.filter { barcode ->
                    val box = barcode.boundingBox ?: return@filter false
                    // Map barcode center from camera image coordinates to physical screen pixels
                    val screenX = box.centerX() * scale + offsetX
                    val screenY = box.centerY() * scale + offsetY

                    screenX in (bLeft + inset)..(bRight - inset) && screenY in (bTop + inset)..(bBottom - inset)
                }

                // If no barcode/QR is inside the on-screen square boundary, REJECT EVERYTHING!
                if (insideBoxBarcodes.isEmpty()) return@addOnSuccessListener

                // If multiple codes are inside the square, pick the one CLOSEST to the center crosshair
                val targetBarcode = insideBoxBarcodes.minByOrNull { barcode ->
                    val box = barcode.boundingBox!!
                    val screenX = box.centerX() * scale + offsetX
                    val screenY = box.centerY() * scale + offsetY
                    val dx = screenX - boxCenterX
                    val dy = screenY - boxCenterY
                    (dx * dx) + (dy * dy)
                } ?: return@addOnSuccessListener

                val rawValue = targetBarcode.rawValue
                if (rawValue.isNullOrEmpty()) return@addOnSuccessListener

                val now = System.currentTimeMillis()
                val isSameBarcode = rawValue == lastBarcodeValue
                val withinSuppressionWindow = (now - lastBarcodeTimestamp) < duplicateWindowMs

                if (!isSameBarcode || !withinSuppressionWindow) {
                    lastBarcodeValue = rawValue
                    lastBarcodeTimestamp = now

                    val formatName = getFormatName(targetBarcode.format)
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
}
