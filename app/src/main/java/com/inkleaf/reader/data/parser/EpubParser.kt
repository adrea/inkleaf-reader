package com.inkleaf.reader.data.parser

import com.inkleaf.reader.model.BookChapter
import com.inkleaf.reader.model.BookFormat
import com.inkleaf.reader.model.ChapterBlock
import com.inkleaf.reader.model.ComicPage
import com.inkleaf.reader.model.ParsedBookMetadata
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.w3c.dom.Document
import java.io.File
import java.io.InputStream
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Pure JVM parser for EPUB 2 and EPUB 3 archives using ZipFile, DOM XML, and Jsoup.
 * Supports extracting both structured text paragraphs/headings and embedded illustrations.
 */
class EpubParser {
    private data class ManifestItem(
        val id: String,
        val path: String,
        val mediaType: String,
        val properties: String
    )

    private data class OpfPackage(
        val title: String,
        val author: String,
        val manifestById: Map<String, ManifestItem>,
        val spineIds: List<String>,
        val spineTocId: String?,
        val coverId: String?,
        val isFixedLayout: Boolean = false
    )

    fun parseMetadata(file: File, fallbackTitle: String): ParsedBookMetadata {
        ZipFile(file).use { zip ->
            val opfPath = findOpfPath(zip)
                ?: throw IllegalArgumentException("无效的 EPUB 文件：缺少 container.xml 或 rootfile")
            val opf = parseOpf(zip, opfPath)

            val coverItem = findCoverItem(opf)
            val coverBytes = coverItem?.let { readEntryBytes(zip, it.path) }
            val coverExt = coverItem?.path?.substringAfterLast('.', "jpg")
                ?.lowercase(Locale.ROOT)
                ?.takeIf { it in setOf("jpg", "jpeg", "png", "webp", "gif") }

            val cleanFallback = fallbackTitle.removeSuffix(".epub").removeSuffix(".EPUB")
            val finalTitle = opf.title.ifBlank { cleanFallback.ifBlank { "未命名书籍" } }
            val finalAuthor = opf.author.ifBlank { "未知作者" }

            val spineItems = opf.spineIds.mapNotNull { opf.manifestById[it] }
            val totalChapters = if (detectComicBook(zip, opf, spineItems)) {
                buildComicChapters(zip, opf, spineItems).size
            } else {
                spineItems.size
            }.coerceAtLeast(1)

            return ParsedBookMetadata(
                title = finalTitle,
                author = finalAuthor,
                format = BookFormat.EPUB,
                totalChapters = totalChapters,
                coverBytes = coverBytes,
                coverExtension = coverExt
            )
        }
    }

    fun parseChapters(file: File): List<BookChapter> {
        ZipFile(file).use { zip ->
            val opfPath = findOpfPath(zip) ?: return emptyList()
            val opf = parseOpf(zip, opfPath)
            val spineItems = opf.spineIds.mapNotNull { opf.manifestById[it] }
            if (spineItems.isEmpty()) return emptyList()

            if (detectComicBook(zip, opf, spineItems)) {
                return buildComicChapters(zip, opf, spineItems)
            }

            val tocTitles = parseTocTitles(zip, opf)

            val chapters = mutableListOf<BookChapter>()
            spineItems.forEach { item ->
                val tocTitle = tocTitles[item.path]
                val resolvedTitle = tocTitle
                    ?: extractTitleFromXhtml(zip, item.path)
                    ?: "第 ${chapters.size + 1} 章"

                chapters.add(
                    BookChapter(
                        index = chapters.size,
                        title = resolvedTitle,
                        href = item.path
                    )
                )
            }
            return chapters
        }
    }

    fun loadComicPages(file: File, chapters: List<BookChapter>): List<ComicPage> {
        if (chapters.isEmpty()) return emptyList()
        ZipFile(file).use { zip ->
            val pages = mutableListOf<ComicPage>()
            val dimensionCache = mutableMapOf<String, ImageDimensionReader.Dimensions?>()

            for (chapter in chapters) {
                val hrefs = chapter.pageHrefs.ifEmpty { listOfNotNull(chapter.href) }
                var pageIndexInChapter = 0
                for (href in hrefs) {
                    val blocks = extractBlocksFromEntry(
                        zip = zip,
                        href = href,
                        suppressImageCaptions = true
                    )
                    blocks.filterIsInstance<ChapterBlock.Image>().forEach { image ->
                        val dims = dimensionCache.getOrPut(image.entryPath) {
                            readImageDimensions(zip, image.entryPath)
                        }
                        if (dims != null && isDegenerateSeamSliver(dims)) {
                            return@forEach
                        }
                        val slices = computeVerticalTileSlices(dims)
                        for ((cropTop, cropHeight) in slices) {
                            pages.add(
                                ComicPage(
                                    globalPageIndex = pages.size,
                                    chapterIndex = chapter.index,
                                    chapterTitle = chapter.title,
                                    pageIndexInChapter = pageIndexInChapter++,
                                    entryPath = image.entryPath,
                                    imageWidth = dims?.width ?: 0,
                                    imageHeight = dims?.height ?: 0,
                                    cropTopPx = cropTop,
                                    cropHeightPx = cropHeight
                                )
                            )
                        }
                    }
                }
            }
            return pages
        }
    }

    private fun readImageDimensions(zip: ZipFile, entryPath: String): ImageDimensionReader.Dimensions? {
        val entry = zip.getEntry(entryPath)
            ?: zip.entries().asSequence().firstOrNull { it.name.equals(entryPath, ignoreCase = true) }
            ?: return null
        return runCatching {
            zip.getInputStream(entry).use { ImageDimensionReader.readDimensions(it) }
        }.getOrNull()
    }

    /**
     * Filters out tiny solid-color seam artifacts (e.g. 720x1, 720x5, 720x14)
     * left over when webtoon strips are sliced at fixed pixel intervals.
     */
    internal fun isDegenerateSeamSliver(dims: ImageDimensionReader.Dimensions): Boolean {
        return dims.height in 1..MAX_DEGENERATE_SLIVER_HEIGHT_PX &&
            dims.width >= dims.height * DEGENERATE_SLIVER_MIN_ASPECT_RATIO
    }

    /**
     * Splits tall vertical webtoon strips (e.g. 720x4200) evenly into GPU-safe,
     * screen-friendly vertical tiles so they decode at full sharpness without
     * exceeding Android's GL_MAX_TEXTURE_SIZE or shrinking to tiny ribbons.
     * Standard manga/book pages remain untouched as a single (0, 0) full-image entry.
     */
    internal fun computeVerticalTileSlices(dims: ImageDimensionReader.Dimensions?): List<Pair<Int, Int>> {
        if (dims == null || dims.width <= 0 || dims.height <= 0) {
            return listOf(0 to 0)
        }
        val aspectHeightToWidth = dims.height.toFloat() / dims.width.toFloat()
        val maxTileHeight = minOf(
            MAX_WEBTOON_TILE_HEIGHT_PX,
            (dims.width * WEBTOON_TILE_TARGET_RATIO).toInt().coerceAtLeast(MIN_WEBTOON_TILE_HEIGHT_PX)
        )
        if (aspectHeightToWidth <= WEBTOON_TALL_STRIP_RATIO || dims.height <= maxTileHeight) {
            return listOf(0 to 0)
        }

        val tileCount = ((dims.height + maxTileHeight - 1) / maxTileHeight).coerceAtLeast(2)
        val baseTileHeight = (dims.height + tileCount - 1) / tileCount
        val slices = ArrayList<Pair<Int, Int>>(tileCount)
        var top = 0
        while (top < dims.height) {
            val h = minOf(baseTileHeight, dims.height - top)
            if (h > 0) {
                slices.add(top to h)
            }
            top += h
        }
        return slices.ifEmpty { listOf(0 to 0) }
    }

    fun loadChapterParagraphs(file: File, chapter: BookChapter): List<String> {
        return loadChapterBlocks(file, chapter)
            .filterIsInstance<ChapterBlock.Text>()
            .map { it.text }
    }

    fun loadChapterBlocks(file: File, chapter: BookChapter): List<ChapterBlock> {
        val hrefs = chapter.pageHrefs.ifEmpty {
            listOfNotNull(chapter.href)
        }
        if (hrefs.isEmpty()) return listOf(ChapterBlock.Text("[无法定位章节内容]"))

        ZipFile(file).use { zip ->
            val blocks = mutableListOf<ChapterBlock>()
            for (href in hrefs) {
                blocks.addAll(
                    extractBlocksFromEntry(
                        zip = zip,
                        href = href,
                        suppressImageCaptions = chapter.isImageComic
                    )
                )
            }
            return if (blocks.isNotEmpty()) {
                blocks
            } else {
                listOf(ChapterBlock.Text("[本章节暂无内容]"))
            }
        }
    }

    private fun extractBlocksFromEntry(
        zip: ZipFile,
        href: String,
        suppressImageCaptions: Boolean
    ): List<ChapterBlock> {
        val bytes = readEntryBytes(zip, href) ?: return emptyList()
        val html = CharsetDetector.decode(bytes)
        val doc = Jsoup.parse(html)
        doc.select("script, style, head, noscript").remove()

        val body = doc.body() ?: return emptyList()
        val chapterDir = href.substringBeforeLast('/', "")
        val blocks = mutableListOf<ChapterBlock>()

        collectBlocks(body, chapterDir, zip, blocks, suppressImageCaptions)

        if (blocks.isNotEmpty()) {
            return blocks
        }

        val fallbackText = cleanText(body.text())
        return if (fallbackText.isNotEmpty()) {
            listOf(ChapterBlock.Text(fallbackText))
        } else {
            emptyList()
        }
    }

    fun loadImageBytes(file: File, entryPath: String): ByteArray? {
        if (!file.exists()) return null
        return runCatching {
            ZipFile(file).use { zip ->
                readEntryBytes(zip, entryPath)
            }
        }.getOrNull()
    }

    private fun collectBlocks(
        element: Element,
        chapterDir: String,
        zip: ZipFile,
        out: MutableList<ChapterBlock>,
        suppressImageCaptions: Boolean = false
    ) {
        val tag = element.tagName().lowercase(Locale.ROOT)
        if (tag in IGNORED_TAGS) return

        when {
            tag == "img" -> {
                resolveImageBlock(element, chapterDir, zip, explicitCaption = null, suppressCaptions = suppressImageCaptions)?.let {
                    appendImageDedup(out, it)
                }
                return
            }

            tag == "svg" -> {
                val svgImages = element.select("image")
                for (imgNode in svgImages) {
                    resolveImageBlock(imgNode, chapterDir, zip, explicitCaption = null, suppressCaptions = suppressImageCaptions)?.let {
                        appendImageDedup(out, it)
                    }
                }
                return
            }

            tag == "image" -> {
                resolveImageBlock(element, chapterDir, zip, explicitCaption = null, suppressCaptions = suppressImageCaptions)?.let {
                    appendImageDedup(out, it)
                }
                return
            }

            tag == "figure" -> {
                val caption = if (suppressImageCaptions) {
                    null
                } else {
                    element.selectFirst("figcaption")?.text()?.let(::cleanText)?.takeIf { it.isNotEmpty() }
                }
                val mediaNodes = element.select("img, image")
                val resolvedImages = mediaNodes.mapNotNull {
                    resolveImageBlock(it, chapterDir, zip, explicitCaption = null, suppressCaptions = suppressImageCaptions)
                }
                if (resolvedImages.isNotEmpty()) {
                    resolvedImages.forEachIndexed { idx, imageBlock ->
                        val withCaption = if (idx == resolvedImages.lastIndex && caption != null) {
                            imageBlock.copy(caption = caption)
                        } else {
                            imageBlock
                        }
                        appendImageDedup(out, withCaption)
                    }
                    return
                }
                // Fall through if figure has no resolvable images
            }

            tag in HEADING_TAGS -> {
                if (element.selectFirst("img, svg, image") == null) {
                    val text = cleanText(element.text())
                    if (text.isNotEmpty()) {
                        out.add(ChapterBlock.Text(text = text, isHeading = true))
                    }
                    return
                }
            }

            tag in LEAF_BLOCK_TAGS -> {
                val hasMedia = element.selectFirst("img, svg, image") != null
                val hasNestedBlock = element.children().any { child ->
                    val childTag = child.tagName().lowercase(Locale.ROOT)
                    childTag in STRUCTURAL_TAGS || childTag in LEAF_BLOCK_TAGS || childTag in HEADING_TAGS
                }
                if (!hasMedia && !hasNestedBlock) {
                    val text = cleanText(element.text())
                    if (text.isNotEmpty()) {
                        out.add(ChapterBlock.Text(text = text))
                    }
                    return
                }
                if (hasMedia && !hasNestedBlock) {
                    collectInlineWithMedia(element, chapterDir, zip, out, isHeading = false, suppressImageCaptions = suppressImageCaptions)
                    return
                }
            }
        }

        // Container element: walk child nodes in document order, preserving loose text runs
        val inlineBuffer = StringBuilder()

        fun flushInlineBuffer() {
            val text = cleanText(inlineBuffer.toString())
            inlineBuffer.clear()
            if (text.isNotEmpty()) {
                out.add(ChapterBlock.Text(text = text, isHeading = tag in HEADING_TAGS))
            }
        }

        for (child in element.childNodes()) {
            when (child) {
                is TextNode -> {
                    inlineBuffer.append(child.text())
                }

                is Element -> {
                    val childTag = child.tagName().lowercase(Locale.ROOT)
                    if (childTag in IGNORED_TAGS) continue

                    val isBreak = childTag == "br"
                    val isBlockOrMedia = childTag in STRUCTURAL_TAGS ||
                        childTag in LEAF_BLOCK_TAGS ||
                        childTag in HEADING_TAGS ||
                        childTag in MEDIA_TAGS ||
                        child.selectFirst("img, svg, image, p, div, figure, h1, h2, h3, h4, h5, h6, li, blockquote") != null

                    if (isBreak) {
                        flushInlineBuffer()
                    } else if (isBlockOrMedia) {
                        flushInlineBuffer()
                        collectBlocks(child, chapterDir, zip, out, suppressImageCaptions)
                    } else {
                        inlineBuffer.append(child.text())
                    }
                }
            }
        }
        flushInlineBuffer()
    }

    private fun collectInlineWithMedia(
        element: Element,
        chapterDir: String,
        zip: ZipFile,
        out: MutableList<ChapterBlock>,
        isHeading: Boolean,
        suppressImageCaptions: Boolean = false
    ) {
        val textBuffer = StringBuilder()

        fun flushText() {
            val text = cleanText(textBuffer.toString())
            textBuffer.clear()
            if (text.isNotEmpty()) {
                out.add(ChapterBlock.Text(text = text, isHeading = isHeading))
            }
        }

        fun walk(node: Node) {
            when (node) {
                is TextNode -> textBuffer.append(node.text())
                is Element -> {
                    val t = node.tagName().lowercase(Locale.ROOT)
                    when {
                        t in IGNORED_TAGS -> Unit
                        t == "br" -> flushText()
                        t == "img" || t == "image" -> {
                            flushText()
                            resolveImageBlock(node, chapterDir, zip, explicitCaption = null, suppressCaptions = suppressImageCaptions)?.let {
                                appendImageDedup(out, it)
                            }
                        }
                        t == "svg" -> {
                            flushText()
                            for (imgNode in node.select("image")) {
                                resolveImageBlock(imgNode, chapterDir, zip, explicitCaption = null, suppressCaptions = suppressImageCaptions)?.let {
                                    appendImageDedup(out, it)
                                }
                            }
                        }
                        else -> node.childNodes().forEach(::walk)
                    }
                }
            }
        }

        element.childNodes().forEach(::walk)
        flushText()
    }

    private fun resolveImageBlock(
        element: Element,
        chapterDir: String,
        zip: ZipFile,
        explicitCaption: String?,
        suppressCaptions: Boolean = false
    ): ChapterBlock.Image? {
        val rawSrc = extractImageSource(element) ?: return null
        if (rawSrc.startsWith("http://", ignoreCase = true) ||
            rawSrc.startsWith("https://", ignoreCase = true) ||
            rawSrc.startsWith("data:", ignoreCase = true)
        ) {
            return null
        }

        val normalized = normalizePath(chapterDir, rawSrc) ?: return null
        val actualEntryName = findZipEntryName(zip, normalized) ?: return null

        val caption = if (suppressCaptions) {
            null
        } else {
            val rawAlt = explicitCaption ?: element.attr("alt").takeIf { it.isNotBlank() }
            rawAlt?.let(::cleanText)?.takeIf { text ->
                text.isNotEmpty() && !LOOKS_LIKE_FILENAME_REGEX.matches(text)
            }
        }

        return ChapterBlock.Image(
            entryPath = actualEntryName,
            caption = caption
        )
    }

    private fun extractImageSource(element: Element): String? {
        val direct = element.attr("src").ifBlank {
            element.attr("xlink:href").ifBlank {
                element.attr("href")
            }
        }
        if (direct.isNotBlank()) return direct.trim()

        // Fallback for XML-namespaced href attributes in Jsoup
        for (attr in element.attributes()) {
            val key = attr.key.lowercase(Locale.ROOT)
            if ((key.endsWith(":href") || key == "data-src") && attr.value.isNotBlank()) {
                return attr.value.trim()
            }
        }
        return null
    }

    private fun appendImageDedup(out: MutableList<ChapterBlock>, image: ChapterBlock.Image) {
        val last = out.lastOrNull()
        if (last is ChapterBlock.Image && last.entryPath == image.entryPath) {
            if (last.caption == null && image.caption != null) {
                out[out.lastIndex] = image
            }
            return
        }
        out.add(image)
    }

    private fun cleanText(raw: String): String {
        return raw.replace('\u00A0', ' ')
            .replace(Regex("[ \\t\\r\\n]+"), " ")
            .trim()
    }

    private fun findOpfPath(zip: ZipFile): String? {
        val containerBytes = readEntryBytes(zip, "META-INF/container.xml") ?: return null
        val doc = parseXml(containerBytes.inputStream()) ?: return null
        val rootfiles = doc.getElementsByTagNameNS("*", "rootfile")
        val fallbackNodes = if (rootfiles.length == 0) doc.getElementsByTagName("rootfile") else rootfiles
        if (fallbackNodes.length == 0) return null

        val rawPath = fallbackNodes.item(0).attributes?.getNamedItem("full-path")?.nodeValue
        return rawPath?.let { normalizePath("", it) }
    }

    private fun parseOpf(zip: ZipFile, opfPath: String): OpfPackage {
        val opfBytes = readEntryBytes(zip, opfPath)
            ?: throw IllegalArgumentException("无法读取 OPF 文件：$opfPath")
        val doc = parseXml(opfBytes.inputStream())
            ?: throw IllegalArgumentException("无法解析 OPF XML：$opfPath")

        val opfDir = opfPath.substringBeforeLast('/', "")
        val title = readFirstElementText(doc, "title")
        val author = readFirstElementText(doc, "creator")

        val manifestById = linkedMapOf<String, ManifestItem>()
        val itemNodes = getElements(doc, "item")
        for (i in 0 until itemNodes.length) {
            val attrs = itemNodes.item(i).attributes ?: continue
            val id = attrs.getNamedItem("id")?.nodeValue ?: continue
            val href = attrs.getNamedItem("href")?.nodeValue ?: continue
            val mediaType = attrs.getNamedItem("media-type")?.nodeValue.orEmpty()
            val properties = attrs.getNamedItem("properties")?.nodeValue.orEmpty()
            val resolvedPath = normalizePath(opfDir, href) ?: continue
            manifestById[id] = ManifestItem(
                id = id,
                path = resolvedPath,
                mediaType = mediaType,
                properties = properties
            )
        }

        val spineNodes = getElements(doc, "spine")
        val spineTocId = if (spineNodes.length > 0) {
            spineNodes.item(0).attributes?.getNamedItem("toc")?.nodeValue
        } else {
            null
        }

        val spineIds = mutableListOf<String>()
        var hasPrePaginatedSpineItem = false
        val itemRefNodes = getElements(doc, "itemref")
        for (i in 0 until itemRefNodes.length) {
            val attrs = itemRefNodes.item(i).attributes ?: continue
            val linear = attrs.getNamedItem("linear")?.nodeValue
            if (linear == "no") continue
            val idRef = attrs.getNamedItem("idref")?.nodeValue ?: continue
            val itemProps = attrs.getNamedItem("properties")?.nodeValue.orEmpty()
            if (itemProps.contains("rendition:layout-pre-paginated", ignoreCase = true)) {
                hasPrePaginatedSpineItem = true
            }
            spineIds.add(idRef)
        }

        var coverId: String? = null
        var isFixedLayout = hasPrePaginatedSpineItem
        val metaNodes = getElements(doc, "meta")
        for (i in 0 until metaNodes.length) {
            val node = metaNodes.item(i)
            val attrs = node.attributes ?: continue
            val name = attrs.getNamedItem("name")?.nodeValue
            val content = attrs.getNamedItem("content")?.nodeValue.orEmpty()
            val property = attrs.getNamedItem("property")?.nodeValue
            val textVal = node.textContent?.trim().orEmpty()

            if (name == "cover" && coverId == null) {
                coverId = content.takeIf { it.isNotEmpty() }
            }
            if (property.equals("rendition:layout", ignoreCase = true) &&
                textVal.equals("pre-paginated", ignoreCase = true)
            ) {
                isFixedLayout = true
            }
            if (name.equals("fixed-layout", ignoreCase = true) &&
                content.equals("true", ignoreCase = true)
            ) {
                isFixedLayout = true
            }
            if (name.equals("book-type", ignoreCase = true) &&
                content.equals("comic", ignoreCase = true)
            ) {
                isFixedLayout = true
            }
        }

        if (!isFixedLayout) {
            val ibooksOptions = readEntryBytes(zip, "META-INF/com.apple.ibooks.display-options.xml")
            if (ibooksOptions != null) {
                val xmlText = CharsetDetector.decode(ibooksOptions)
                if (xmlText.contains("fixed-layout", ignoreCase = true) &&
                    xmlText.contains("true", ignoreCase = true)
                ) {
                    isFixedLayout = true
                }
            }
        }

        return OpfPackage(
            title = title,
            author = author,
            manifestById = manifestById,
            spineIds = spineIds,
            spineTocId = spineTocId,
            coverId = coverId,
            isFixedLayout = isFixedLayout
        )
    }

    private fun detectComicBook(
        zip: ZipFile,
        opf: OpfPackage,
        spineItems: List<ManifestItem>
    ): Boolean {
        if (spineItems.isEmpty()) return false

        val sampleIndices = selectSampleIndices(spineItems.size, maxSamples = 12)
        var imageOnlyCount = 0
        var imageDominantCount = 0
        var contentSampleCount = 0
        var totalSampledImages = 0
        var totalBodyTextChars = 0
        var hasAnyImage = false

        for (idx in sampleIndices) {
            val blocks = extractBlocksFromEntry(
                zip = zip,
                href = spineItems[idx].path,
                suppressImageCaptions = true
            )
            val imageCount = blocks.count { it is ChapterBlock.Image }
            val bodyTextChars = blocks.filterIsInstance<ChapterBlock.Text>()
                .filter { !it.isHeading }
                .sumOf { it.text.length }
            val totalTextChars = blocks.filterIsInstance<ChapterBlock.Text>()
                .sumOf { it.text.length }

            if (imageCount > 0) hasAnyImage = true
            if (imageCount > 0 && totalTextChars == 0) imageOnlyCount++

            // Ignore empty/heading-only frontmatter pages (e.g. empty intro.html) when measuring content ratio
            if (imageCount > 0 || bodyTextChars > 0) {
                contentSampleCount++
                totalSampledImages += imageCount
                totalBodyTextChars += bodyTextChars
                val isImageDominant = (imageCount >= 1 && totalTextChars == 0) ||
                    (imageCount >= 3 && bodyTextChars == 0) ||
                    (imageCount >= 5 && bodyTextChars <= 80)
                if (isImageDominant) {
                    imageDominantCount++
                }
            }
        }

        if (opf.isFixedLayout) {
            return hasAnyImage && imageOnlyCount * 2 >= sampleIndices.size
        }

        // Heuristic 1: untagged 1-page-per-spine image-only comic EPUBs
        if (spineItems.size >= 5 && imageOnlyCount * 5 >= sampleIndices.size * 4) {
            return true
        }

        // Heuristic 2: chapter-bundled comic / webtoon EPUBs (e.g. Legado exports where each
        // chapter XHTML has only a short heading plus many vertical strip images)
        return contentSampleCount > 0 &&
            totalSampledImages >= 10 &&
            totalBodyTextChars <= 200 &&
            imageDominantCount * 3 >= contentSampleCount * 2
    }

    private fun selectSampleIndices(total: Int, maxSamples: Int): List<Int> {
        if (total <= maxSamples) return (0 until total).toList()
        val result = linkedSetOf<Int>()
        for (i in 0 until maxSamples) {
            val idx = ((i.toLong() * (total - 1)) / (maxSamples - 1)).toInt()
            result.add(idx)
        }
        return result.toList()
    }

    private fun buildComicChapters(
        zip: ZipFile,
        opf: OpfPackage,
        spineItems: List<ManifestItem>
    ): List<BookChapter> {
        val spineIndexByPath = mutableMapOf<String, Int>()
        spineItems.forEachIndexed { idx, item ->
            spineIndexByPath.putIfAbsent(item.path, idx)
            spineIndexByPath.putIfAbsent(item.path.lowercase(Locale.ROOT), idx)
        }

        val orderedToc = parseOrderedTocEntries(zip, opf)
        val anchorMap = linkedMapOf<Int, String>()
        for ((path, label) in orderedToc) {
            val idx = spineIndexByPath[path] ?: spineIndexByPath[path.lowercase(Locale.ROOT)] ?: continue
            anchorMap.putIfAbsent(idx, label)
        }
        val anchors = anchorMap.entries
            .sortedBy { it.key }
            .map { it.key to it.value }

        val isPerPageToc = anchors.size >= spineItems.size &&
            anchors.all { (_, label) -> PAGE_TITLE_REGEX.matches(label.trim()) }

        if (anchors.isEmpty() || isPerPageToc) {
            return listOf(
                BookChapter(
                    index = 0,
                    title = opf.title.ifBlank { "正文" },
                    href = spineItems.first().path,
                    pageHrefs = spineItems.map { it.path },
                    startPageIndex = 0,
                    isImageComic = true
                )
            )
        }

        val rawChapters = mutableListOf<BookChapter>()

        // Ensure leading pages before the first TOC anchor are not dropped
        val firstAnchorIdx = anchors.first().first
        if (firstAnchorIdx > 0) {
            val leadingPaths = spineItems.subList(0, firstAnchorIdx).map { it.path }
            if (sliceHasAnyImage(zip, leadingPaths)) {
                val leadingTitle = extractTitleFromXhtml(zip, leadingPaths.first())
                    ?.takeUnless { PAGE_TITLE_REGEX.matches(it.trim()) }
                    ?: "封面"
                rawChapters.add(
                    BookChapter(
                        index = rawChapters.size,
                        title = leadingTitle,
                        href = leadingPaths.first(),
                        pageHrefs = leadingPaths,
                        startPageIndex = 0,
                        isImageComic = true
                    )
                )
            }
        }

        for (i in anchors.indices) {
            val (startIdx, title) = anchors[i]
            val endExclusive = if (i + 1 < anchors.size) anchors[i + 1].first else spineItems.size
            if (startIdx >= endExclusive) continue
            val slicePaths = spineItems.subList(startIdx, endExclusive).map { it.path }
            if (!sliceHasAnyImage(zip, slicePaths)) continue
            rawChapters.add(
                BookChapter(
                    index = rawChapters.size,
                    title = title,
                    href = slicePaths.first(),
                    pageHrefs = slicePaths,
                    startPageIndex = startIdx,
                    isImageComic = true
                )
            )
        }

        if (rawChapters.isEmpty()) {
            return listOf(
                BookChapter(
                    index = 0,
                    title = opf.title.ifBlank { "正文" },
                    href = spineItems.first().path,
                    pageHrefs = spineItems.map { it.path },
                    startPageIndex = 0,
                    isImageComic = true
                )
            )
        }

        return rawChapters
    }

    private fun sliceHasAnyImage(zip: ZipFile, hrefs: List<String>): Boolean {
        for (href in hrefs) {
            val blocks = extractBlocksFromEntry(zip = zip, href = href, suppressImageCaptions = true)
            if (blocks.any { it is ChapterBlock.Image }) {
                return true
            }
        }
        return false
    }

    private fun parseOrderedTocEntries(zip: ZipFile, opf: OpfPackage): List<Pair<String, String>> {
        val navEntries = mutableListOf<Pair<String, String>>()

        // EPUB 3 Nav document
        val navItem = opf.manifestById.values.firstOrNull { item ->
            item.properties.split(' ').any { it == "nav" }
        }
        if (navItem != null) {
            val navBytes = readEntryBytes(zip, navItem.path)
            if (navBytes != null) {
                val navDir = navItem.path.substringBeforeLast('/', "")
                val navDoc = Jsoup.parse(CharsetDetector.decode(navBytes))
                val navElements = navDoc.select("nav")
                val tocNav = navElements.firstOrNull { nav ->
                    nav.attr("epub:type").split(' ').any { it.equals("toc", ignoreCase = true) } ||
                        nav.id().equals("toc", ignoreCase = true)
                } ?: navElements.firstOrNull { nav ->
                    !nav.hasAttr("hidden") &&
                        !nav.attr("epub:type").equals("landmarks", ignoreCase = true) &&
                        !nav.attr("epub:type").equals("page-list", ignoreCase = true)
                }
                val navLinks = tocNav?.select("a[href]") ?: navDoc.select("nav a[href]")
                for (link in navLinks) {
                    val rawHref = link.attr("href").substringBefore('#')
                    val label = link.text().trim()
                    val resolved = normalizePath(navDir, rawHref)
                    if (resolved != null && label.isNotEmpty()) {
                        navEntries.add(resolved to label)
                    }
                }
            }
        }

        if (navEntries.isNotEmpty()) {
            return navEntries
        }

        // EPUB 2 NCX fallback
        val ncxEntries = mutableListOf<Pair<String, String>>()
        val ncxItem = opf.spineTocId?.let { opf.manifestById[it] }
            ?: opf.manifestById.values.firstOrNull { it.mediaType == "application/x-dtbncx+xml" }
        if (ncxItem != null) {
            val ncxBytes = readEntryBytes(zip, ncxItem.path)
            if (ncxBytes != null) {
                val ncxDir = ncxItem.path.substringBeforeLast('/', "")
                val ncxDoc = parseXml(ncxBytes.inputStream())
                if (ncxDoc != null) {
                    val navPoints = getElements(ncxDoc, "navPoint")
                    for (i in 0 until navPoints.length) {
                        val navPoint = navPoints.item(i) as? org.w3c.dom.Element ?: continue
                        val labelText = readFirstElementText(navPoint, "text")
                        val contentNodes = getElements(navPoint, "content")
                        if (contentNodes.length > 0 && labelText.isNotEmpty()) {
                            val src = contentNodes.item(0).attributes
                                ?.getNamedItem("src")?.nodeValue
                                ?.substringBefore('#')
                            val resolved = src?.let { normalizePath(ncxDir, it) }
                            if (resolved != null) {
                                ncxEntries.add(resolved to labelText)
                            }
                        }
                    }
                }
            }
        }

        return ncxEntries
    }

    private fun findCoverItem(opf: OpfPackage): ManifestItem? {
        opf.coverId?.let { id ->
            opf.manifestById[id]?.let { return it }
        }
        return opf.manifestById.values.firstOrNull { item ->
            item.properties.split(' ').any { it == "cover-image" }
        }
    }

    private fun parseTocTitles(zip: ZipFile, opf: OpfPackage): Map<String, String> {
        val titles = mutableMapOf<String, String>()

        // EPUB 3 Nav document
        val navItem = opf.manifestById.values.firstOrNull { item ->
            item.properties.split(' ').any { it == "nav" }
        }
        if (navItem != null) {
            val navBytes = readEntryBytes(zip, navItem.path)
            if (navBytes != null) {
                val navDir = navItem.path.substringBeforeLast('/', "")
                val navDoc = Jsoup.parse(CharsetDetector.decode(navBytes))
                val navLinks = navDoc.select("nav[epub|type=toc] a[href], nav a[href]")
                for (link in navLinks) {
                    val rawHref = link.attr("href").substringBefore('#')
                    val label = link.text().trim()
                    val resolved = normalizePath(navDir, rawHref)
                    if (resolved != null && label.isNotEmpty() && !titles.containsKey(resolved)) {
                        titles[resolved] = label
                    }
                }
            }
        }

        // EPUB 2 NCX fallback / supplement
        val ncxItem = opf.spineTocId?.let { opf.manifestById[it] }
            ?: opf.manifestById.values.firstOrNull { it.mediaType == "application/x-dtbncx+xml" }
        if (ncxItem != null) {
            val ncxBytes = readEntryBytes(zip, ncxItem.path)
            if (ncxBytes != null) {
                val ncxDir = ncxItem.path.substringBeforeLast('/', "")
                val ncxDoc = parseXml(ncxBytes.inputStream())
                if (ncxDoc != null) {
                    val navPoints = getElements(ncxDoc, "navPoint")
                    for (i in 0 until navPoints.length) {
                        val navPoint = navPoints.item(i) as? org.w3c.dom.Element ?: continue
                        val labelText = readFirstElementText(navPoint, "text")
                        val contentNodes = getElements(navPoint, "content")
                        if (contentNodes.length > 0 && labelText.isNotEmpty()) {
                            val src = contentNodes.item(0).attributes
                                ?.getNamedItem("src")?.nodeValue
                                ?.substringBefore('#')
                            val resolved = src?.let { normalizePath(ncxDir, it) }
                            if (resolved != null && !titles.containsKey(resolved)) {
                                titles[resolved] = labelText
                            }
                        }
                    }
                }
            }
        }

        return titles
    }

    private fun extractTitleFromXhtml(zip: ZipFile, path: String): String? {
        val bytes = readEntryBytes(zip, path) ?: return null
        val doc = Jsoup.parse(CharsetDetector.decode(bytes))
        val heading = doc.selectFirst("h1, h2")?.text()?.trim()
        if (!heading.isNullOrEmpty() && heading.length <= 80) return heading
        val title = doc.title().trim()
        return title.takeIf { it.isNotEmpty() && it.length <= 80 }
    }

    private fun findZipEntryName(zip: ZipFile, path: String): String? {
        zip.getEntry(path)?.let { return it.name }
        return zip.entries().asSequence()
            .firstOrNull { it.name.equals(path, ignoreCase = true) }
            ?.name
    }

    private fun readEntryBytes(zip: ZipFile, path: String): ByteArray? {
        val entry = zip.getEntry(path)
            ?: zip.entries().asSequence().firstOrNull { it.name.equals(path, ignoreCase = true) }
            ?: return null
        return zip.getInputStream(entry).use { it.readBytes() }
    }

    private fun parseXml(stream: InputStream): Document? {
        return try {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            }
            factory.newDocumentBuilder().parse(stream)
        } catch (_: Exception) {
            null
        }
    }

    private fun getElements(doc: Document, localName: String) =
        doc.getElementsByTagNameNS("*", localName).let {
            if (it.length > 0) it else doc.getElementsByTagName(localName)
        }

    private fun getElements(element: org.w3c.dom.Element, localName: String) =
        element.getElementsByTagNameNS("*", localName).let {
            if (it.length > 0) it else element.getElementsByTagName(localName)
        }

    private fun readFirstElementText(doc: Document, localName: String): String {
        val nodes = getElements(doc, localName)
        return if (nodes.length > 0) nodes.item(0).textContent?.trim().orEmpty() else ""
    }

    private fun readFirstElementText(element: org.w3c.dom.Element, localName: String): String {
        val nodes = getElements(element, localName)
        return if (nodes.length > 0) nodes.item(0).textContent?.trim().orEmpty() else ""
    }

    private fun normalizePath(baseDir: String, rawHref: String): String? {
        val cleanHref = runCatching {
            URLDecoder.decode(rawHref.substringBefore('#').substringBefore('?'), StandardCharsets.UTF_8.name())
        }.getOrDefault(rawHref.substringBefore('#').substringBefore('?'))
            .replace('\\', '/')
            .trim()

        if (cleanHref.isEmpty()) return null

        val combined = if (baseDir.isEmpty() || cleanHref.startsWith("/")) {
            cleanHref.trimStart('/')
        } else {
            "$baseDir/$cleanHref"
        }

        val segments = ArrayDeque<String>()
        for (part in combined.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> {
                    if (segments.isEmpty()) return null // Prevent path traversal outside archive
                    segments.removeLast()
                }
                else -> segments.addLast(part)
            }
        }
        return segments.joinToString("/").takeIf { it.isNotEmpty() }
    }

    companion object {
        private val IGNORED_TAGS = setOf("script", "style", "head", "noscript", "title")
        private val HEADING_TAGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")
        private val LEAF_BLOCK_TAGS = setOf("p", "li", "blockquote", "pre", "dt", "dd")
        private val STRUCTURAL_TAGS = setOf(
            "div", "section", "article", "aside", "header", "footer",
            "main", "figure", "figcaption", "ul", "ol", "dl", "table", "tr", "td", "th"
        )
        private val MEDIA_TAGS = setOf("img", "svg", "image")
        private val LOOKS_LIKE_FILENAME_REGEX = Regex("^[\\w\\-. /]+\\.(jpg|jpeg|png|gif|webp|svg|bmp)$", RegexOption.IGNORE_CASE)
        private val PAGE_TITLE_REGEX = Regex("^(第\\s*\\d+\\s*[页頁]|page\\s*\\d+|p\\.?\\s*\\d+|\\d+)$", RegexOption.IGNORE_CASE)

        private const val MAX_DEGENERATE_SLIVER_HEIGHT_PX = 16
        private const val DEGENERATE_SLIVER_MIN_ASPECT_RATIO = 20
        private const val WEBTOON_TALL_STRIP_RATIO = 2.2f
        private const val WEBTOON_TILE_TARGET_RATIO = 2.2f
        private const val MIN_WEBTOON_TILE_HEIGHT_PX = 1400
        private const val MAX_WEBTOON_TILE_HEIGHT_PX = 2048

        /**
         * Determines whether a comic's pages represent a continuous vertical-strip webtoon (条漫),
         * based on the original image dimensions (tall aspect ratios or tiled long strips).
         */
        fun isWebtoonComic(pages: List<ComicPage>): Boolean {
            if (pages.isEmpty()) return false
            val uniqueSizedImages = pages
                .filter { it.imageWidth > 0 && it.imageHeight > 0 }
                .distinctBy { it.entryPath }
            if (uniqueSizedImages.isEmpty()) return false

            val tallStripCount = uniqueSizedImages.count {
                it.imageHeight.toFloat() / it.imageWidth.toFloat() >= WEBTOON_TALL_STRIP_RATIO
            }
            return tallStripCount >= 3 || tallStripCount * 5 >= uniqueSizedImages.size
        }
    }
}
