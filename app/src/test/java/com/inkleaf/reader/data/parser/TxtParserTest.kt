package com.inkleaf.reader.data.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TxtParserTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val parser = TxtParser()

    @Test
    fun `parses chinese chapters with preamble`() {
        val file = tempFolder.newFile("novel.txt")
        file.writeText(
            """
            书名：山海奇缘
            作者：墨叶

            第一章 山中来客
            清晨雾气弥漫。
            少年沿着山路走去。

            第2章 古寺钟声
            钟声悠扬回荡在山谷。
            """.trimIndent(),
            Charsets.UTF_8
        )

        val chapters = parser.parseChapters(file)
        assertEquals(3, chapters.size)
        assertEquals("前言", chapters[0].title)
        assertEquals("第一章 山中来客", chapters[1].title)
        assertEquals("第2章 古寺钟声", chapters[2].title)

        val ch1Paragraphs = parser.loadChapterParagraphs(file, chapters[1])
        assertEquals(
            listOf("第一章 山中来客", "清晨雾气弥漫。", "少年沿着山路走去。"),
            ch1Paragraphs
        )
    }

    @Test
    fun `parses english chapters`() {
        val file = tempFolder.newFile("english.txt")
        file.writeText(
            """
            Chapter 1: Down the Rabbit-Hole
            Alice was beginning to get very tired.

            Chapter 2: The Pool of Tears
            Curiouser and curiouser!
            """.trimIndent(),
            Charsets.UTF_8
        )

        val chapters = parser.parseChapters(file)
        assertEquals(2, chapters.size)
        assertEquals("Chapter 1: Down the Rabbit-Hole", chapters[0].title)
        assertEquals("Chapter 2: The Pool of Tears", chapters[1].title)
    }

    @Test
    fun `splits unformatted long text into virtual chapters`() {
        val file = tempFolder.newFile("plain.txt")
        val line = "这是一段没有明确章节标题的长文本内容，用于测试虚拟分章逻辑是否正常运行。\n"
        val sb = StringBuilder()
        repeat(400) {
            sb.append(line)
        }
        file.writeText(sb.toString(), Charsets.UTF_8)

        val chapters = parser.parseChapters(file)
        assertTrue(chapters.size >= 2)
        assertEquals("第 1 节", chapters.first().title)
        val firstParagraphs = parser.loadChapterParagraphs(file, chapters.first())
        assertTrue(firstParagraphs.isNotEmpty())
    }
}
