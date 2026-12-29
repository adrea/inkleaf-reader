package com.inkleaf.reader.ui.reader

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BrokenImage
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.inkleaf.reader.model.ComicPage
import com.inkleaf.reader.ui.theme.ReaderPalette
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private sealed interface ComicImageState {
    data object Loading : ComicImageState
    data class Loaded(val bitmap: Bitmap) : ComicImageState
    data object Failed : ComicImageState
}

/**
 * Full-screen edge-to-edge horizontal pager for fixed-layout / comic EPUBs.
 * Supports smooth single-finger page swiping, tap-zone navigation, and inline
 * pinch-to-zoom / double-tap zoom without needing a separate preview modal.
 */
@Composable
fun ComicHorizontalReader(
    uiState: ReaderUiState,
    palette: ReaderPalette,
    controlsVisible: Boolean,
    onToggleControls: () -> Unit,
    onHideControls: () -> Unit,
    onPageChanged: (Int) -> Unit,
    onFlushProgress: (Int) -> Unit,
    onLoadIllustration: suspend (String) -> Bitmap?
) {
    val pages = uiState.comicPages
    if (pages.isEmpty()) return

    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(
        initialPage = uiState.currentComicPageIndex.coerceIn(0, pages.lastIndex),
        pageCount = { pages.size }
    )
    var isCurrentPageZoomed by remember { mutableStateOf(false) }

    // Synchronize pager position when jumping via TOC, slider, or prev/next buttons
    LaunchedEffect(uiState.comicJumpVersion) {
        val target = uiState.currentComicPageIndex.coerceIn(0, pages.lastIndex)
        if (pagerState.currentPage != target) {
            isCurrentPageZoomed = false
            pagerState.scrollToPage(target)
        }
    }

    // Track settled page changes and reset zoom flag when swiping to a new page
    LaunchedEffect(pagerState, pages) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { settled ->
                isCurrentPageZoomed = false
                onPageChanged(settled.coerceIn(0, pages.lastIndex))
            }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, pagerState, pages) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE && pages.isNotEmpty()) {
                onFlushProgress(pagerState.currentPage.coerceIn(0, pages.lastIndex))
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (pages.isNotEmpty()) {
                onFlushProgress(pagerState.currentPage.coerceIn(0, pages.lastIndex))
            }
        }
    }

    HorizontalPager(
        state = pagerState,
        beyondViewportPageCount = 1,
        userScrollEnabled = !isCurrentPageZoomed,
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) { pageIndex ->
        val page = pages[pageIndex]
        val isActivePage = pagerState.currentPage == pageIndex

        ZoomableComicPage(
            page = page,
            isActivePage = isActivePage,
            palette = palette,
            controlsVisible = controlsVisible,
            onLoadIllustration = onLoadIllustration,
            onZoomStateChanged = { zoomed ->
                if (isActivePage) {
                    isCurrentPageZoomed = zoomed
                }
            },
            onTapPrevious = {
                if (controlsVisible) {
                    onHideControls()
                } else if (pagerState.currentPage > 0) {
                    scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) }
                }
            },
            onTapNext = {
                if (controlsVisible) {
                    onHideControls()
                } else if (pagerState.currentPage < pages.lastIndex) {
                    scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                }
            },
            onToggleControls = onToggleControls
        )
    }
}

@Composable
private fun ZoomableComicPage(
    page: ComicPage,
    isActivePage: Boolean,
    palette: ReaderPalette,
    controlsVisible: Boolean,
    onLoadIllustration: suspend (String) -> Bitmap?,
    onZoomStateChanged: (Boolean) -> Unit,
    onTapPrevious: () -> Unit,
    onTapNext: () -> Unit,
    onToggleControls: () -> Unit
) {
    val loadState by produceState<ComicImageState>(
        initialValue = ComicImageState.Loading,
        key1 = page.entryPath
    ) {
        val bmp = onLoadIllustration(page.entryPath)
        value = if (bmp != null) ComicImageState.Loaded(bmp) else ComicImageState.Failed
    }

    var scale by remember(page.entryPath) { mutableFloatStateOf(1f) }
    var offset by remember(page.entryPath) { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    // Reset zoom when scrolling away from this page
    LaunchedEffect(isActivePage) {
        if (!isActivePage && scale != 1f) {
            scale = 1f
            offset = Offset.Zero
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
            .pointerInput(page.entryPath, controlsVisible) {
                detectTapGestures(
                    onDoubleTap = { tapOffset ->
                        if (loadState !is ComicImageState.Loaded) return@detectTapGestures
                        if (scale > 1.1f) {
                            scale = 1f
                            offset = Offset.Zero
                            onZoomStateChanged(false)
                        } else {
                            val targetScale = 2.2f
                            val width = containerSize.width.toFloat().coerceAtLeast(1f)
                            val height = containerSize.height.toFloat().coerceAtLeast(1f)
                            val maxX = width * (targetScale - 1f) / 2f
                            val maxY = height * (targetScale - 1f) / 2f
                            val centerX = width / 2f
                            val centerY = height / 2f
                            scale = targetScale
                            offset = Offset(
                                x = ((centerX - tapOffset.x) * (targetScale - 1f)).coerceIn(-maxX, maxX),
                                y = ((centerY - tapOffset.y) * (targetScale - 1f)).coerceIn(-maxY, maxY)
                            )
                            onZoomStateChanged(true)
                        }
                    },
                    onTap = { tapOffset ->
                        if (scale > 1.02f) {
                            onToggleControls()
                        } else {
                            val width = size.width.toFloat().coerceAtLeast(1f)
                            val ratio = tapOffset.x / width
                            when {
                                ratio < 0.28f -> onTapPrevious()
                                ratio > 0.72f -> onTapNext()
                                else -> onToggleControls()
                            }
                        }
                    }
                )
            }
            .pointerInput(page.entryPath) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var panStarted = false
                    var accumulatedPan = Offset.Zero
                    val touchSlop = viewConfiguration.touchSlop

                    do {
                        val event = awaitPointerEvent()
                        val canceled = event.changes.any { it.isConsumed }
                        if (!canceled) {
                            val pressedCount = event.changes.count { it.pressed }
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()

                            if (pressedCount >= 2) {
                                val newScale = (scale * zoomChange).coerceIn(1f, 4f)
                                val maxX = (containerSize.width * (newScale - 1f) / 2f).coerceAtLeast(0f)
                                val maxY = (containerSize.height * (newScale - 1f) / 2f).coerceAtLeast(0f)
                                scale = newScale
                                offset = if (newScale > 1.02f) {
                                    Offset(
                                        x = (offset.x + panChange.x).coerceIn(-maxX, maxX),
                                        y = (offset.y + panChange.y).coerceIn(-maxY, maxY)
                                    )
                                } else {
                                    Offset.Zero
                                }
                                onZoomStateChanged(newScale > 1.02f)
                                event.changes.forEach { change ->
                                    if (change.positionChanged()) change.consume()
                                }
                            } else if (scale > 1.02f && panChange != Offset.Zero) {
                                accumulatedPan += panChange
                                if (!panStarted && accumulatedPan.getDistance() > touchSlop) {
                                    panStarted = true
                                }
                                if (panStarted) {
                                    val maxX = (containerSize.width * (scale - 1f) / 2f).coerceAtLeast(0f)
                                    val maxY = (containerSize.height * (scale - 1f) / 2f).coerceAtLeast(0f)
                                    offset = Offset(
                                        x = (offset.x + panChange.x).coerceIn(-maxX, maxX),
                                        y = (offset.y + panChange.y).coerceIn(-maxY, maxY)
                                    )
                                    event.changes.forEach { change ->
                                        if (change.positionChanged()) change.consume()
                                    }
                                }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center
    ) {
        when (val state = loadState) {
            ComicImageState.Loading -> {
                CircularProgressIndicator(
                    color = palette.accent,
                    strokeWidth = 2.5.dp,
                    modifier = Modifier.size(30.dp)
                )
            }

            is ComicImageState.Loaded -> {
                Image(
                    bitmap = state.bitmap.asImageBitmap(),
                    contentDescription = "第 ${page.globalPageIndex + 1} 页",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer(
                            scaleX = scale,
                            scaleY = scale,
                            translationX = offset.x,
                            translationY = offset.y
                        )
                )
            }

            ComicImageState.Failed -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Rounded.BrokenImage,
                        contentDescription = null,
                        tint = palette.secondaryText
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "无法加载第 ${page.globalPageIndex + 1} 页",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.secondaryText
                    )
                }
            }
        }
    }
}

/**
 * Full-width continuous vertical strip (webtoon) reader for fixed-layout / comic EPUBs.
 * Single tap toggles controls; double tap opens the zoomable full-screen preview.
 */
@Composable
fun ComicVerticalReader(
    uiState: ReaderUiState,
    palette: ReaderPalette,
    onToggleControls: () -> Unit,
    onPageChanged: (Int) -> Unit,
    onFlushProgress: (Int) -> Unit,
    onLoadIllustration: suspend (String) -> Bitmap?,
    onOpenImagePreview: (Bitmap, String?) -> Unit
) {
    val pages = uiState.comicPages
    if (pages.isEmpty()) return

    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = uiState.currentComicPageIndex.coerceIn(0, pages.lastIndex)
    )

    // Jump when user selects a chapter in TOC or drags the page slider
    LaunchedEffect(uiState.comicJumpVersion) {
        val target = uiState.currentComicPageIndex.coerceIn(0, pages.lastIndex)
        if (listState.firstVisibleItemIndex != target) {
            listState.scrollToItem(target)
        }
    }

    // Track current visible page (prefer the item covering the viewport center)
    LaunchedEffect(listState, pages) {
        snapshotFlow {
            val layoutInfo = listState.layoutInfo
            val visibleItems = layoutInfo.visibleItemsInfo
            if (visibleItems.isEmpty()) {
                listState.firstVisibleItemIndex
            } else if (!listState.canScrollForward && visibleItems.last().index == pages.lastIndex) {
                pages.lastIndex
            } else {
                val viewportCenter = (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2
                val centerItem = visibleItems.firstOrNull { item ->
                    item.offset <= viewportCenter && (item.offset + item.size) >= viewportCenter
                }
                (centerItem?.index ?: visibleItems.first().index)
            }.coerceIn(0, pages.lastIndex)
        }
            .distinctUntilChanged()
            .collect { currentIndex ->
                onPageChanged(currentIndex)
            }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, listState, pages) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE && pages.isNotEmpty()) {
                onFlushProgress(listState.firstVisibleItemIndex.coerceIn(0, pages.lastIndex))
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (pages.isNotEmpty()) {
                onFlushProgress(listState.firstVisibleItemIndex.coerceIn(0, pages.lastIndex))
            }
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(top = 4.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        itemsIndexed(
            items = pages,
            key = { _, page -> "${page.globalPageIndex}_${page.entryPath}" }
        ) { _, page ->
            ComicVerticalPageItem(
                page = page,
                palette = palette,
                onLoadIllustration = onLoadIllustration,
                onTap = onToggleControls,
                onDoubleTapImage = { bmp ->
                    onOpenImagePreview(bmp, "第 ${page.globalPageIndex + 1} / ${pages.size} 页")
                }
            )
        }
    }
}

@Composable
private fun ComicVerticalPageItem(
    page: ComicPage,
    palette: ReaderPalette,
    onLoadIllustration: suspend (String) -> Bitmap?,
    onTap: () -> Unit,
    onDoubleTapImage: (Bitmap) -> Unit
) {
    val loadState by produceState<ComicImageState>(
        initialValue = ComicImageState.Loading,
        key1 = page.entryPath
    ) {
        val bmp = onLoadIllustration(page.entryPath)
        value = if (bmp != null) ComicImageState.Loaded(bmp) else ComicImageState.Failed
    }

    when (val state = loadState) {
        ComicImageState.Loading -> {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.71f)
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { onTap() })
                    },
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    color = palette.accent,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(26.dp)
                )
            }
        }

        is ComicImageState.Loaded -> {
            val bmp = state.bitmap
            val ratio = if (bmp.height > 0) {
                (bmp.width.toFloat() / bmp.height.toFloat()).coerceIn(0.25f, 4f)
            } else {
                0.71f
            }
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "第 ${page.globalPageIndex + 1} 页",
                contentScale = ContentScale.FillWidth,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(ratio)
                    .pointerInput(page.entryPath) {
                        detectTapGestures(
                            onTap = { onTap() },
                            onDoubleTap = { onDoubleTapImage(bmp) }
                        )
                    }
            )
        }

        ComicImageState.Failed -> {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(160.dp)
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { onTap() })
                    },
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Rounded.BrokenImage,
                        contentDescription = null,
                        tint = palette.secondaryText
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "无法加载第 ${page.globalPageIndex + 1} 页",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.secondaryText
                    )
                }
            }
        }
    }
}
