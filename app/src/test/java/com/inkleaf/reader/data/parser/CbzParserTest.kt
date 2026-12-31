package com.inkleaf.reader.data.parser

import com.inkleaf.reader.model.BookFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class CbzParserTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val parser = CbzParser()
    private val facade = BookParserFacade()

    @Test
    fun detectsCbzAndZipComicsWhileRejectingNonComicZip() {
        val cbzFile = createZip(
            "sample.cbz",
            mapOf("001.png" to createPngHeader(800, 1200))
        )
        val zipComic = createZip(
            "sample.zip",
            mapOf("folder/page1.png" to createPngHeader(800, 1200))
        )
        val plainZip = createZip(
            "docs.zip",
            mapOf("readme.txt" to "hello".toByteArray())
        )
        val epubZip = createZip(
            "book.epub",
            mapOf(
                "META-INF/container.xml" to "<container/>".toByteArray(),
                "OEBPS/cover.png" to createPngHeader(800, 1200)
            )
        )

        assertEquals(BookFormat.CBZ, facade.detectFormat(cbzFile, "sample.cbz"))
        assertEquals(BookFormat.CBZ, facade.detectFormat(zipComic, "sample.zip"))
        assertNull(facade.detectFormat(plainZip, "docs.zip"))
        assertEquals(BookFormat.EPUB, facade.detectFormat(epubZip, "book.epub"))
    }

    @Test
    fun sortsImagesNaturallyAndFiltersMacOsJunk() {
        val png = createPngHeader(800, 1200)
        val cbzFile = createZip(
            "natural.cbz",
            mapOf(
                "__MACOSX/._1.png" to png,
                ".DS_Store" to byteArrayOf(1, 2, 3),
                "notes.txt" to "ignore me".toByteArray(),
                "page10.png" to png,
                "page2.png" to png,
                "page1.png" to png
            )
        )

        val chapters = parser.parseChapters(cbzFile)
        assertEquals(1, chapters.size)
        assertTrue(chapters.first().isImageComic)
        assertEquals(listOf("page1.png", "page2.png", "page10.png"), chapters.first().pageHrefs)
    }

    @Test
    fun groupsSubfoldersIntoChaptersAndStripsSharedWrapperFolder() {
        val png = createPngHeader(800, 1200)
        val cbzFile = createZip(
            "series.zip",
            mapOf(
                "MyManga/Ch10/001.png" to png,
                "MyManga/Ch2/002.png" to png,
                "MyManga/Ch2/001.png" to png,
                "MyManga/Ch1/001.png" to png
            )
        )

        val chapters = parser.parseChapters(cbzFile)
        assertEquals(3, chapters.size)
        assertEquals(listOf("Ch1", "Ch2", "Ch10"), chapters.map { it.title })
        assertEquals(listOf("MyManga/Ch2/001.png", "MyManga/Ch2/002.png"), chapters[1].pageHrefs)

        val pages = parser.loadComicPages(cbzFile, chapters)
        assertEquals(4, pages.size)
        assertEquals(0, pages[0].chapterIndex)
        assertEquals(1, pages[1].chapterIndex)
        assertEquals(1, pages[2].chapterIndex)
        assertEquals(2, pages[3].chapterIndex)
    }

    @Test
    fun parsesComicInfoMetadataAndPrefersCoverImage() {
        val coverPng = createPngHeader(600, 900)
        val pagePng = createPngHeader(800, 1200)
        val comicInfoXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <ComicInfo>
              <Series>墨叶漫记</Series>
              <Number>3</Number>
              <Title>雪夜行</Title>
              <Writer>测试作者</Writer>
            </ComicInfo>
        """.trimIndent().toByteArray()

        val cbzFile = createZip(
            "fallback_name.cbz",
            mapOf(
                "ComicInfo.xml" to comicInfoXml,
                "000_cover.png" to coverPng,
                "001.png" to pagePng
            )
        )

        val metadata = parser.parseMetadata(cbzFile, "fallback_name.cbz")
        assertEquals("墨叶漫记 #3 - 雪夜行", metadata.title)
        assertEquals("测试作者", metadata.author)
        assertEquals("png", metadata.coverExtension)
        assertNotNull(metadata.coverBytes)
        assertEquals(coverPng.size, metadata.coverBytes!!.size)
    }

    @Test
    fun tilesLongWebtoonStripsAndSkipsDegenerateSeamSlivers() {
        val tallStrip = createPngHeader(720, 4200)
        val seamSliver = createPngHeader(720, 5)
        val cbzFile = createZip(
            "webtoon.cbz",
            mapOf(
                "001.png" to tallStrip,
                "002.png" to seamSliver,
                "003.png" to tallStrip,
                "004.png" to tallStrip
            )
        )

        val chapters = parser.parseChapters(cbzFile)
        val pages = parser.loadComicPages(cbzFile, chapters)

        assertTrue("Expected tall webtoon strips to be tiled", pages.size >= 9)
        assertTrue("Expected seam sliver to be filtered out", pages.none { it.entryPath == "002.png" })
        assertTrue("Expected webtoon detection to return true", EpubParser.isWebtoonComic(pages))
    }

    private fun createZip(fileName: String, entries: Map<String, ByteArray>): File {
        val file = File(tempFolder.root, fileName)
        ZipOutputStream(file.outputStream()).use { zos ->
            for ((name, bytes) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return file
    }

    /**
     * Minimal valid PNG signature + IHDR chunk containing the given width/height for ImageDimensionReader.
     */
    private fun createPngHeader(width: Int, height: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        out.write(ByteBuffer.allocate(4).putInt(13).array())
        out.write("IHDR".toByteArray(Charsets.US_ASCII))
        out.write(ByteBuffer.allocate(8).putInt(width).putInt(height).array())
        out.write(byteArrayOf(8, 2, 0, 0, 0)) // bit depth, color type, compression, filter, interlace
        out.write(ByteArray(4)) // dummy CRC
        return out.toByteArray()
    }
}
