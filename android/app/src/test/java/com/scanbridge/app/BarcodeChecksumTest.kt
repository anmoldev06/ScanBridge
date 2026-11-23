package com.scanbridge.app

import com.google.mlkit.vision.barcode.common.Barcode
import com.scanbridge.app.scanner.BarcodeAnalyzer
import org.junit.Assert.*
import org.junit.Test

class BarcodeChecksumTest {

    @Test
    fun testEan13Validation_ValidCode_ReturnsTrue() {
        // Known mathematically valid EAN-13 barcodes
        assertTrue(BarcodeAnalyzer.isValidEan13("9780201379624")) // ISBN Book EAN-13
        assertTrue(BarcodeAnalyzer.isValidEan13("8901030012341")) // Sum=69, check=1
        assertTrue(BarcodeAnalyzer.isValidEan13("4006381333931")) // Sum=89, check=1
    }

    @Test
    fun testEan13Validation_CorruptOrPartialCode_ReturnsFalse() {
        // Wrong check digit
        assertFalse(BarcodeAnalyzer.isValidEan13("9780201379625"))
        assertFalse(BarcodeAnalyzer.isValidEan13("8901030012345"))
        assertFalse(BarcodeAnalyzer.isValidEan13("4006381333932"))
        // Partial short read
        assertFalse(BarcodeAnalyzer.isValidEan13("97802013796"))
        // Non-digit noise
        assertFalse(BarcodeAnalyzer.isValidEan13("978020137962A"))
    }

    @Test
    fun testEan8Validation_ValidAndInvalid() {
        assertTrue(BarcodeAnalyzer.isValidEan8("96385074"))
        assertFalse(BarcodeAnalyzer.isValidEan8("96385075")) // Wrong check digit
        assertFalse(BarcodeAnalyzer.isValidEan8("963850"))   // Partial
    }

    @Test
    fun testUpcAValidation_ValidAndInvalid() {
        assertTrue(BarcodeAnalyzer.isValidUpcA("036000291452"))
        assertFalse(BarcodeAnalyzer.isValidUpcA("036000291453")) // Wrong check digit
        assertFalse(BarcodeAnalyzer.isValidUpcA("036000291"))   // Partial
    }

    @Test
    fun testItfValidation_ValidAndInvalid() {
        // ITF requires even number of numeric digits, minimum 6
        assertTrue(BarcodeAnalyzer.isValidItf("123456"))
        assertTrue(BarcodeAnalyzer.isValidItf("12345678"))
        // ITF-14 with valid checksum
        assertTrue(BarcodeAnalyzer.isValidItf("10012345678902"))

        // False positive noise (odd length, <6 digits, or wrong ITF-14 checksum)
        assertFalse(BarcodeAnalyzer.isValidItf("12345"))          // Odd length
        assertFalse(BarcodeAnalyzer.isValidItf("1234"))           // Short noise (<6)
        assertFalse(BarcodeAnalyzer.isValidItf("10012345678909")) // Invalid ITF-14 check digit
    }

    @Test
    fun testCode39Validation_RejectsSingleCharNoise() {
        assertTrue(BarcodeAnalyzer.isValidCode39("AB"))
        assertTrue(BarcodeAnalyzer.isValidCode39("CODE39"))
        assertFalse(BarcodeAnalyzer.isValidCode39("A")) // Single char noise
        assertFalse(BarcodeAnalyzer.isValidCode39(""))
    }

    @Test
    fun testFormatValidation_DispatchesCorrectly() {
        assertTrue(BarcodeAnalyzer.isBarcodeFormatValid(Barcode.FORMAT_EAN_13, "4006381333931"))
        assertFalse(BarcodeAnalyzer.isBarcodeFormatValid(Barcode.FORMAT_EAN_13, "4006381333932"))

        assertTrue(BarcodeAnalyzer.isBarcodeFormatValid(Barcode.FORMAT_QR_CODE, "https://scanbridge.app"))
        assertTrue(BarcodeAnalyzer.isBarcodeFormatValid(Barcode.FORMAT_CODE_128, "SERIAL-9988-XYZ"))
    }
}
