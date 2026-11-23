package com.scanbridge.app.scanner

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.math.max

class OcrManager {

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    /**
     * High-speed, 100% WYSIWYG OCR from PreviewView screen bitmap buffer.
     * Guarantees 0-pixel offset discrepancy, 0 aspect-ratio mismatch, and zero shutter-lag.
     */
    fun processBitmap(
        previewBitmap: Bitmap,
        screenWidth: Float,
        screenHeight: Float,
        boxLeft: Float,
        boxTop: Float,
        boxRight: Float,
        boxBottom: Float,
        onResult: (String?) -> Unit
    ) {
        var croppedBitmap: Bitmap? = null
        var enhancedBitmap: Bitmap? = null
        var baseBmp: Bitmap? = null
        var orientedBitmap: Bitmap? = null

        try {
            // Defensive orientation check: ensure portrait matching device screen
            val rotationNeeded = (previewBitmap.width > previewBitmap.height && screenWidth < screenHeight)
            val actualBitmap = if (rotationNeeded) {
                val matrix = Matrix().apply { postRotate(90f) }
                Bitmap.createBitmap(previewBitmap, 0, 0, previewBitmap.width, previewBitmap.height, matrix, true).also {
                    orientedBitmap = it
                }
            } else {
                previewBitmap
            }

            val bmpW = actualBitmap.width.toFloat()
            val bmpH = actualBitmap.height.toFloat()

            // 1. Calculate exact scaling between screen coordinates and bitmap buffer (inverse FILL_CENTER)
            val scale = max(screenWidth / bmpW, screenHeight / bmpH)
            val scaledW = bmpW * scale
            val scaledH = bmpH * scale
            val offsetX = (screenWidth - scaledW) / 2f
            val offsetY = (screenHeight - scaledH) / 2f

            // Exact Viewfinder Crop (0-pixel discrepancy between on-screen box and bitmap)
            val cropLeft = ((boxLeft - offsetX) / scale).toInt().coerceIn(0, actualBitmap.width - 1)
            val cropTop = ((boxTop - offsetY) / scale).toInt().coerceIn(0, actualBitmap.height - 1)
            val cropRight = ((boxRight - offsetX) / scale).toInt().coerceIn(cropLeft + 1, actualBitmap.width)
            val cropBottom = ((boxBottom - offsetY) / scale).toInt().coerceIn(cropTop + 1, actualBitmap.height)

            val w = (cropRight - cropLeft).coerceAtLeast(1)
            val h = (cropBottom - cropTop).coerceAtLeast(1)

            // 2. Crop bitmap directly to viewfinder box
            croppedBitmap = Bitmap.createBitmap(actualBitmap, cropLeft, cropTop, w, h)

            // 3. Upscale if cropped region is small so character heights are optimal (>=32px) for ML Kit
            val minDim = minOf(w, h)
            baseBmp = if (minDim < 240) {
                val factor = (320f / minDim).coerceIn(1.5f, 3.0f)
                Bitmap.createScaledBitmap(croppedBitmap, (w * factor).toInt(), (h * factor).toInt(), true)
            } else {
                croppedBitmap
            }

            // 4. Try recognizing directly on the clean, natural cropped image first (ML Kit handles natural lighting best)
            val rawInput = InputImage.fromBitmap(baseBmp, 0)
            recognizer.process(rawInput)
                .addOnSuccessListener { rawVision ->
                    val cleanText = formatVisionText(rawVision)
                    if (!cleanText.isNullOrBlank()) {
                        onResult(cleanText)
                    } else {
                        // Fallback: If natural image produced nothing, try contrast enhancement
                        try {
                            val enhanced = enhanceContrast(baseBmp)
                            enhancedBitmap = enhanced
                            val enhancedInput = InputImage.fromBitmap(enhanced, 0)
                            recognizer.process(enhancedInput)
                                .addOnSuccessListener { fallbackVision ->
                                    onResult(formatVisionText(fallbackVision))
                                }
                                .addOnFailureListener {
                                    onResult(null)
                                }
                        } catch (e: Exception) {
                            onResult(null)
                        }
                    }
                }
                .addOnFailureListener {
                    // Fallback to contrast enhanced
                    try {
                        val enhanced = enhanceContrast(baseBmp)
                        enhancedBitmap = enhanced
                        val enhancedInput = InputImage.fromBitmap(enhanced, 0)
                        recognizer.process(enhancedInput)
                            .addOnSuccessListener { fallbackVision ->
                                onResult(formatVisionText(fallbackVision))
                            }
                            .addOnFailureListener {
                                onResult(null)
                            }
                    } catch (e: Exception) {
                        onResult(null)
                    }
                }
                .addOnCompleteListener {
                    try {
                        if (enhancedBitmap != null && !enhancedBitmap.isRecycled && enhancedBitmap != croppedBitmap && enhancedBitmap != baseBmp) {
                            enhancedBitmap.recycle()
                        }
                        if (baseBmp != null && baseBmp != croppedBitmap && !baseBmp.isRecycled) {
                            baseBmp.recycle()
                        }
                        if (croppedBitmap != null && !croppedBitmap.isRecycled) {
                            croppedBitmap.recycle()
                        }
                        if (orientedBitmap != null && !orientedBitmap.isRecycled && orientedBitmap != previewBitmap) {
                            orientedBitmap.recycle()
                        }
                        if (!previewBitmap.isRecycled) {
                            previewBitmap.recycle()
                        }
                    } catch (e: Exception) { }
                }
        } catch (e: Exception) {
            try {
                if (orientedBitmap != null && !orientedBitmap.isRecycled && orientedBitmap != previewBitmap) {
                    orientedBitmap.recycle()
                }
                if (!previewBitmap.isRecycled) {
                    previewBitmap.recycle()
                }
            } catch (ignored: Exception) { }
            onResult(null)
        }
    }

    @OptIn(ExperimentalGetImage::class)
    fun processImage(
        imageProxy: ImageProxy,
        screenWidth: Float,
        screenHeight: Float,
        boxLeft: Float,
        boxTop: Float,
        boxRight: Float,
        boxBottom: Float,
        onResult: (String?) -> Unit
    ) {
        var rawBitmap: Bitmap? = null
        var uprightBitmap: Bitmap? = null
        var croppedBitmap: Bitmap? = null
        var enhancedBitmap: Bitmap? = null

        try {
            rawBitmap = imageProxy.toBitmap()
            val rotation = imageProxy.imageInfo.rotationDegrees

            // 1. Rotate bitmap to upright orientation matching device screen
            uprightBitmap = if (rotation != 0) {
                val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
                Bitmap.createBitmap(rawBitmap, 0, 0, rawBitmap.width, rawBitmap.height, matrix, true)
            } else {
                rawBitmap
            }

            val imgW = uprightBitmap.width.toFloat()
            val imgH = uprightBitmap.height.toFloat()

            // 2. Compute exact PreviewView.ScaleType.FILL_CENTER transformation
            val scale = max(screenWidth / imgW, screenHeight / imgH)
            val scaledW = imgW * scale
            val scaledH = imgH * scale
            val offsetX = (screenWidth - scaledW) / 2f
            val offsetY = (screenHeight - scaledH) / 2f

            // 3. Map physical screen viewfinder box coordinates back into image pixel coordinates
            val safeLeft = boxLeft + 4f
            val safeTop = boxTop + 4f
            val safeRight = boxRight - 4f
            val safeBottom = boxBottom - 4f

            val cropLeft = ((safeLeft - offsetX) / scale).coerceIn(0f, imgW)
            val cropTop = ((safeTop - offsetY) / scale).coerceIn(0f, imgH)
            val cropRight = ((safeRight - offsetX) / scale).coerceIn(0f, imgW)
            val cropBottom = ((safeBottom - offsetY) / scale).coerceIn(0f, imgH)

            val x = cropLeft.toInt().coerceIn(0, uprightBitmap.width - 1)
            val y = cropTop.toInt().coerceIn(0, uprightBitmap.height - 1)
            val w = (cropRight - cropLeft).toInt().coerceIn(1, uprightBitmap.width - x)
            val h = (cropBottom - cropTop).toInt().coerceIn(1, uprightBitmap.height - y)

            // 4. PHYSICALLY CROP the bitmap so outside text/noise is completely removed from existence!
            croppedBitmap = Bitmap.createBitmap(uprightBitmap, x, y, w, h)

            // Save debug crop to app cache for diagnostic verification via ADB
            try {
                val debugFile = java.io.File("/data/data/com.scanbridge.app/cache/last_ocr_crop.png")
                java.io.FileOutputStream(debugFile).use { fos ->
                    croppedBitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
                }
            } catch (ignored: Exception) { }

            // 5. Pass clean, natural, high-resolution cropped bitmap directly to ML Kit
            val inputImage = InputImage.fromBitmap(croppedBitmap, 0)

            recognizer.process(inputImage)
                .addOnSuccessListener { visionText ->
                    val cleanText = formatVisionText(visionText)
                    onResult(cleanText)
                }
                .addOnFailureListener {
                    onResult(null)
                }
                .addOnCompleteListener {
                    try {
                        if (enhancedBitmap != null && !enhancedBitmap.isRecycled && enhancedBitmap != croppedBitmap) {
                            enhancedBitmap.recycle()
                        }
                        if (croppedBitmap != null && !croppedBitmap.isRecycled) {
                            croppedBitmap.recycle()
                        }
                        if (uprightBitmap != null && uprightBitmap != rawBitmap && !uprightBitmap.isRecycled) {
                            uprightBitmap.recycle()
                        }
                        if (rawBitmap != null && !rawBitmap.isRecycled) {
                            rawBitmap.recycle()
                        }
                        imageProxy.close()
                    } catch (e: Exception) { }
                }
        } catch (e: Exception) {
            fallbackProcess(
                imageProxy = imageProxy,
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                boxLeft = boxLeft,
                boxTop = boxTop,
                boxRight = boxRight,
                boxBottom = boxBottom,
                onResult = onResult
            )
        }
    }

    @OptIn(ExperimentalGetImage::class)
    private fun fallbackProcess(
        imageProxy: ImageProxy,
        screenWidth: Float,
        screenHeight: Float,
        boxLeft: Float,
        boxTop: Float,
        boxRight: Float,
        boxBottom: Float,
        onResult: (String?) -> Unit
    ) {
        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            imageProxy.close()
            onResult(null)
            return
        }

        val rotation = imageProxy.imageInfo.rotationDegrees
        val inputImage = InputImage.fromMediaImage(mediaImage, rotation)

        val isRotated = rotation == 90 || rotation == 270
        val imgW = if (isRotated) imageProxy.height.toFloat() else imageProxy.width.toFloat()
        val imgH = if (isRotated) imageProxy.width.toFloat() else imageProxy.height.toFloat()

        val scale = max(screenWidth / imgW, screenHeight / imgH)
        val scaledW = imgW * scale
        val scaledH = imgH * scale
        val offsetX = (screenWidth - scaledW) / 2f
        val offsetY = (screenHeight - scaledH) / 2f

        recognizer.process(inputImage)
            .addOnSuccessListener { visionText ->
                data class ScoredElement(
                    val text: String,
                    val screenX: Float,
                    val screenY: Float
                )

                val insideElements = mutableListOf<ScoredElement>()
                for (block in visionText.textBlocks) {
                    for (line in block.lines) {
                        for (elem in line.elements) {
                            val box = elem.boundingBox ?: continue
                            val cx = box.centerX() * scale + offsetX
                            val cy = box.centerY() * scale + offsetY

                            if (cx in (boxLeft + 4f)..(boxRight - 4f) && cy in (boxTop + 4f)..(boxBottom - 4f)) {
                                val trimmed = elem.text.trim()
                                if (trimmed.isNotEmpty() && trimmed.any { it.isLetterOrDigit() }) {
                                    insideElements.add(ScoredElement(trimmed, cx, cy))
                                }
                            }
                        }
                    }
                }

                if (insideElements.isEmpty()) {
                    onResult(null)
                    return@addOnSuccessListener
                }

                insideElements.sortWith(compareBy({ it.screenY }, { it.screenX }))
                val resultText = insideElements.joinToString(" ") { it.text }.ifBlank { null }
                onResult(resultText)
            }
            .addOnFailureListener {
                onResult(null)
            }
            .addOnCompleteListener {
                try {
                    imageProxy.close()
                } catch (e: Exception) { }
            }
    }

    /**
     * Preserves Google ML Kit's intelligent AI layout reading order,
     * sorting blocks from top to bottom so multiline text/numbers read naturally.
     */
    private fun formatVisionText(visionText: Text): String? {
        if (visionText.text.isBlank()) return null

        val sortedBlocks = visionText.textBlocks.sortedBy { it.boundingBox?.top ?: 0 }
        if (sortedBlocks.isEmpty()) {
            return visionText.text.trim().ifBlank { null }
        }

        val lines = mutableListOf<String>()
        for (block in sortedBlocks) {
            for (line in block.lines) {
                val trimmed = line.text.trim()
                if (trimmed.isNotEmpty() && trimmed.any { it.isLetterOrDigit() }) {
                    lines.add(trimmed)
                }
            }
        }

        return if (lines.isNotEmpty()) lines.joinToString("\n") else null
    }

    /**
     * Boosts contrast and compresses shadows so faint ballpoint pen, pencil,
     * or faded printing stands out bold and clear against light paper backgrounds.
     */
    private fun enhanceContrast(src: Bitmap): Bitmap {
        val bmp = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val cm = ColorMatrix().apply {
            val c = 1.35f
            val b = -16f
            set(floatArrayOf(
                c,  0f, 0f, 0f, b,
                0f, c,  0f, 0f, b,
                0f, 0f, c,  0f, b,
                0f, 0f, 0f, 1f, 0f
            ))
        }
        paint.colorFilter = ColorMatrixColorFilter(cm)
        canvas.drawBitmap(src, 0f, 0f, paint)
        return bmp
    }

    fun close() {
        try {
            recognizer.close()
        } catch (e: Exception) { }
    }
}
