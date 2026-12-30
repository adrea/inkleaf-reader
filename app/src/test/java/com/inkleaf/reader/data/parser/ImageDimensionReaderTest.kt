package com.inkleaf.reader.data.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream

class ImageDimensionReaderTest {

    @Test
    fun `reads png dimensions from ihdr`() {
        val png = buildPngHeader(720, 4200)
        val dims = ImageDimensionReader.readDimensions(ByteArrayInputStream(png))
        assertEquals(ImageDimensionReader.Dimensions(720, 4200), dims)
    }

    @Test
    fun `reads jpeg dimensions across app0 and sof0 segments`() {
        val jpg = buildJpegHeader(720, 4200, sofMarker = 0xC0)
        val dims = ImageDimensionReader.readDimensions(ByteArrayInputStream(jpg))
        assertEquals(ImageDimensionReader.Dimensions(720, 4200), dims)
    }

    @Test
    fun `reads progressive jpeg dimensions from sof2`() {
        val jpg = buildJpegHeader(1080, 6400, sofMarker = 0xC2)
        val dims = ImageDimensionReader.readDimensions(ByteArrayInputStream(jpg))
        assertEquals(ImageDimensionReader.Dimensions(1080, 6400), dims)
    }

    @Test
    fun `reads gif dimensions`() {
        val gif = byteArrayOf(
            'G'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), '8'.code.toByte(), '9'.code.toByte(), 'a'.code.toByte(),
            0xD0.toByte(), 0x02, // 720 LE
            0x84.toByte(), 0x03, // 900 LE
            0x00, 0x00
        )
        val dims = ImageDimensionReader.readDimensions(ByteArrayInputStream(gif))
        assertEquals(ImageDimensionReader.Dimensions(720, 900), dims)
    }

    @Test
    fun `reads webp vp8x dimensions`() {
        // Width = 800 (799 = 0x00031F), Height = 1200 (1199 = 0x0004AF)
        val webp = byteArrayOf(
            'R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte(),
            0x20, 0x00, 0x00, 0x00,
            'W'.code.toByte(), 'E'.code.toByte(), 'B'.code.toByte(), 'P'.code.toByte(),
            'V'.code.toByte(), 'P'.code.toByte(), '8'.code.toByte(), 'X'.code.toByte(),
            0x0A, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00, // flags
            0x1F, 0x03, 0x00,       // width - 1 (LE 24-bit)
            0xAF.toByte(), 0x04, 0x00 // height - 1 (LE 24-bit)
        )
        val dims = ImageDimensionReader.readDimensions(ByteArrayInputStream(webp))
        assertEquals(ImageDimensionReader.Dimensions(800, 1200), dims)
    }

    @Test
    fun `returns null for invalid or truncated streams`() {
        assertNull(ImageDimensionReader.readDimensions(ByteArrayInputStream(byteArrayOf(1, 2, 3))))
        assertNull(ImageDimensionReader.readDimensions(ByteArrayInputStream(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47))))
    }

    companion object {
        fun buildPngHeader(width: Int, height: Int): ByteArray = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D,
            'I'.code.toByte(), 'H'.code.toByte(), 'D'.code.toByte(), 'R'.code.toByte(),
            ((width ushr 24) and 0xFF).toByte(),
            ((width ushr 16) and 0xFF).toByte(),
            ((width ushr 8) and 0xFF).toByte(),
            (width and 0xFF).toByte(),
            ((height ushr 24) and 0xFF).toByte(),
            ((height ushr 16) and 0xFF).toByte(),
            ((height ushr 8) and 0xFF).toByte(),
            (height and 0xFF).toByte()
        )

        fun buildJpegHeader(width: Int, height: Int, sofMarker: Int = 0xC0): ByteArray = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(),
            // APP0 segment (length = 16 -> 14 payload bytes)
            0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10,
            'J'.code.toByte(), 'F'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 0x00,
            0x01, 0x01, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00,
            // SOF segment (length = 11)
            0xFF.toByte(), sofMarker.toByte(), 0x00, 0x0B,
            0x08, // precision
            ((height ushr 8) and 0xFF).toByte(), (height and 0xFF).toByte(),
            ((width ushr 8) and 0xFF).toByte(), (width and 0xFF).toByte(),
            0x03, 0x01, 0x11, 0x00,
            0xFF.toByte(), 0xD9.toByte()
        )
    }
}
