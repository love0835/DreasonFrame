package com.dreason.frame.ui.pdf

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FindInPage
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import kotlinx.coroutines.launch

private const val MIN_SCALE = 1f
private const val MAX_SCALE = 5f
private const val DOUBLE_TAP_SCALE = 2.5f
/** Upper bound on rendered bitmap width; beyond this the bitmap is just upscaled. */
private const val MAX_RENDER_WIDTH = 2048
private val PAGE_SPACING = 8.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfReaderScreen(
    viewModel: PdfReaderViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    var showJumpDialog by remember { mutableStateOf(false) }

    // Remembered per document so a new file starts at page 1, unzoomed.
    val listState = remember(state.documentVersion) { LazyListState() }
    val scope = rememberCoroutineScope()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.open(uri)
    }
    val openPicker = { picker.launch(arrayOf("application/pdf")) }

    LaunchedEffect(state.error) {
        state.error?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.dismissError()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = state.fileName ?: "PDF 閱讀器",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = {
                    if (state.hasDocument) {
                        IconButton(onClick = { showJumpDialog = true }) {
                            Icon(Icons.Default.FindInPage, contentDescription = "跳至頁面")
                        }
                    }
                    IconButton(onClick = openPicker) {
                        Icon(Icons.Default.FolderOpen, contentDescription = "開啟檔案")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when {
                state.hasDocument -> PdfPages(
                    state = state,
                    listState = listState,
                    viewModel = viewModel,
                )
                !state.isLoading -> EmptyState(onOpen = openPicker)
            }
            if (state.isLoading) {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
            }
        }
    }

    if (showJumpDialog) {
        JumpToPageDialog(
            pageCount = state.pageCount,
            onDismiss = { showJumpDialog = false },
            onJump = { page ->
                showJumpDialog = false
                scope.launch { listState.scrollToItem(page - 1) }
            },
        )
    }
}

@Composable
private fun EmptyState(onOpen: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.Default.PictureAsPdf,
            contentDescription = null,
            modifier = Modifier.size(72.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "尚未開啟任何 PDF",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(16.dp))
        Button(onClick = onOpen) {
            Icon(Icons.Default.FolderOpen, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("選擇 PDF 檔案")
        }
    }
}

@Composable
private fun PdfPages(
    state: PdfReaderUiState,
    listState: LazyListState,
    viewModel: PdfReaderViewModel,
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val hScroll = rememberScrollState()

    // `scale` follows the fingers live; `renderScale` only updates when a gesture
    // ends, so we don't re-render every page on every frame of a pinch.
    var scale by remember(state.documentVersion) { mutableFloatStateOf(1f) }
    var renderScale by remember(state.documentVersion) { mutableFloatStateOf(1f) }

    val currentPage by remember(listState) {
        derivedStateOf {
            val info = listState.layoutInfo
            val center = (info.viewportStartOffset + info.viewportEndOffset) / 2
            info.visibleItemsInfo
                .firstOrNull { it.offset <= center && it.offset + it.size >= center }
                ?.index ?: listState.firstVisibleItemIndex
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val viewportWidthPx = constraints.maxWidth
        val renderWidthPx = (viewportWidthPx * renderScale).toInt().coerceIn(1, MAX_RENDER_WIDTH)

        /** Zooms by [factor] around [focus] (viewport coordinates), then pans by [pan]. */
        fun applyZoom(factor: Float, focus: Offset, pan: Offset = Offset.Zero) {
            val newScale = (scale * factor).coerceIn(MIN_SCALE, MAX_SCALE)
            val f = newScale / scale
            val oldX = hScroll.value
            val oldY = listState.firstVisibleItemScrollOffset
            scale = newScale
            // Keep the content under `focus` in place. Scroll limits only grow after
            // the next layout pass, so apply the offset after the frame.
            scope.launch {
                withFrameNanos { }
                hScroll.dispatchRawDelta((oldX + focus.x) * (f - 1f) - pan.x)
                listState.dispatchRawDelta((oldY + focus.y) * (f - 1f) - pan.y)
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceVariant)
                // Two-finger pinch/pan. Observed on the Initial pass so it takes
                // priority over the scroll containers; single-finger drags pass through.
                .pointerInput(state.documentVersion) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        var transformed = false
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.count { it.pressed } >= 2) {
                                val zoom = event.calculateZoom()
                                val pan = event.calculatePan()
                                if (zoom != 1f || pan != Offset.Zero) {
                                    applyZoom(zoom, event.calculateCentroid(useCurrent = true), pan)
                                    transformed = true
                                }
                                event.changes.forEach { it.consume() }
                            }
                        } while (event.changes.any { it.pressed })
                        if (transformed) renderScale = scale
                    }
                }
                .pointerInput(state.documentVersion) {
                    detectTapGestures(
                        onDoubleTap = { tap ->
                            val target = if (scale > 1.05f) MIN_SCALE else DOUBLE_TAP_SCALE
                            applyZoom(target / scale, tap)
                            renderScale = target
                        },
                    )
                },
        ) {
            val pageWidth = with(density) { (viewportWidthPx * scale).toDp() }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .horizontalScroll(hScroll),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .width(pageWidth)
                        .fillMaxHeight(),
                    contentPadding = PaddingValues(vertical = PAGE_SPACING),
                    verticalArrangement = Arrangement.spacedBy(PAGE_SPACING),
                ) {
                    itemsIndexed(state.pageSizes) { index, pageSize ->
                        PdfPage(
                            index = index,
                            pageSize = pageSize,
                            renderWidthPx = renderWidthPx,
                            documentVersion = state.documentVersion,
                            viewModel = viewModel,
                        )
                    }
                }
            }

            PageIndicator(
                current = currentPage + 1,
                total = state.pageCount,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 16.dp),
            )
        }
    }
}

@Composable
private fun PdfPage(
    index: Int,
    pageSize: PageSize,
    renderWidthPx: Int,
    documentVersion: Int,
    viewModel: PdfReaderViewModel,
) {
    // Keep showing the previous bitmap (scaled) while a sharper one renders.
    var bitmap by remember(index, documentVersion) {
        mutableStateOf<Bitmap?>(viewModel.cachedPage(index, renderWidthPx))
    }
    LaunchedEffect(index, renderWidthPx, documentVersion) {
        viewModel.renderPage(index, renderWidthPx)?.let { bitmap = it }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(pageSize.aspectRatio)
            .background(Color.White),
        contentAlignment = Alignment.Center,
    ) {
        val current = bitmap
        if (current != null) {
            Image(
                bitmap = current.asImageBitmap(),
                contentDescription = "第 ${index + 1} 頁",
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            CircularProgressIndicator(modifier = Modifier.size(32.dp))
        }
    }
}

@Composable
private fun PageIndicator(current: Int, total: Int, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.8f),
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
    ) {
        Text(
            text = "$current / $total",
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun JumpToPageDialog(
    pageCount: Int,
    onDismiss: () -> Unit,
    onJump: (Int) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    val page = text.toIntOrNull()
    val valid = page != null && page in 1..pageCount

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("跳至頁面") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.filter(Char::isDigit).take(6) },
                label = { Text("頁碼（1–$pageCount）") },
                singleLine = true,
                isError = text.isNotEmpty() && !valid,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        },
        confirmButton = {
            TextButton(onClick = { page?.let(onJump) }, enabled = valid) { Text("前往") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}
