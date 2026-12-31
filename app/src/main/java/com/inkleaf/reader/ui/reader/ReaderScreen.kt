package com.inkleaf.reader.ui.reader

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.inkleaf.reader.data.local.ReaderPreferences
import com.inkleaf.reader.model.ChapterBlock
import com.inkleaf.reader.model.ComicReadingDirection
import com.inkleaf.reader.model.ReaderSettings
import com.inkleaf.reader.model.ReaderTheme
import com.inkleaf.reader.model.ReadingMode
import com.inkleaf.reader.ui.theme.ReaderPalette
import com.inkleaf.reader.ui.theme.readerPaletteFor
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    viewModel: ReaderViewModel,
    onNavigateBack: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val palette = readerPaletteFor(settings.theme)
    val activeReadingMode = uiState.effectiveReadingMode(settings.readingMode)

    var showControls by remember { mutableStateOf(false) }
    var showTocSheet by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var previewImage by remember { mutableStateOf<Pair<Bitmap, String?>?>(null) }

    var pageStatusText by remember { mutableStateOf("") }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        when {
            uiState.isLoading -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = palette.accent)
                }
            }

            uiState.errorMessage != null -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = uiState.errorMessage ?: "无法打开书籍",
                        color = palette.text,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(onClick = onNavigateBack) {
                        Text("返回书架")
                    }
                }
            }

            else -> {
                Column(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        if (uiState.isComicBook && uiState.comicPages.isNotEmpty()) {
                            when (activeReadingMode) {
                                ReadingMode.HORIZONTAL_PAGING -> {
                                    ComicHorizontalReader(
                                        uiState = uiState,
                                        palette = palette,
                                        reverseLayout = settings.comicDirection == ComicReadingDirection.RTL,
                                        controlsVisible = showControls,
                                        onToggleControls = { showControls = !showControls },
                                        onHideControls = { showControls = false },
                                        onPageChanged = viewModel::onComicPageChanged,
                                        onFlushProgress = viewModel::flushComicProgress,
                                        onLoadComicPage = viewModel::loadComicPage
                                    )
                                }

                                ReadingMode.VERTICAL_SCROLL -> {
                                    ComicVerticalReader(
                                        uiState = uiState,
                                        palette = palette,
                                        onToggleControls = { showControls = !showControls },
                                        onPageChanged = viewModel::onComicPageChanged,
                                        onFlushProgress = viewModel::flushComicProgress,
                                        onLoadComicPage = viewModel::loadComicPage,
                                        onOpenImagePreview = { bmp, cap -> previewImage = bmp to cap }
                                    )
                                }
                            }
                        } else {
                            when (activeReadingMode) {
                                ReadingMode.HORIZONTAL_PAGING -> {
                                    HorizontalPagedReader(
                                        uiState = uiState,
                                        settings = settings,
                                        palette = palette,
                                        controlsVisible = showControls,
                                        onToggleControls = { showControls = !showControls },
                                        onHideControls = { showControls = false },
                                        onPreviousChapterAtEnd = { viewModel.previousChapter(openAtEnd = true) },
                                        onNextChapter = viewModel::nextChapter,
                                        onPositionChanged = { blockIdx, charOffset, atEnd, pageIdx, totalPages ->
                                            pageStatusText = "${pageIdx + 1}/$totalPages 页"
                                            viewModel.onPositionChanged(
                                                blockIndex = blockIdx,
                                                scrollOffset = charOffset,
                                                isAtChapterEnd = atEnd,
                                                pageIndex = pageIdx,
                                                totalPages = totalPages
                                            )
                                        },
                                        onFlushProgress = { blockIdx, charOffset, atEnd, pageIdx, totalPages ->
                                            viewModel.flushProgress(
                                                blockIndex = blockIdx,
                                                scrollOffset = charOffset,
                                                isAtChapterEnd = atEnd,
                                                pageIndex = pageIdx,
                                                totalPages = totalPages
                                            )
                                        },
                                        onLoadIllustration = viewModel::loadIllustration,
                                        onOpenImagePreview = { bmp, cap -> previewImage = bmp to cap }
                                    )
                                }

                                ReadingMode.VERTICAL_SCROLL -> {
                                    LaunchedEffect(Unit) { pageStatusText = "" }
                                    VerticalScrollReader(
                                        uiState = uiState,
                                        settings = settings,
                                        palette = palette,
                                        onToggleControls = { showControls = !showControls },
                                        onPreviousChapter = { viewModel.previousChapter(openAtEnd = false) },
                                        onPreviousChapterAtEnd = { viewModel.previousChapter(openAtEnd = true) },
                                        onNextChapter = viewModel::nextChapter,
                                        onPositionChanged = { blockIdx, scrollOffset, atEnd ->
                                            viewModel.onPositionChanged(
                                                blockIndex = blockIdx,
                                                scrollOffset = scrollOffset,
                                                isAtChapterEnd = atEnd
                                            )
                                        },
                                        onFlushProgress = { blockIdx, scrollOffset, atEnd ->
                                            viewModel.flushProgress(
                                                blockIndex = blockIdx,
                                                scrollOffset = scrollOffset,
                                                isAtChapterEnd = atEnd
                                            )
                                        },
                                        onLoadIllustration = viewModel::loadIllustration,
                                        onOpenImagePreview = { bmp, cap -> previewImage = bmp to cap }
                                    )
                                }
                            }
                        }
                    }

                    // Always-visible subtle footer
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = uiState.currentChapter?.title.orEmpty(),
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        val rightLabel = buildString {
                            if (uiState.isComicBook && uiState.comicPages.isNotEmpty()) {
                                append("第 ${uiState.currentComicPageIndex + 1}/${uiState.comicPages.size} 页 · ")
                            } else if (activeReadingMode == ReadingMode.HORIZONTAL_PAGING && pageStatusText.isNotEmpty()) {
                                append(pageStatusText)
                                append(" · ")
                            }
                            append(String.format(Locale.US, "%.1f%%", uiState.progressPercent))
                        }
                        Text(
                            text = rightLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.secondaryText
                        )
                    }
                }
            }
        }

        // Top overlay bar
        AnimatedVisibility(
            visible = showControls,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Surface(
                color = palette.panelBackground.copy(alpha = 0.96f),
                shadowElevation = 4.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回书架",
                            tint = palette.text
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = uiState.book?.title.orEmpty(),
                            color = palette.text,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val topSubtitle = if (uiState.isComicBook && uiState.comicPages.isNotEmpty()) {
                            "第 ${uiState.currentComicPageIndex + 1} / ${uiState.comicPages.size} 页 · ${
                                uiState.currentChapter?.title.orEmpty()
                            } · ${String.format(Locale.US, "%.1f%%", uiState.progressPercent)}"
                        } else {
                            "第 ${uiState.currentChapterIndex + 1} / ${uiState.chapters.size.coerceAtLeast(1)} 章 · ${
                                String.format(Locale.US, "%.1f%%", uiState.progressPercent)
                            }"
                        }
                        Text(
                            text = topSubtitle,
                            color = palette.secondaryText,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // Bottom overlay bar
        AnimatedVisibility(
            visible = showControls && uiState.chapters.isNotEmpty(),
            enter = fadeIn() + slideInVertically { it },
            exit = fadeOut() + slideOutVertically { it },
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Surface(
                color = palette.panelBackground.copy(alpha = 0.96f),
                shadowElevation = 6.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    if (uiState.isComicBook && uiState.comicPages.size > 1) {
                        var sliderPos by remember(uiState.currentComicPageIndex) {
                            mutableFloatStateOf(uiState.currentComicPageIndex.toFloat())
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "第 ${sliderPos.roundToInt() + 1} 页",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.secondaryText
                            )
                            Text(
                                text = "共 ${uiState.comicPages.size} 页",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.secondaryText
                            )
                        }
                        Slider(
                            value = sliderPos,
                            onValueChange = { sliderPos = it },
                            onValueChangeFinished = {
                                val target = sliderPos.roundToInt()
                                    .coerceIn(0, uiState.comicPages.lastIndex)
                                viewModel.goToComicPage(target)
                            },
                            valueRange = 0f..uiState.comicPages.lastIndex.toFloat()
                        )
                    } else if (!uiState.isComicBook && uiState.chapters.size > 1) {
                        var sliderPos by remember(uiState.currentChapterIndex) {
                            mutableFloatStateOf(uiState.currentChapterIndex.toFloat())
                        }
                        Slider(
                            value = sliderPos,
                            onValueChange = { sliderPos = it },
                            onValueChangeFinished = {
                                val target = sliderPos.roundToInt()
                                    .coerceIn(0, uiState.chapters.lastIndex)
                                viewModel.goToChapter(target)
                            },
                            valueRange = 0f..uiState.chapters.lastIndex.toFloat()
                        )
                    }

                    val isSingleChapterComic = uiState.isComicBook && uiState.chapters.size <= 1
                    val prevEnabled = if (isSingleChapterComic) {
                        uiState.currentComicPageIndex > 0
                    } else {
                        uiState.currentChapterIndex > 0
                    }
                    val nextEnabled = if (isSingleChapterComic) {
                        uiState.currentComicPageIndex < uiState.comicPages.lastIndex
                    } else {
                        uiState.currentChapterIndex < uiState.chapters.lastIndex
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = { viewModel.previousChapter(openAtEnd = false) },
                            enabled = prevEnabled
                        ) {
                            Icon(Icons.Rounded.ChevronLeft, contentDescription = null, tint = palette.text)
                            Text(if (isSingleChapterComic) "上一页" else "上一章", color = palette.text)
                        }

                        TextButton(onClick = { showTocSheet = true }) {
                            Icon(
                                Icons.AutoMirrored.Rounded.FormatListBulleted,
                                contentDescription = null,
                                tint = palette.text
                            )
                            Text(" 目录", color = palette.text)
                        }

                        TextButton(onClick = { showSettingsSheet = true }) {
                            Icon(Icons.Rounded.Tune, contentDescription = null, tint = palette.text)
                            Text(" 设置", color = palette.text)
                        }

                        TextButton(
                            onClick = viewModel::nextChapter,
                            enabled = nextEnabled
                        ) {
                            Text(if (isSingleChapterComic) "下一页" else "下一章", color = palette.text)
                            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = palette.text)
                        }
                    }
                }
            }
        }
    }

    if (showTocSheet) {
        ModalBottomSheet(onDismissRequest = { showTocSheet = false }) {
            val tocState = rememberLazyListState(
                initialFirstVisibleItemIndex = uiState.currentChapterIndex.coerceAtLeast(0)
            )
            val chapterStartPageMap = remember(uiState.comicPages) {
                buildMap {
                    uiState.comicPages.forEachIndexed { idx, page ->
                        putIfAbsent(page.chapterIndex, idx)
                    }
                }
            }
            Column(modifier = Modifier.fillMaxWidth()) {
                val tocHeader = if (uiState.isComicBook && uiState.comicPages.isNotEmpty()) {
                    "目录（共 ${uiState.chapters.size} 章 · ${uiState.comicPages.size} 页）"
                } else {
                    "目录（共 ${uiState.chapters.size} 章）"
                }
                Text(
                    text = tocHeader,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                )
                HorizontalDivider()
                LazyColumn(
                    state = tocState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(420.dp),
                    contentPadding = PaddingValues(vertical = 8.dp)
                ) {
                    itemsIndexed(uiState.chapters, key = { idx, _ -> idx }) { index, chapter ->
                        val isCurrent = index == uiState.currentChapterIndex
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showTocSheet = false
                                    viewModel.goToChapter(index)
                                }
                                .padding(horizontal = 20.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = chapter.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                color = if (isCurrent) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (uiState.isComicBook) {
                                val chapterStartPage = chapterStartPageMap[index] ?: chapter.startPageIndex
                                Text(
                                    text = "第 ${chapterStartPage + 1} 页",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(end = if (isCurrent) 8.dp else 0.dp)
                                )
                            }
                            if (isCurrent) {
                                Surface(
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = "当前",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSettingsSheet) {
        ModalBottomSheet(onDismissRequest = { showSettingsSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = "阅读设置",
                    style = MaterialTheme.typography.titleMedium
                )

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "翻页模式",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ReadingMode.entries.forEach { mode ->
                            FilterChip(
                                selected = activeReadingMode == mode,
                                onClick = { viewModel.updateReadingMode(mode) },
                                label = { Text(mode.label) }
                            )
                        }
                    }
                }

                if (!uiState.isComicBook) {
                    Column {
                        Text(
                            text = "字号：${settings.fontSizeSp.toInt()} sp",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Slider(
                            value = settings.fontSizeSp,
                            onValueChange = viewModel::updateFontSize,
                            valueRange = ReaderPreferences.MIN_FONT_SIZE..ReaderPreferences.MAX_FONT_SIZE
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "行距",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                "紧凑" to 1.35f,
                                "舒适" to 1.6f,
                                "宽松" to 1.9f
                            ).forEach { (label, value) ->
                                FilterChip(
                                    selected = kotlin.math.abs(settings.lineHeightMultiplier - value) < 0.05f,
                                    onClick = { viewModel.updateLineHeight(value) },
                                    label = { Text(label) }
                                )
                            }
                        }
                    }
                } else {
                    if (activeReadingMode == ReadingMode.HORIZONTAL_PAGING) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "漫画翻页方向",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ComicReadingDirection.entries.forEach { direction ->
                                    FilterChip(
                                        selected = settings.comicDirection == direction,
                                        onClick = { viewModel.updateComicDirection(direction) },
                                        label = { Text(direction.label) }
                                    )
                                }
                            }
                        }
                    }

                    Text(
                        text = if (uiState.isWebtoonComic) {
                            "当前为条漫阅读模式：已自动适配无缝上下长图滚动，支持双击放大，也可切换左右翻页。"
                        } else {
                            "当前为漫画阅读模式：支持双指缩放、双击放大，可切换左右翻页（支持日漫右到左）或上下条漫滚动。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "背景主题",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ReaderTheme.entries.forEach { theme ->
                            FilterChip(
                                selected = settings.theme == theme,
                                onClick = { viewModel.updateTheme(theme) },
                                label = { Text(theme.label) }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }

    previewImage?.let { (bitmap, caption) ->
        ImagePreviewDialog(
            bitmap = bitmap,
            caption = caption,
            onDismiss = { previewImage = null }
        )
    }
}

/**
 * Horizontal page-turn reader powered by [TextMeasurer] pagination and [HorizontalPager],
 * with virtual boundary sentinel pages enabling seamless cross-chapter swiping and tap-zone navigation.
 */
@Composable
private fun HorizontalPagedReader(
    uiState: ReaderUiState,
    settings: ReaderSettings,
    palette: ReaderPalette,
    controlsVisible: Boolean,
    onToggleControls: () -> Unit,
    onHideControls: () -> Unit,
    onPreviousChapterAtEnd: () -> Unit,
    onNextChapter: () -> Unit,
    onPositionChanged: (blockIdx: Int, charOffset: Int, atEnd: Boolean, pageIdx: Int, totalPages: Int) -> Unit,
    onFlushProgress: (blockIdx: Int, charOffset: Int, atEnd: Boolean, pageIdx: Int, totalPages: Int) -> Unit,
    onLoadIllustration: suspend (String) -> Bitmap?,
    onOpenImagePreview: (Bitmap, String?) -> Unit
) {
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val scope = rememberCoroutineScope()

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        val horizontalPadDp = 20.dp
        val topPadDp = 16.dp
        val bottomPadDp = 12.dp
        val paragraphSpacingDp = (settings.fontSizeSp * 0.68f).dp

        val contentWidthPx = with(density) { (maxWidth - horizontalPadDp * 2).roundToPx().coerceAtLeast(1) }
        val contentHeightPx = with(density) { (maxHeight - topPadDp - bottomPadDp).roundToPx().coerceAtLeast(1) }
        val paragraphSpacingPx = with(density) { paragraphSpacingDp.roundToPx() }
        val headerExtraHeightPx = with(density) { 26.dp.roundToPx() }

        val bodyStyle = remember(settings.fontSizeSp, settings.lineHeightMultiplier, palette.text) {
            TextStyle(
                color = palette.text,
                fontSize = settings.fontSizeSp.sp,
                lineHeight = (settings.fontSizeSp * settings.lineHeightMultiplier).sp
            )
        }
        val headingStyle = remember(settings.fontSizeSp, palette.text) {
            TextStyle(
                color = palette.text,
                fontSize = (settings.fontSizeSp + 2f).sp,
                lineHeight = ((settings.fontSizeSp + 2f) * 1.4f).sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        val chapterHeaderStyle = remember(settings.fontSizeSp, palette.text) {
            TextStyle(
                color = palette.text,
                fontSize = (settings.fontSizeSp + 4f).sp,
                lineHeight = ((settings.fontSizeSp + 4f) * 1.35f).sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        val pages = remember(
            uiState.chapterLoadVersion,
            contentWidthPx,
            contentHeightPx,
            settings.fontSizeSp,
            settings.lineHeightMultiplier
        ) {
            ChapterPaginator.paginate(
                chapterTitle = uiState.currentChapter?.title.orEmpty(),
                blocks = uiState.blocks,
                textMeasurer = textMeasurer,
                bodyStyle = bodyStyle,
                headingStyle = headingStyle,
                chapterHeaderStyle = chapterHeaderStyle,
                contentWidthPx = contentWidthPx,
                contentHeightPx = contentHeightPx,
                paragraphSpacingPx = paragraphSpacingPx,
                headerExtraHeightPx = headerExtraHeightPx
            )
        }

        val hasPrevChapter = uiState.currentChapterIndex > 0
        val hasNextChapter = uiState.currentChapterIndex < uiState.chapters.lastIndex
        val prevOffset = if (hasPrevChapter) 1 else 0
        val totalSlots = prevOffset + pages.size + (if (hasNextChapter) 1 else 0)

        key(uiState.chapterLoadVersion) {
            val initialRealPage = remember(uiState.chapterLoadVersion) {
                ChapterPaginator.findPageIndexForPosition(
                    pages = pages,
                    blockIndex = uiState.restoreBlockIndex,
                    charOffset = uiState.restoreOffset,
                    openAtEnd = uiState.restoreAtChapterEnd
                )
            }

            val pagerState = rememberPagerState(
                initialPage = (prevOffset + initialRealPage).coerceIn(0, (totalSlots - 1).coerceAtLeast(0)),
                pageCount = { totalSlots }
            )

            var hasTriggeredCrossChapter by remember { mutableStateOf(false) }
            var currentRealPageIndex by remember { mutableIntStateOf(initialRealPage) }
            var isFirstPagesLayout by remember { mutableStateOf(true) }

            // Re-align page cleanly if user adjusts font size or line spacing mid-chapter
            LaunchedEffect(pages) {
                if (isFirstPagesLayout) {
                    isFirstPagesLayout = false
                    return@LaunchedEffect
                }
                val realIdx = ChapterPaginator.findPageIndexForPosition(
                    pages = pages,
                    blockIndex = uiState.restoreBlockIndex,
                    charOffset = uiState.restoreOffset,
                    openAtEnd = uiState.restoreAtChapterEnd
                )
                val targetSlot = (prevOffset + realIdx).coerceIn(0, (totalSlots - 1).coerceAtLeast(0))
                if (!hasTriggeredCrossChapter && pagerState.currentPage != targetSlot) {
                    pagerState.scrollToPage(targetSlot)
                }
            }

            // Detect settled page changes for progress persistence & cross-chapter transitions
            LaunchedEffect(pagerState, pages, hasPrevChapter, hasNextChapter) {
                snapshotFlow { pagerState.settledPage }
                    .distinctUntilChanged()
                    .collect { settledSlot ->
                        when {
                            hasPrevChapter && settledSlot == 0 -> {
                                if (!hasTriggeredCrossChapter) {
                                    hasTriggeredCrossChapter = true
                                    onPreviousChapterAtEnd()
                                }
                            }

                            hasNextChapter && settledSlot == prevOffset + pages.size -> {
                                if (!hasTriggeredCrossChapter) {
                                    hasTriggeredCrossChapter = true
                                    onNextChapter()
                                }
                            }

                            else -> {
                                val realIdx = (settledSlot - prevOffset).coerceIn(0, pages.lastIndex)
                                currentRealPageIndex = realIdx
                                val page = pages[realIdx]
                                onPositionChanged(
                                    page.firstBlockIndex,
                                    page.firstCharOffset,
                                    realIdx == pages.lastIndex,
                                    realIdx,
                                    pages.size
                                )
                            }
                        }
                    }
            }

            // Flush progress immediately on pause or screen dispose
            val lifecycleOwner = LocalLifecycleOwner.current
            DisposableEffect(lifecycleOwner, pages) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_PAUSE && !hasTriggeredCrossChapter && pages.isNotEmpty()) {
                        val realIdx = currentRealPageIndex.coerceIn(0, pages.lastIndex)
                        val page = pages[realIdx]
                        onFlushProgress(
                            page.firstBlockIndex,
                            page.firstCharOffset,
                            realIdx == pages.lastIndex,
                            realIdx,
                            pages.size
                        )
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose {
                    lifecycleOwner.lifecycle.removeObserver(observer)
                    if (!hasTriggeredCrossChapter && pages.isNotEmpty()) {
                        val realIdx = currentRealPageIndex.coerceIn(0, pages.lastIndex)
                        val page = pages[realIdx]
                        onFlushProgress(
                            page.firstBlockIndex,
                            page.firstCharOffset,
                            realIdx == pages.lastIndex,
                            realIdx,
                            pages.size
                        )
                    }
                }
            }

            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 1,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(totalSlots, controlsVisible) {
                        detectTapGestures { tapOffset ->
                            val width = size.width.toFloat().coerceAtLeast(1f)
                            val ratio = tapOffset.x / width
                            when {
                                ratio < 0.28f -> {
                                    if (controlsVisible) {
                                        onHideControls()
                                    } else if (pagerState.currentPage > 0) {
                                        scope.launch {
                                            pagerState.animateScrollToPage(pagerState.currentPage - 1)
                                        }
                                    }
                                }

                                ratio > 0.72f -> {
                                    if (controlsVisible) {
                                        onHideControls()
                                    } else if (pagerState.currentPage < totalSlots - 1) {
                                        scope.launch {
                                            pagerState.animateScrollToPage(pagerState.currentPage + 1)
                                        }
                                    }
                                }

                                else -> onToggleControls()
                            }
                        }
                    }
            ) { slotIndex ->
                when {
                    hasPrevChapter && slotIndex == 0 -> {
                        ChapterTransitionPage(
                            label = "正在切换上一章",
                            chapterTitle = uiState.previousChapterTitle.orEmpty(),
                            palette = palette
                        )
                    }

                    hasNextChapter && slotIndex == prevOffset + pages.size -> {
                        ChapterTransitionPage(
                            label = "正在切换下一章",
                            chapterTitle = uiState.nextChapterTitle.orEmpty(),
                            palette = palette
                        )
                    }

                    else -> {
                        val realIdx = (slotIndex - prevOffset).coerceIn(0, pages.lastIndex)
                        val page = pages[realIdx]

                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(
                                    start = horizontalPadDp,
                                    end = horizontalPadDp,
                                    top = topPadDp,
                                    bottom = bottomPadDp
                                ),
                            verticalArrangement = Arrangement.spacedBy(paragraphSpacingDp)
                        ) {
                            if (page.showChapterHeader) {
                                Column(modifier = Modifier.padding(bottom = 8.dp)) {
                                    Text(
                                        text = uiState.currentChapter?.title.orEmpty(),
                                        style = chapterHeaderStyle
                                    )
                                    Spacer(modifier = Modifier.height(10.dp))
                                    HorizontalDivider(color = palette.secondaryText.copy(alpha = 0.25f))
                                }
                            }

                            page.slices.forEach { slice ->
                                when (slice) {
                                    is PageSlice.TextSlice -> {
                                        Text(
                                            text = slice.text,
                                            style = if (slice.isHeading) headingStyle else bodyStyle
                                        )
                                    }

                                    is PageSlice.ImageSlice -> {
                                        val imageMaxHeightDp = with(density) { slice.maxHeightPx.toDp() }
                                        ChapterIllustration(
                                            entryPath = slice.image.entryPath,
                                            caption = slice.image.caption,
                                            loadBitmap = onLoadIllustration,
                                            maxHeight = imageMaxHeightDp,
                                            secondaryTextColor = palette.secondaryText,
                                            accentColor = palette.accent,
                                            onOpenPreview = onOpenImagePreview
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChapterTransitionPage(
    label: String,
    chapterTitle: String,
    palette: ReaderPalette
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        CircularProgressIndicator(
            color = palette.accent,
            strokeWidth = 2.5.dp,
            modifier = Modifier.size(28.dp)
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = palette.secondaryText
        )
        if (chapterTitle.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = chapterTitle,
                style = MaterialTheme.typography.titleMedium,
                color = palette.text,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Vertical scrolling reader with pull-beyond-edge cross-chapter navigation
 * (pull down at chapter start -> previous chapter's end; pull up at chapter end -> next chapter).
 */
@Composable
private fun VerticalScrollReader(
    uiState: ReaderUiState,
    settings: ReaderSettings,
    palette: ReaderPalette,
    onToggleControls: () -> Unit,
    onPreviousChapter: () -> Unit,
    onPreviousChapterAtEnd: () -> Unit,
    onNextChapter: () -> Unit,
    onPositionChanged: (blockIdx: Int, scrollOffset: Int, atEnd: Boolean) -> Unit,
    onFlushProgress: (blockIdx: Int, scrollOffset: Int, atEnd: Boolean) -> Unit,
    onLoadIllustration: suspend (String) -> Bitmap?,
    onOpenImagePreview: (Bitmap, String?) -> Unit
) {
    val listState = rememberLazyListState()
    var hasRestoredScroll by remember { mutableStateOf(false) }
    var restoredVersion by remember { mutableIntStateOf(-1) }

    val density = LocalDensity.current
    val triggerThresholdPx = with(density) { 64.dp.toPx() }
    val maxPullPx = with(density) { 116.dp.toPx() }

    var topPullPx by remember(uiState.chapterLoadVersion) { mutableFloatStateOf(0f) }
    var bottomPullPx by remember(uiState.chapterLoadVersion) { mutableFloatStateOf(0f) }
    var hasTriggeredCrossChapter by remember(uiState.chapterLoadVersion) { mutableStateOf(false) }

    val hasPrevChapter = uiState.currentChapterIndex > 0
    val hasNextChapter = uiState.currentChapterIndex < uiState.chapters.lastIndex

    // Restore scroll position before enabling scroll-tracking emissions
    LaunchedEffect(uiState.chapterLoadVersion) {
        if (uiState.chapterLoadVersion > 0 && !uiState.isLoading && uiState.blocks.isNotEmpty()) {
            hasRestoredScroll = false
            topPullPx = 0f
            bottomPullPx = 0f
            if (uiState.restoreAtChapterEnd) {
                // Footer sits at index uiState.blocks.size + 1 (0 = header, 1..size = blocks)
                listState.scrollToItem(index = uiState.blocks.size + 1, scrollOffset = 0)
            } else {
                val targetBlock = uiState.restoreBlockIndex.coerceIn(0, uiState.blocks.lastIndex)
                val targetListIndex = if (targetBlock == 0) 0 else targetBlock + 1
                val targetOffset = uiState.restoreOffset.coerceAtLeast(0)
                listState.scrollToItem(index = targetListIndex, scrollOffset = targetOffset)
            }
            restoredVersion = uiState.chapterLoadVersion
            hasRestoredScroll = true
        }
    }

    // Track scroll position updates only after initial restoration completes
    LaunchedEffect(hasRestoredScroll, restoredVersion) {
        if (!hasRestoredScroll || restoredVersion != uiState.chapterLoadVersion) return@LaunchedEffect

        snapshotFlow {
            val layoutInfo = listState.layoutInfo
            val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val atEnd = !listState.canScrollForward &&
                uiState.blocks.isNotEmpty() &&
                lastVisible >= uiState.blocks.size
            val blockIdx = (listState.firstVisibleItemIndex - 1).coerceIn(0, uiState.blocks.lastIndex)
            Triple(blockIdx, listState.firstVisibleItemScrollOffset, atEnd)
        }
            .distinctUntilChanged()
            .collect { (blockIdx, scrollOffset, atEnd) ->
                onPositionChanged(blockIdx, scrollOffset, atEnd)
            }
    }

    // Flush reading progress immediately on pause or screen exit
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, listState, uiState.chapterLoadVersion) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE && hasRestoredScroll && uiState.blocks.isNotEmpty()) {
                val atEnd = !listState.canScrollForward
                val blockIdx = (listState.firstVisibleItemIndex - 1).coerceIn(0, uiState.blocks.lastIndex)
                onFlushProgress(blockIdx, listState.firstVisibleItemScrollOffset, atEnd)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (hasRestoredScroll && uiState.blocks.isNotEmpty()) {
                val atEnd = !listState.canScrollForward
                val blockIdx = (listState.firstVisibleItemIndex - 1).coerceIn(0, uiState.blocks.lastIndex)
                onFlushProgress(blockIdx, listState.firstVisibleItemScrollOffset, atEnd)
            }
        }
    }

    val nestedScrollConnection = remember(
        uiState.chapterLoadVersion,
        hasPrevChapter,
        hasNextChapter,
        triggerThresholdPx,
        maxPullPx
    ) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero

                if (bottomPullPx > 0f && available.y > 0f) {
                    val consumedY = available.y.coerceAtMost(bottomPullPx / 0.6f)
                    bottomPullPx = (bottomPullPx - consumedY * 0.6f).coerceAtLeast(0f)
                    return Offset(0f, consumedY)
                }

                if (topPullPx > 0f && available.y < 0f) {
                    val consumedY = (-available.y).coerceAtMost(topPullPx / 0.6f)
                    topPullPx = (topPullPx - consumedY * 0.6f).coerceAtLeast(0f)
                    return Offset(0f, -consumedY)
                }

                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (source != NestedScrollSource.UserInput || hasTriggeredCrossChapter) {
                    return Offset.Zero
                }

                if (available.y < 0f && hasNextChapter && !listState.canScrollForward) {
                    bottomPullPx = (bottomPullPx + (-available.y * 0.6f)).coerceAtMost(maxPullPx)
                    return Offset(0f, available.y)
                }

                if (available.y > 0f && hasPrevChapter && !listState.canScrollBackward) {
                    topPullPx = (topPullPx + (available.y * 0.6f)).coerceAtMost(maxPullPx)
                    return Offset(0f, available.y)
                }

                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (!hasTriggeredCrossChapter) {
                    when {
                        bottomPullPx >= triggerThresholdPx && hasNextChapter -> {
                            hasTriggeredCrossChapter = true
                            bottomPullPx = 0f
                            topPullPx = 0f
                            onNextChapter()
                            return available
                        }

                        topPullPx >= triggerThresholdPx && hasPrevChapter -> {
                            hasTriggeredCrossChapter = true
                            topPullPx = 0f
                            bottomPullPx = 0f
                            onPreviousChapterAtEnd()
                            return available
                        }
                    }
                }
                topPullPx = 0f
                bottomPullPx = 0f
                return Velocity.Zero
            }
        }
    }

    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(nestedScrollConnection)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onToggleControls
            )
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                top = 48.dp,
                bottom = 28.dp
            ),
            verticalArrangement = Arrangement.spacedBy((settings.fontSizeSp * 0.7f).dp)
        ) {
            item(key = "chapter_header_${uiState.currentChapterIndex}") {
                Column(modifier = Modifier.padding(bottom = 12.dp)) {
                    Text(
                        text = uiState.currentChapter?.title.orEmpty(),
                        color = palette.text,
                        fontSize = (settings.fontSizeSp + 4f).sp,
                        lineHeight = ((settings.fontSizeSp + 4f) * 1.35f).sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    HorizontalDivider(color = palette.secondaryText.copy(alpha = 0.25f))
                }
            }

            itemsIndexed(
                items = uiState.blocks,
                key = { idx, _ -> "${uiState.currentChapterIndex}_$idx" }
            ) { _, block ->
                when (block) {
                    is ChapterBlock.Text -> {
                        Text(
                            text = block.text,
                            color = palette.text,
                            fontSize = if (block.isHeading) (settings.fontSizeSp + 2f).sp else settings.fontSizeSp.sp,
                            lineHeight = if (block.isHeading) {
                                ((settings.fontSizeSp + 2f) * 1.4f).sp
                            } else {
                                (settings.fontSizeSp * settings.lineHeightMultiplier).sp
                            },
                            fontWeight = if (block.isHeading) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }

                    is ChapterBlock.Image -> {
                        ChapterIllustration(
                            entryPath = block.entryPath,
                            caption = block.caption,
                            loadBitmap = onLoadIllustration,
                            maxHeight = Dp.Unspecified,
                            secondaryTextColor = palette.secondaryText,
                            accentColor = palette.accent,
                            onOpenPreview = onOpenImagePreview
                        )
                    }
                }
            }

            item(key = "chapter_footer_${uiState.currentChapterIndex}") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 24.dp, bottom = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        OutlinedButton(
                            onClick = onPreviousChapter,
                            enabled = hasPrevChapter
                        ) {
                            Text("上一章", color = palette.text)
                        }
                        OutlinedButton(
                            onClick = onNextChapter,
                            enabled = hasNextChapter
                        ) {
                            Text("下一章", color = palette.text)
                        }
                    }

                    if (hasNextChapter) {
                        Text(
                            text = "继续上拉可自动进入下一章",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.secondaryText
                        )
                    } else {
                        Text(
                            text = "已读至全书末尾",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.secondaryText
                        )
                    }
                }
            }
        }

        // Top pull-to-previous-chapter visual indicator
        if (topPullPx > 6f && hasPrevChapter) {
            val ready = topPullPx >= triggerThresholdPx
            val fraction = (topPullPx / triggerThresholdPx).coerceIn(0f, 1f)
            EdgeChapterPullIndicator(
                isTop = true,
                ready = ready,
                fraction = fraction,
                chapterTitle = uiState.previousChapterTitle.orEmpty(),
                palette = palette,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 12.dp)
            )
        }

        // Bottom pull-to-next-chapter visual indicator
        if (bottomPullPx > 6f && hasNextChapter) {
            val ready = bottomPullPx >= triggerThresholdPx
            val fraction = (bottomPullPx / triggerThresholdPx).coerceIn(0f, 1f)
            EdgeChapterPullIndicator(
                isTop = false,
                ready = ready,
                fraction = fraction,
                chapterTitle = uiState.nextChapterTitle.orEmpty(),
                palette = palette,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 14.dp)
            )
        }
    }
}

@Composable
private fun EdgeChapterPullIndicator(
    isTop: Boolean,
    ready: Boolean,
    fraction: Float,
    chapterTitle: String,
    palette: ReaderPalette,
    modifier: Modifier = Modifier
) {
    val actionLabel = when {
        isTop && ready -> "松手返回上一章"
        isTop -> "继续下拉返回上一章"
        ready -> "松手进入下一章"
        else -> "继续上拉进入下一章"
    }

    Surface(
        color = palette.panelBackground.copy(alpha = 0.96f),
        shape = RoundedCornerShape(20.dp),
        shadowElevation = 4.dp,
        modifier = modifier.padding(horizontal = 24.dp)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = if (isTop) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward,
                    contentDescription = null,
                    tint = if (ready) palette.accent else palette.secondaryText,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = if (chapterTitle.isNotBlank()) "$actionLabel：$chapterTitle" else actionLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (ready) palette.accent else palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            LinearProgressIndicator(
                progress = { fraction },
                color = palette.accent,
                trackColor = palette.secondaryText.copy(alpha = 0.2f),
                modifier = Modifier
                    .fillMaxWidth(0.55f)
                    .height(3.dp)
            )
        }
    }
}
