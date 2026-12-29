package com.inkleaf.reader.data.parser

import com.inkleaf.reader.model.BookFormat
import com.inkleaf.reader.model.ChapterBlock
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class EpubParserTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val parser = EpubParser()

    private val dummyPngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val dummyJpgBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())

    @Test
    fun `parses epub metadata chapters and xhtml paragraphs`() {
        val epubFile = createIllustratedEpub(tempFolder.newFile("sample.epub"))

        val metadata = parser.parseMetadata(epubFile, "fallback")
        assertEquals("Test Epub Book", metadata.title)
        assertEquals("Jane Doe", metadata.author)
        assertEquals(BookFormat.EPUB, metadata.format)
        assertEquals(3, metadata.totalChapters)
        assertNotNull(metadata.coverBytes)
        assertEquals("png", metadata.coverExtension)

        val chapters = parser.parseChapters(epubFile)
        assertEquals(3, chapters.size)
        assertEquals("Cover", chapters[0].title)
        assertEquals("Chapter One", chapters[1].title)
        assertEquals("Chapter Two", chapters[2].title)

        val ch1Paragraphs = parser.loadChapterParagraphs(epubFile, chapters[1])
        assertEquals(
            listOf("Chapter One", "First paragraph of chapter one.", "Second paragraph."),
            ch1Paragraphs
        )
    }

    @Test
    fun `extracts svg cover, figure figcaption, and inline img blocks in document order`() {
        val epubFile = createIllustratedEpub(tempFolder.newFile("illustrated.epub"))
        val chapters = parser.parseChapters(epubFile)

        // Chapter 0: SVG full-page cover illustration
        val coverBlocks = parser.loadChapterBlocks(epubFile, chapters[0])
        assertEquals(1, coverBlocks.size)
        assertEquals(
            ChapterBlock.Image(entryPath = "OEBPS/images/cover.png", caption = null),
            coverBlocks[0]
        )

        // Chapter 1: Heading, paragraph, figure+figcaption, paragraph
        val ch1Blocks = parser.loadChapterBlocks(epubFile, chapters[1])
        assertEquals(4, ch1Blocks.size)
        assertEquals(ChapterBlock.Text("Chapter One", isHeading = true), ch1Blocks[0])
        assertEquals(ChapterBlock.Text("First paragraph of chapter one."), ch1Blocks[1])
        assertEquals(
            ChapterBlock.Image(entryPath = "OEBPS/images/scene 1.jpg", caption = "Morning mist over the hills"),
            ch1Blocks[2]
        )
        assertEquals(ChapterBlock.Text("Second paragraph."), ch1Blocks[3])

        // Chapter 2: Inline img inside paragraph
        val ch2Blocks = parser.loadChapterBlocks(epubFile, chapters[2])
        assertEquals(3, ch2Blocks.size)
        assertEquals(ChapterBlock.Text("Before illustration."), ch2Blocks[0])
        assertEquals(
            ChapterBlock.Image(entryPath = "OEBPS/images/scene 1.jpg", caption = "Castle gate"),
            ch2Blocks[1]
        )
        assertEquals(ChapterBlock.Text("After illustration."), ch2Blocks[2])

        // Image bytes loaded directly from archive
        val loadedCover = parser.loadImageBytes(epubFile, "OEBPS/images/cover.png")
        val loadedScene = parser.loadImageBytes(epubFile, "OEBPS/images/scene 1.jpg")
        assertNotNull(loadedCover)
        assertNotNull(loadedScene)
        assertArrayEquals(dummyPngBytes, loadedCover)
        assertArrayEquals(dummyJpgBytes, loadedScene)
        assertTrue(parser.loadImageBytes(epubFile, "OEBPS/images/missing.png") == null)
        assertTrue(chapters.none { it.isImageComic })
    }

    @Test
    fun `detects fixed layout comic epub and groups spine pages by real toc chapters`() {
        val comicFile = createFixedLayoutComicEpub(
            target = tempFolder.newFile("comic.epub"),
            pageCount = 10,
            tocEntries = listOf(
                1 to "封面",
                3 to "正文",
                10 to "附页"
            )
        )

        val metadata = parser.parseMetadata(comicFile, "fallback")
        assertEquals("Test Comic", metadata.title)
        assertEquals(3, metadata.totalChapters)

        val chapters = parser.parseChapters(comicFile)
        assertEquals(3, chapters.size)
        assertTrue(chapters.all { it.isImageComic })

        assertEquals("封面", chapters[0].title)
        assertEquals(0, chapters[0].startPageIndex)
        assertEquals(2, chapters[0].pageHrefs.size)

        assertEquals("正文", chapters[1].title)
        assertEquals(2, chapters[1].startPageIndex)
        assertEquals(7, chapters[1].pageHrefs.size)

        assertEquals("附页", chapters[2].title)
        assertEquals(9, chapters[2].startPageIndex)
        assertEquals(1, chapters[2].pageHrefs.size)

        val comicPages = parser.loadComicPages(comicFile, chapters)
        assertEquals(10, comicPages.size)
        assertEquals(0, comicPages[0].chapterIndex)
        assertEquals("OEBPS/images/01.png", comicPages[0].entryPath)
        assertEquals(1, comicPages[2].chapterIndex)
        assertEquals("正文", comicPages[2].chapterTitle)
        assertEquals(0, comicPages[2].pageIndexInChapter)
        assertEquals("OEBPS/images/03.png", comicPages[2].entryPath)
        assertEquals(2, comicPages[9].chapterIndex)
        assertEquals("附页", comicPages[9].chapterTitle)

        // Comic pages should suppress page-number alt text as captions
        val blocks = parser.loadChapterBlocks(comicFile, chapters[1])
        assertEquals(7, blocks.size)
        assertTrue(blocks.all { it is ChapterBlock.Image && it.caption == null })
    }

    @Test
    fun `collapses per-page toc entries in fixed layout comic into a single chapter`() {
        val comicFile = createFixedLayoutComicEpub(
            target = tempFolder.newFile("comic_per_page_toc.epub"),
            pageCount = 6,
            tocEntries = (1..6).map { it to "第 $it 页" }
        )

        val chapters = parser.parseChapters(comicFile)
        assertEquals(1, chapters.size)
        assertTrue(chapters[0].isImageComic)
        assertEquals("Test Comic", chapters[0].title)
        assertEquals(6, chapters[0].pageHrefs.size)

        val pages = parser.loadComicPages(comicFile, chapters)
        assertEquals(6, pages.size)
    }

    @Test
    fun `parses real release comic epub when present`() {
        val realComic = File("build/outputs/apk/release/为您服务的租赁女仆.epub")
        if (!realComic.exists()) return

        val metadata = parser.parseMetadata(realComic, realComic.name)
        assertEquals("为您服务的租赁女仆", metadata.title)
        assertEquals(3, metadata.totalChapters)

        val chapters = parser.parseChapters(realComic)
        assertEquals(3, chapters.size)
        assertTrue(chapters.all { it.isImageComic })
        assertEquals(listOf("封面", "正文", "附页"), chapters.map { it.title })

        val comicPages = parser.loadComicPages(realComic, chapters)
        assertEquals(33, comicPages.size)
        assertEquals("OEBPS/images/01.webp", comicPages.first().entryPath)
        assertEquals("OEBPS/images/33.webp", comicPages.last().entryPath)
    }

    private fun createFixedLayoutComicEpub(
        target: File,
        pageCount: Int,
        tocEntries: List<Pair<Int, String>>
    ): File {
        ZipOutputStream(FileOutputStream(target)).use { zip ->
            fun addEntry(name: String, content: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content)
                zip.closeEntry()
            }

            addEntry("mimetype", "application/epub+zip".toByteArray(Charsets.UTF_8))
            addEntry(
                "META-INF/container.xml",
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles>
                    <rootfile full-path="OEBPS/package.opf" media-type="application/oebps-package+xml"/>
                  </rootfiles>
                </container>
                """.trimIndent().toByteArray(Charsets.UTF_8)
            )

            val manifestItems = buildString {
                appendLine("""    <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>""")
                for (i in 1..pageCount) {
                    val num = "%02d".format(i)
                    val coverProp = if (i == 1) """ properties="cover-image"""" else ""
                    appendLine("""    <item id="img$num" href="images/$num.png" media-type="image/png"$coverProp/>""")
                    appendLine("""    <item id="page$num" href="text/page$num.xhtml" media-type="application/xhtml+xml"/>""")
                }
            }
            val spineItems = buildString {
                for (i in 1..pageCount) {
                    val num = "%02d".format(i)
                    appendLine("""    <itemref idref="page$num"/>""")
                }
            }

            addEntry(
                "OEBPS/package.opf",
                """
                |<?xml version="1.0" encoding="UTF-8"?>
                |<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="pub-id">
                |  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                |    <dc:title>Test Comic</dc:title>
                |    <dc:creator>Comic Artist</dc:creator>
                |    <meta property="rendition:layout">pre-paginated</meta>
                |    <meta name="fixed-layout" content="true"/>
                |    <meta name="book-type" content="comic"/>
                |    <meta name="cover" content="img01"/>
                |  </metadata>
                |  <manifest>
                |$manifestItems  </manifest>
                |  <spine>
                |$spineItems  </spine>
                |</package>
                """.trimMargin().toByteArray(Charsets.UTF_8)
            )

            val tocListItems = tocEntries.joinToString("\n") { (pageNum, label) ->
                val num = "%02d".format(pageNum)
                """        <li><a href="text/page$num.xhtml">$label</a></li>"""
            }
            addEntry(
                "OEBPS/nav.xhtml",
                """
                |<?xml version="1.0" encoding="UTF-8"?>
                |<!DOCTYPE html>
                |<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
                |  <head><title>目录</title></head>
                |  <body>
                |    <nav epub:type="toc" id="toc">
                |      <ol>
                |$tocListItems
                |      </ol>
                |    </nav>
                |    <nav epub:type="landmarks" id="landmarks" hidden="">
                |      <ol>
                |        <li><a epub:type="cover" href="text/page01.xhtml">封面</a></li>
                |      </ol>
                |    </nav>
                |  </body>
                |</html>
                """.trimMargin().toByteArray(Charsets.UTF_8)
            )

            for (i in 1..pageCount) {
                val num = "%02d".format(i)
                addEntry("OEBPS/images/$num.png", dummyPngBytes)
                addEntry(
                    "OEBPS/text/page$num.xhtml",
                    """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <html xmlns="http://www.w3.org/1999/xhtml">
                      <head><title>第 $i 页</title></head>
                      <body><div class="page"><img src="../images/$num.png" alt="第 $i 页"/></div></body>
                    </html>
                    """.trimIndent().toByteArray(Charsets.UTF_8)
                )
            }
        }
        return target
    }

    private fun createIllustratedEpub(target: File): File {
        ZipOutputStream(FileOutputStream(target)).use { zip ->
            fun addEntry(name: String, content: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content)
                zip.closeEntry()
            }

            addEntry("mimetype", "application/epub+zip".toByteArray(Charsets.UTF_8))

            addEntry(
                "META-INF/container.xml",
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles>
                    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
                  </rootfiles>
                </container>
                """.trimIndent().toByteArray(Charsets.UTF_8)
            )

            addEntry(
                "OEBPS/content.opf",
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="2.0" unique-identifier="BookId">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:title>Test Epub Book</dc:title>
                    <dc:creator>Jane Doe</dc:creator>
                    <meta name="cover" content="cover-img"/>
                  </metadata>
                  <manifest>
                    <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
                    <item id="cover-img" href="images/cover.png" media-type="image/png"/>
                    <item id="scene-img" href="images/scene%201.jpg" media-type="image/jpeg"/>
                    <item id="ch0" href="Text/cover.xhtml" media-type="application/xhtml+xml"/>
                    <item id="ch1" href="Text/chapter1.xhtml" media-type="application/xhtml+xml"/>
                    <item id="ch2" href="Text/chapter2.xhtml" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine toc="ncx">
                    <itemref idref="ch0"/>
                    <itemref idref="ch1"/>
                    <itemref idref="ch2"/>
                  </spine>
                </package>
                """.trimIndent().toByteArray(Charsets.UTF_8)
            )

            addEntry(
                "OEBPS/toc.ncx",
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
                  <navMap>
                    <navPoint id="navPoint-0" playOrder="1">
                      <navLabel><text>Cover</text></navLabel>
                      <content src="Text/cover.xhtml"/>
                    </navPoint>
                    <navPoint id="navPoint-1" playOrder="2">
                      <navLabel><text>Chapter One</text></navLabel>
                      <content src="Text/chapter1.xhtml"/>
                    </navPoint>
                    <navPoint id="navPoint-2" playOrder="3">
                      <navLabel><text>Chapter Two</text></navLabel>
                      <content src="Text/chapter2.xhtml#sec1"/>
                    </navPoint>
                  </navMap>
                </ncx>
                """.trimIndent().toByteArray(Charsets.UTF_8)
            )

            addEntry(
                "OEBPS/Text/cover.xhtml",
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <html xmlns="http://www.w3.org/1999/xhtml" xmlns:xlink="http://www.w3.org/1999/xlink">
                  <head><title>Cover</title></head>
                  <body>
                    <svg viewBox="0 0 600 800">
                      <image width="600" height="800" xlink:href="../images/cover.png"/>
                    </svg>
                  </body>
                </html>
                """.trimIndent().toByteArray(Charsets.UTF_8)
            )

            addEntry(
                "OEBPS/Text/chapter1.xhtml",
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <html xmlns="http://www.w3.org/1999/xhtml">
                  <head><title>Chapter One</title></head>
                  <body>
                    <h1>Chapter One</h1>
                    <p>First paragraph of chapter one.</p>
                    <figure>
                      <img src="../images/scene%201.jpg" alt="scene 1.jpg"/>
                      <figcaption>Morning mist over the hills</figcaption>
                    </figure>
                    <p>Second paragraph.</p>
                  </body>
                </html>
                """.trimIndent().toByteArray(Charsets.UTF_8)
            )

            addEntry(
                "OEBPS/Text/chapter2.xhtml",
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <html xmlns="http://www.w3.org/1999/xhtml">
                  <head><title>Chapter Two</title></head>
                  <body>
                    <p>Before illustration.<img src="../images/scene%201.jpg" alt="Castle gate"/>After illustration.</p>
                  </body>
                </html>
                """.trimIndent().toByteArray(Charsets.UTF_8)
            )

            addEntry("OEBPS/images/cover.png", dummyPngBytes)
            addEntry("OEBPS/images/scene 1.jpg", dummyJpgBytes)
        }
        return target
    }
}
