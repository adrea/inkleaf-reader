package com.inkleaf.reader.data.parser

import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import kotlin.math.abs

/**
 * Pure-JVM image dimension reader supporting JPEG, PNG, WebP (VP8/VP8L/VP8X), GIF, and BMP
 * by inspecting only header bytes without decoding pixel data.
 */
object ImageDimensionReader {

    data class Dimensions(val width: Int, val height: Int)

    fun readDimensions(input: InputStream): Dimensions? {
        return runCatching {
            val stream = BufferedInputStream(input, 8192)
            val header = ByteArray(12)
            if (!readFully(stream, header, 0, 12)) return null

            when {
                // PNG: 89 50 4E 47 0D 0A 1A 0A
                isPng(header) -> readPng(stream)
                // JPEG: FF D8
                isJpeg(header) -> readJpeg(header, stream)
                // GIF: GIF87a / GIF89a
                isGif(header) -> readGif(header)
                // WebP: RIFF....WEBP
                isWebp(header) -> readWebp(stream)
                // BMP: BM
                isBmp(header) -> readBmp(stream)
                else -> null
            }
        }.getOrNull()?.takeIf { it.width > 0 && it.height > 0 }
    }

    private fun isPng(h: ByteArray): Boolean =
        h[0] == 0x89.toByte() && h[1] == 0x50.toByte() && h[2] == 0x4E.toByte() && h[3] == 0x47.toByte() &&
            h[4] == 0x0D.toByte() && h[5] == 0x0A.toByte() && h[6] == 0x1A.toByte() && h[7] == 0x0A.toByte()

    private fun isJpeg(h: ByteArray): Boolean =
        (h[0].toInt() and 0xFF) == 0xFF && (h[1].toInt() and 0xFF) == 0xD8

    private fun isGif(h: ByteArray): Boolean =
        h[0] == 'G'.code.toByte() && h[1] == 'I'.code.toByte() && h[2] == 'F'.code.toByte()

    private fun isWebp(h: ByteArray): Boolean =
        h[0] == 'R'.code.toByte() && h[1] == 'I'.code.toByte() && h[2] == 'F'.code.toByte() && h[3] == 'F'.code.toByte() &&
            h[8] == 'W'.code.toByte() && h[9] == 'E'.code.toByte() && h[10] == 'B'.code.toByte() && h[11] == 'P'.code.toByte()

    private fun isBmp(h: ByteArray): Boolean =
        h[0] == 'B'.code.toByte() && h[1] == 'M'.code.toByte()

    private fun readPng(stream: InputStream): Dimensions? {
        // Already read 12 bytes (8-byte signature + 4-byte IHDR length).
        // Next 4 bytes = "IHDR", followed by 4-byte width, 4-byte height.
        val rest = ByteArray(12)
        if (!readFully(stream, rest, 0, 12)) return null
        val width = readIntBE(rest, 4)
        val height = readIntBE(rest, 8)
        return Dimensions(width, height)
    }

    private fun readGif(header: ByteArray): Dimensions {
        val width = readUShortLE(header, 6)
        val height = readUShortLE(header, 8)
        return Dimensions(width, height)
    }

    private fun readBmp(stream: InputStream): Dimensions? {
        // Already read 12 bytes; width is at offset 18..21, height at 22..25
        val rest = ByteArray(14)
        if (!readFully(stream, rest, 0, 14)) return null
        val width = readIntLE(rest, 6)
        val height = abs(readIntLE(rest, 10))
        return Dimensions(width, height)
    }

    private fun readWebp(stream: InputStream): Dimensions? {
        val chunkHeader = ByteArray(18)
        if (!readFully(stream, chunkHeader, 0, 18)) return null
        val tag = String(chunkHeader, 0, 4, Charsets.US_ASCII)
        return when (tag) {
            "VP8 " -> {
                // Frame tag starts at chunkHeader[8]; dimensions at chunkHeader[14..17]
                val width = readUShortLE(chunkHeader, 14) and 0x3FFF
                val height = readUShortLE(chunkHeader, 16) and 0x3FFF
                Dimensions(width, height)
            }
            "VP8L" -> {
                // Signature 0x2F at chunkHeader[8]; 4-byte packed size at chunkHeader[9..12]
                if ((chunkHeader[8].toInt() and 0xFF) != 0x2F) return null
                val bits = readIntLE(chunkHeader, 9)
                val width = (bits and 0x3FFF) + 1
                val height = ((bits ushr 14) and 0x3FFF) + 1
                Dimensions(width, height)
            }
            "VP8X" -> {
                // 24-bit (width - 1) at chunkHeader[12..14], (height - 1) at chunkHeader[15..17]
                val width = readUInt24LE(chunkHeader, 12) + 1
                val height = readUInt24LE(chunkHeader, 15) + 1
                Dimensions(width, height)
            }
            else -> null
        }
    }

    private fun readJpeg(header: ByteArray, stream: InputStream): Dimensions? {
        // Combine bytes 2..11 already read from header with the remainder of stream
        val reader = PrefixedByteReader(header, startIndex = 2, stream = stream)

        while (true) {
            var b = reader.readByte()
            if (b == -1) return null
            while (b != 0xFF) {
                b = reader.readByte()
                if (b == -1) return null
            }
            var marker = reader.readByte()
            while (marker == 0xFF) {
                marker = reader.readByte()
            }
            if (marker == -1) return null

            // Standalone markers without length
            if (marker == 0x00 || marker == 0x01 || marker in 0xD0..0xD8) {
                continue
            }
            // Start of Scan (0xDA) or End of Image (0xD9) -> no SOF found before image data
            if (marker == 0xD9 || marker == 0xDA) {
                return null
            }

            val hi = reader.readByte()
            val lo = reader.readByte()
            if (hi == -1 || lo == -1) return null
            val segmentLength = (hi shl 8) or lo
            if (segmentLength < 2) return null

            if (isSofMarker(marker)) {
                if (segmentLength < 7) return null
                // Precision (1 byte), Height (2 bytes BE), Width (2 bytes BE)
                if (reader.readByte() == -1) return null
                val hHi = reader.readByte()
                val hLo = reader.readByte()
                val wHi = reader.readByte()
                val wLo = reader.readByte()
                if (hHi == -1 || hLo == -1 || wHi == -1 || wLo == -1) return null
                val height = (hHi shl 8) or hLo
                val width = (wHi shl 8) or wLo
                return Dimensions(width, height)
            } else {
                if (!reader.skipFully(segmentLength - 2)) return null
            }
        }
    }

    private fun isSofMarker(marker: Int): Boolean {
        return marker in 0xC0..0xC3 ||
            marker in 0xC5..0xC7 ||
            marker in 0xC9..0xCB ||
            marker in 0xCD..0xCF
    }

    private class PrefixedByteReader(
        private val prefix: ByteArray,
        startIndex: Int,
        private val stream: InputStream
    ) {
        private var pos = startIndex

        fun readByte(): Int {
            return if (pos < prefix.size) {
                prefix[pos++].toInt() and 0xFF
            } else {
                stream.read()
            }
        }

        fun skipFully(count: Int): Boolean {
            var remaining = count
            while (remaining > 0 && pos < prefix.size) {
                pos++
                remaining--
            }
            while (remaining > 0) {
                val skipped = try {
                    stream.skip(remaining.toLong())
                } catch (_: IOException) {
                    return false
                }
                if (skipped > 0) {
                    remaining -= skipped.toInt()
                } else {
                    if (stream.read() == -1) return false
                    remaining--
                }
            }
            return true
        }
    }

    private fun readFully(stream: InputStream, buf: ByteArray, offset: Int, length: Int): Boolean {
        var total = 0
        while (total < length) {
            val read = stream.read(buf, offset + total, length - total)
            if (read <= 0) return false
            total += read
        }
        return true
    }

    private fun readIntBE(b: ByteArray, offset: Int): Int =
        ((b[offset].toInt() and 0xFF) shl 24) or
            ((b[offset + 1].toInt() and 0xFF) shl 16) or
            ((b[offset + 2].toInt() and 0xFF) shl 8) or
            (b[offset + 3].toInt() and 0xFF)

    private fun readIntLE(b: ByteArray, offset: Int): Int =
        (b[offset].toInt() and 0xFF) or
            ((b[offset + 1].toInt() and 0xFF) shl 8) or
            ((b[offset + 2].toInt() and 0xFF) shl 16) or
            ((b[offset + 3].toInt() and 0xFF) shl 24)

    private fun readUShortLE(b: ByteArray, offset: Int): Int =
        (b[offset].toInt() and 0xFF) or ((b[offset + 1].toInt() and 0xFF) shl 8)

    private fun readUInt24LE(b: ByteArray, offset: Int): Int =
        (b[offset].toInt() and 0xFF) or
            ((b[offset + 1].toInt() and 0xFF) shl 8) or
            ((b[offset + 2].toInt() and 0xFF) shl 16)
}
