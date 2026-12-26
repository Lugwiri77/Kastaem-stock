package com.kastaem.stock

import com.kastaem.stock.scan.Barcode
import com.kastaem.stock.scan.WedgeBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BarcodeTest {
    /** The same bars as the desktop's lib/barcode.ts (its output, which macOS's barcode reader decoded) */
    @Test
    fun sameAsDesktop() {
        assertEquals("EAN-13", Barcode.encode("5000112637922").kind)
        assertEquals("10100011010100111010011100110010011001001101101010101000010000101000100111010011011001101100101", Barcode.encode("5000112637922").modules)
        assertEquals("UPC-A", Barcode.encode("036000291452").kind)
        assertEquals("10100011010111101010111100011010001101000110101010110110011101001100110101110010011101101100101", Barcode.encode("036000291452").modules)
        assertEquals("EAN-8", Barcode.encode("96385074").kind)
        assertEquals("1010001011010111101111010110111010101001110111001010001001011100101", Barcode.encode("96385074").modules)
        assertEquals("EAN-13", Barcode.encode("2000000000015").kind)
        assertEquals("10100011010001101010011101001110001101010011101010111001011100101110010111001011001101001110101", Barcode.encode("2000000000015").modules)
        assertEquals("Code 128", Barcode.encode("DUKA-42").kind)
        assertEquals("1101001000010110001000110111011101011000111010100011000100110111001100100111011001110010111101010001100011101011", Barcode.encode("DUKA-42").modules)
        assertEquals("Code 128", Barcode.encode("12345678901234").kind)
        assertEquals("1101001110010110011100100010110001110001011011000010100110111101101011001110010001011000111101001001100011101011", Barcode.encode("12345678901234").modules)
        assertEquals("Code 128", Barcode.encode("ab9").kind)
        assertEquals("11010010000100101100001001000011011100101100100001011001100011101011", Barcode.encode("ab9").modules)
    }

    @Test
    fun checkDigits() {
        assertEquals(5, Barcode.checkDigit("200000000001"))
        assertEquals(2, Barcode.checkDigit("500011263792"))
    }

    @Test
    fun wedgeJoinsFastKeys() {
        val w = WedgeBuffer()
        "6161100100011".forEachIndexed { i, c -> w.onChar(c, 1000L + i * 5) }
        assertEquals("6161100100011", w.onTerminator())
        w.onChar('a', 5000)
        assertNull(w.onTerminator())
    }
}
