package com.inkleaf.reader.data.parser

import com.inkleaf.reader.model.BookFormat
import com.inkleaf.reader.model.ChapterBlock
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun `detects untagged chapter-bundled webtoon epub and slices tall strips evenly`() {
        val webtoonFile = createLegadoWebtoonEpub(tempFolder.newFile("webtoon.epub"))

        val metadata = parser.parseMetadata(webtoonFile, "fallback")
        assertEquals("Webtoon Sample", metadata.title)
        assertEquals(3, metadata.totalChapters) // cover + ch1 + ch2 (empty intro skipped)

        val chapters = parser.parseChapters(webtoonFile)
        assertEquals(3, chapters.size)
        assertTrue(chapters.all { it.isImageComic })
        assertEquals(listOf("封面", "第1話", "第2話"), chapters.map { it.title })

        val pages = parser.loadComicPages(webtoonFile, chapters)
        assertTrue(EpubParser.isWebtoonComic(pages))

        // Cover (300x420) stays untiled (1 page)
        val coverPages = pages.filter { it.chapterIndex == 0 }
        assertEquals(1, coverPages.size)
        assertFalse(coverPages[0].hasCropRegion)
        assertEquals(300, coverPages[0].displayWidth)
        assertEquals(420, coverPages[0].displayHeight)

        // Chapter 1: 5 tall 720x4200 strips -> 5 * 3 = 15 tiles of 720x1400, plus 720x5 seam sliver skipped
        val ch1Pages = pages.filter { it.chapterIndex == 1 }
        assertEquals(15, ch1Pages.size)
        assertTrue(ch1Pages.all { it.hasCropRegion && it.displayWidth == 720 && it.displayHeight == 1400 })
        assertEquals(listOf(0, 1400, 2800), ch1Pages.take(3).map { it.cropTopPx })

        // Chapter 2: 5 tall 720x4200 strips -> 15 tiles + 1 normal 720x1175 image -> 16 pages
        val ch2Pages = pages.filter { it.chapterIndex == 2 }
        assertEquals(16, ch2Pages.size)
        assertFalse(ch2Pages.last().hasCropRegion)
        assertEquals(1175, ch2Pages.last().displayHeight)
    }

    @Test
    fun `does not misclassify illustrated text novel as comic`() {
        val novelFile = createIllustratedTextNovelEpub(tempFolder.newFile("light_novel.epub"))
        val chapters = parser.parseChapters(novelFile)
        assertEquals(6, chapters.size)
        assertTrue(chapters.none { it.isImageComic })
    }

    @Test
    fun `parses real webtoon epub 蝴蝶之梦 when present`() {
        val realWebtoon = listOf(
            File("../蝴蝶之梦.epub"),
            File("蝴蝶之梦.epub")
        ).firstOrNull { it.exists() } ?: return

        val metadata = parser.parseMetadata(realWebtoon, realWebtoon.name)
        assertEquals("蝴蝶之梦", metadata.title)
        assertNotNull(metadata.coverBytes)
        assertEquals(27, metadata.totalChapters) // 封面 + 第1話..第1季 最終話 (empty intro skipped)

        val chapters = parser.parseChapters(realWebtoon)
        assertEquals(27, chapters.size)
        assertTrue(chapters.all { it.isImageComic })
        assertEquals("封面", chapters.first().title)
        assertEquals("第1話", chapters[1].title)

        val pages = parser.loadComicPages(realWebtoon, chapters)
        assertTrue(pages.size > 540)
        assertTrue(EpubParser.isWebtoonComic(pages))

        // Every chapter should have at least one renderable page
        for (chapter in chapters) {
            assertTrue(
                "Chapter ${chapter.title} should have pages",
                pages.any { it.chapterIndex == chapter.index }
            )
        }

        // Every tile should stay safely within GPU texture height bounds and skip <=16px degenerate slivers
        assertTrue(pages.all { it.displayHeight in 17..2048 })
    }

    private fun createLegadoWebtoonEpub(target: File): File {
        val coverJpg = ImageDimensionReaderTest.buildJpegHeader(300, 420)
        val tallStripJpg = ImageDimensionReaderTest.buildJpegHeader(720, 4200)
        val normalStripJpg = ImageDimensionReaderTest.buildJpegHeader(720, 1175)
        val seamSliverJpg = ImageDimensionReaderTest.buildJpegHeader(720, 5)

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
                <package version="2.0" unique-identifier="book-id" xmlns="http://www.idpf.org/2007/opf" xmlns:dc="http://purl.org/dc/elements/1.1/">
                  <metadata>
                    <dc:title>Webtoon Sample</dc:title>
                    <dc:creator> </dc:creator>
                    <meta name="cover" content="cover"/>
                  </metadata>
                  <manifest>
                    <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
                    <item id="cover" href="Images/cover.jpg" media-type="image/jpeg"/>
                    <item id="tall1" href="Images/tall1.jpg" media-type="image/jpeg"/>
                    <item id="tall2" href="Images/tall2.jpg" media-type="image/jpeg"/>
                    <item id="tall3" href="Images/tall3.jpg" media-type="image/jpeg"/>
                    <item id="tall4" href="Images/tall4.jpg" media-type="image/jpeg"/>
                    <item id="tall5" href="Images/tall5.jpg" media-type="image/jpeg"/>
                    <item id="normal" href="Images/normal.jpg" media-type="image/jpeg"/>
                    <item id="sliver" href="Images/sliver.jpg" media-type="image/jpeg"/>
                    <item id="item_cover" href="Text/cover.html" media-type="application/xhtml+xml"/>
                    <item id="intro" href="Text/intro.html" media-type="application/xhtml+xml"/>
                    <item id="ch0" href="Text/chapter_0.html" media-type="application/xhtml+xml"/>
                    <item id="ch1" href="Text/chapter_1.html" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine toc="ncx">
                    <itemref idref="item_cover"/>
                    <itemref idref="intro"/>
                    <itemref idref="ch0"/>
                    <itemref idref="ch1"/>
                  </spine>
                </package>
                """.trimIndent().toByteArray(Charsets.UTF_8)
            )
            addEntry(
                "OEBPS/toc.ncx",
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <ncx version="2005-1" xmlns="http://www.daisy.org/z3986/2005/ncx/">
                  <navMap>
                    <navPoint id="n1" playOrder="1"><navLabel><text>封面</text></navLabel><content src="Text/cover.html"/></navPoint>
                    <navPoint id="n2" playOrder="2"><navLabel><text>内容简介</text></navLabel><content src="Text/intro.html"/></navPoint>
                    <navPoint id="n3" playOrder="3"><navLabel><text>第1話</text></navLabel><content src="Text/chapter_0.html"/></navPoint>
                    <navPoint id="n4" playOrder="4"><navLabel><text>第2話</text></navLabel><content src="Text/chapter_1.html"/></navPoint>
                  </navMap>
                </ncx>
                """.trimIndent().toByteArray(Charsets.UTF_8)
            )
            addEntry("OEBPS/Images/cover.jpg", coverJpg)
            for (i in 1..5) {
                addEntry("OEBPS/Images/tall$i.jpg", tallStripJpg)
            }
            addEntry("OEBPS/Images/normal.jpg", normalStripJpg)
            addEntry("OEBPS/Images/sliver.jpg", seamSliverJpg)
            addEntry(
                "OEBPS/Text/cover.html",
                """<html><body><div class="pic"><img src="../Images/cover.jpg"/></div><h1>Webtoon Sample</h1><div>/ 著</div></body></html>"""
                    .toByteArray(Charsets.UTF_8)
            )
            addEntry(
                "OEBPS/Text/intro.html",
                """<html><body><h1 class="head">内容简介</h1></body></html>""".toByteArray(Charsets.UTF_8)
            )
            addEntry(
                "OEBPS/Text/chapter_0.html",
                """
                <html><body>
                  <h2 class="head">第1話</h2>
                  <div class="duokan-image-single"><img src="../Images/tall1.jpg"/></div>
                  <div class="duokan-image-single"><img src="../Images/sliver.jpg"/></div>
                  <div class="duokan-image-single"><img src="../Images/tall2.jpg"/></div>
                  <div class="duokan-image-single"><img src="../Images/tall3.jpg"/></div>
                  <div class="duokan-image-single"><img src="../Images/tall4.jpg"/></div>
                  <div class="duokan-image-single"><img src="../Images/tall5.jpg"/></div>
                </body></html>
                """.trimIndent().toByteArray(Charsets.UTF_8)
            )
            addEntry(
                "OEBPS/Text/chapter_1.html",
                """
                <html><body>
                  <h2 class="head">第2話</h2>
                  <div class="duokan-image-single"><img src="../Images/tall1.jpg"/></div>
                  <div class="duokan-image-single"><img src="../Images/tall2.jpg"/></div>
                  <div class="duokan-image-single"><img src="../Images/tall3.jpg"/></div>
                  <div class="duokan-image-single"><img src="../Images/tall4.jpg"/></div>
                  <div class="duokan-image-single"><img src="../Images/tall5.jpg"/></div>
                  <div class="duokan-image-single"><img src="../Images/normal.jpg"/></div>
                </body></html>
                """.trimIndent().toByteArray(Charsets.UTF_8)
            )
        }
        return target
    }

    private fun createIllustratedTextNovelEpub(target: File): File {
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
            val manifest = buildString {
                appendLine("""<item id="img1" href="Images/art.jpg" media-type="image/jpeg"/>""")
                for (i in 1..6) {
                    appendLine("""<item id="ch$i" href="Text/ch$i.html" media-type="application/xhtml+xml"/>""")
                }
            }
            val spine = (1..6).joinToString("\n") { """<itemref idref="ch$it"/>""" }
            addEntry(
                "OEBPS/content.opf",
                """
                <package version="2.0" xmlns="http://www.idpf.org/2007/opf" xmlns:dc="http://purl.org/dc/elements/1.1/">
                  <metadata><dc:title>Light Novel</dc:title><dc:creator>Author</dc:creator></metadata>
                  <manifest>$manifest</manifest>
                  <spine>$spine</spine>
                </package>
                """.trimIndent().toByteArray(Charsets.UTF_8)
            )
            addEntry("OEBPS/Images/art.jpg", ImageDimensionReaderTest.buildJpegHeader(800, 1200))
            val prose = "这是一段轻小说正文内容，描述了主角在清晨走进森林的经过。".repeat(20)
            for (i in 1..6) {
                addEntry(
                    "OEBPS/Text/ch$i.html",
                    """
                    <html><body>
                      <h2>第${i}章</h2>
                      <p>$prose</p>
                      <div><img src="../Images/art.jpg"/></div>
                      <p>$prose</p>
                      <div><img src="../Images/art.jpg"/></div>
                    </body></html>
                    """.trimIndent().toByteArray(Charsets.UTF_8)
                )
            }
        }
        return target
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
