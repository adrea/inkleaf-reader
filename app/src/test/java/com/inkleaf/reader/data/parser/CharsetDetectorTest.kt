package com.inkleaf.reader.data.parser

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.charset.Charset

class CharsetDetectorTest {

    @Test
    fun `decodes utf8 without bom`() {
        val text = "第一章 初入江湖\n天地玄黄。"
        val (charset, decoded) = CharsetDetector.detectAndDecode(text.toByteArray(Charsets.UTF_8))
        assertEquals(Charsets.UTF_8, charset)
        assertEquals(text, decoded)
    }

    @Test
    fun `decodes utf8 with bom and strips bom`() {
        val text = "Hello 墨叶阅读"
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val bytes = bom + text.toByteArray(Charsets.UTF_8)

        val (charset, decoded) = CharsetDetector.detectAndDecode(bytes)
        assertEquals(Charsets.UTF_8, charset)
        assertEquals(text, decoded)
    }

    @Test
    fun `decodes utf16le with bom`() {
        val text = "测试 UTF-16LE 编码"
        val bom = byteArrayOf(0xFF.toByte(), 0xFE.toByte())
        val bytes = bom + text.toByteArray(Charsets.UTF_16LE)

        val (charset, decoded) = CharsetDetector.detectAndDecode(bytes)
        assertEquals(Charsets.UTF_16LE, charset)
        assertEquals(text, decoded)
    }

    @Test
    fun `falls back to gb18030 for chinese gbk bytes`() {
        val gb18030 = Charset.forName("GB18030")
        val text = "第一章 风起青萍之末\n主角推开木门。"
        val bytes = text.toByteArray(gb18030)

        val (charset, decoded) = CharsetDetector.detectAndDecode(bytes)
        assertEquals(gb18030, charset)
        assertEquals(text, decoded)
    }
}
