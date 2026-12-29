package com.inkleaf.reader.data.parser

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Detects character encoding of plain text files (UTF-8, UTF-16 BOM, or GB18030 fallback)
 * and decodes raw bytes without garbling Chinese novels.
 */
object CharsetDetector {
    private val gb18030Charset: Charset by lazy {
        runCatching { Charset.forName("GB18030") }.getOrElse { Charsets.UTF_8 }
    }

    fun detectAndDecode(bytes: ByteArray): Pair<Charset, String> {
        if (bytes.isEmpty()) {
            return Charsets.UTF_8 to ""
        }

        // Check UTF-8 BOM (EF BB BF)
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            return Charsets.UTF_8 to String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }

        // Check UTF-16LE BOM (FF FE)
        if (bytes.size >= 2 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xFE.toByte()
        ) {
            return Charsets.UTF_16LE to String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }

        // Check UTF-16BE BOM (FE FF)
        if (bytes.size >= 2 &&
            bytes[0] == 0xFE.toByte() &&
            bytes[1] == 0xFF.toByte()
        ) {
            return Charsets.UTF_16BE to String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }

        // Validate strict UTF-8 before falling back to GB18030
        if (isValidUtf8(bytes)) {
            return Charsets.UTF_8 to String(bytes, Charsets.UTF_8)
        }

        return gb18030Charset to String(bytes, gb18030Charset)
    }

    fun decode(bytes: ByteArray): String = detectAndDecode(bytes).second

    private fun isValidUtf8(bytes: ByteArray): Boolean {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes))
            true
        } catch (_: Exception) {
            false
        }
    }
}
