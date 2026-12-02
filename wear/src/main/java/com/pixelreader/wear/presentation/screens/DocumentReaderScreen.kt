package com.pixelreader.wear.presentation.screens

import android.app.Activity
import android.graphics.Bitmap
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Brightness4
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.Text
import com.pixelreader.shared.model.DocumentType
import com.pixelreader.wear.data.StoredDocumentRecord
import com.pixelreader.wear.reader.PdfPageManager
import com.pixelreader.wear.reader.WordBlock
import com.pixelreader.wear.reader.WordDocumentParser
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import java.io.File

private const val MIN_ZOOM = 1.0f
private const val MAX_ZOOM = 4.5f
private const val DOUBLE_TAP_ZOOM = 2.2f

@Composable
fun DocumentReaderScreen(
    record: StoredDocumentRecord,
    rotaryEvents: SharedFlow<Float>,
    rotarySpeed: Float,
    keepScreenAwake: Boolean,
    darkMode: Boolean,
    onToggleDarkMode: () -> Unit,
    onClose: () -> Unit,
    onDelete: (String) -> Unit
) {
    // Guarantee the screen NEVER turns off, dims, or enters ambient clock mode while reading
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(view, keepScreenAwake) {
        view.keepScreenOn = keepScreenAwake
        onDispose { view.keepScreenOn = false }
    }

    DisposableEffect(lifecycleOwner, keepScreenAwake) {
        val window = (context as? Activity)?.window
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && keepScreenAwake) {
                window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else if (event == Lifecycle.Event.ON_PAUSE) {
                window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        if (keepScreenAwake) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    val scaleAnim = remember(record.document.id) { Animatable(1f) }
    val offsetAnim = remember(record.document.id) { Animatable(Offset.Zero, Offset.VectorConverter) }
    val currentScale = scaleAnim.value
    val currentOffset = offsetAnim.value

    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    // Prevent accidental exit when zoomed in: back gesture zooms back out to 1.0x first
    BackHandler(enabled = currentScale > 1.05f) {
        coroutineScope.launch {
            launch { scaleAnim.animateTo(MIN_ZOOM, spring(stiffness = Spring.StiffnessMediumLow)) }
            launch { offsetAnim.animateTo(Offset.Zero, spring(stiffness = Spring.StiffnessMediumLow)) }
        }
    }

    // 2 discrete resolution tiers (debounced so zooming never triggers re-renders mid-gesture)
    val baseWidthPx = remember(containerSize.width) {
        if (containerSize.width > 0) containerSize.width else 454
    }
    var settledRenderWidthPx by remember(baseWidthPx) { mutableIntStateOf(baseWidthPx) }
    LaunchedEffect(currentScale, baseWidthPx) {
        if (currentScale <= 1.35f) {
            settledRenderWidthPx = baseWidthPx
        } else {
            delay(250)
            settledRenderWidthPx = (baseWidthPx * 2).coerceAtMost(960)
        }
    }

    var showControls by remember { mutableStateOf(true) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var lastInteractionTime by remember { mutableLongStateOf(System.currentTimeMillis()) }

    fun markActivity() {
        lastInteractionTime = System.currentTimeMillis()
        showControls = true
    }

    // Auto-hide HUD after 2 seconds so no UI or clock covers the text
    LaunchedEffect(lastInteractionTime, showControls, showDeleteConfirm) {
        if (showControls && !showDeleteConfirm) {
            delay(2000)
            if (System.currentTimeMillis() - lastInteractionTime >= 1950) {
                showControls = false
            }
        }
    }

    // Synchronous zero-latency watch wheel (rotary / crown / bezel) scrolling
    LaunchedEffect(rotaryEvents, rotarySpeed) {
        rotaryEvents.collect { delta ->
            listState.dispatchRawDelta(delta * 96f * rotarySpeed)
        }
    }

    fun clampOffset(candidate: Offset, scale: Float): Offset {
        if (scale <= 1.01f || containerSize.width == 0 || containerSize.height == 0) {
            return Offset.Zero
        }
        val maxX = (containerSize.width * (scale - 1f)) / 2f
        val maxY = (containerSize.height * (scale - 1f)) / 2f
        return Offset(
            x = candidate.x.coerceIn(-maxX, maxX),
            y = candidate.y.coerceIn(-maxY, maxY)
        )
    }

    val backgroundColor = if (darkMode) Color(0xFF111318) else Color(0xFFF7F7F7)

    val pdfManager = remember(record.document.id) {
        if (record.document.type == DocumentType.PDF) {
            PdfPageManager(File(record.filePath))
        } else {
            null
        }
    }
    DisposableEffect(pdfManager) {
        onDispose { pdfManager?.close() }
    }

    val wordBlocks by produceState<List<WordBlock>?>(initialValue = null, record.document.id) {
        value = if (record.document.type != DocumentType.PDF) {
            WordDocumentParser.parse(File(record.filePath), record.document.type)
        } else {
            null
        }
    }

    val currentPageNumber by remember {
        derivedStateOf { (listState.firstVisibleItemIndex + 1).coerceAtLeast(1) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(backgroundColor)
            .onSizeChanged { containerSize = it }
            .pointerInput(record.document.id) {
                detectTapGestures(
                    onTap = {
                        if (showControls) showControls = false else markActivity()
                    },
                    onDoubleTap = { tapOffset ->
                        coroutineScope.launch {
                            if (scaleAnim.value > 1.2f) {
                                launch { scaleAnim.animateTo(MIN_ZOOM, spring(stiffness = Spring.StiffnessMediumLow)) }
                                launch { offsetAnim.animateTo(Offset.Zero, spring(stiffness = Spring.StiffnessMediumLow)) }
                            } else {
                                val newScale = DOUBLE_TAP_ZOOM
                                val center = Offset(containerSize.width / 2f, containerSize.height / 2f)
                                val deltaFromCenter = tapOffset - center
                                val targetOff = clampOffset(-deltaFromCenter * (newScale - 1f), newScale)
                                launch { scaleAnim.animateTo(newScale, spring(stiffness = Spring.StiffnessMediumLow)) }
                                launch { offsetAnim.animateTo(targetOff, spring(stiffness = Spring.StiffnessMediumLow)) }
                            }
                        }
                    }
                )
            }
            .pointerInput(record.document.id) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pointerCount = event.changes.count { it.pressed }
                        val isZoomed = scaleAnim.value > 1.02f

                        if (pointerCount >= 2 || isZoomed) {
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()

                            if (zoomChange != 1f || panChange != Offset.Zero) {
                                val newScale = (scaleAnim.value * zoomChange).coerceIn(MIN_ZOOM, MAX_ZOOM)
                                val maxX = (containerSize.width * (newScale - 1f)) / 2f
                                val maxY = (containerSize.height * (newScale - 1f)) / 2f

                                val rawNext = offsetAnim.value + panChange
                                val clampedX = if (newScale <= 1.01f) 0f else rawNext.x.coerceIn(-maxX, maxX)
                                val clampedY = if (newScale <= 1.01f) 0f else rawNext.y.coerceIn(-maxY, maxY)

                                // Pass vertical pan past the viewport edge into LazyColumn so you can scroll pages while zoomed in!
                                val overflowY = rawNext.y - clampedY
                                if (overflowY != 0f && newScale > 1.01f) {
                                    listState.dispatchRawDelta(-overflowY / newScale)
                                }

                                coroutineScope.launch {
                                    scaleAnim.snapTo(newScale)
                                    offsetAnim.snapTo(Offset(clampedX, clampedY))
                                }

                                // Consume all events while zoomed or pinching so Wear OS never triggers accidental back-swipe
                                event.changes.forEach { it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = currentScale
                    scaleY = currentScale
                    translationX = currentOffset.x
                    translationY = currentOffset.y
                }
        ) {
            if (pdfManager != null) {
                val pageCount = pdfManager.pageCount
                if (pageCount <= 0) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "Unable to render PDF",
                            color = if (darkMode) Color.White else Color.Black,
                            fontSize = 13.sp
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        userScrollEnabled = currentScale <= 1.02f,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(vertical = 12.dp, horizontal = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(pageCount, key = { it }) { pageIndex ->
                            PdfPageItem(
                                pdfManager = pdfManager,
                                pageIndex = pageIndex,
                                pageCount = pageCount,
                                baseWidthPx = baseWidthPx,
                                targetWidthPx = settledRenderWidthPx,
                                darkMode = darkMode
                            )
                        }
                    }
                }
            } else {
                val blocks = wordBlocks
                if (blocks == null) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(
                            indicatorColor = Color(0xFF42A5F5),
                            modifier = Modifier.size(32.dp)
                        )
                    }
                } else {
                    val textColor = if (darkMode) Color(0xFFECEFF1) else Color(0xFF1A1C1E)
                    val headingColor = if (darkMode) Color(0xFF90CAF9) else Color(0xFF0D47A1)
                    val cardBg = if (darkMode) Color(0xFF1C2028) else Color(0xFFFFFFFF)

                    LazyColumn(
                        state = listState,
                        userScrollEnabled = currentScale <= 1.02f,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 28.dp, bottom = 36.dp, start = 18.dp, end = 18.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        itemsIndexed(blocks) { _, block ->
                            when (block) {
                                is WordBlock.Heading -> {
                                    Text(
                                        text = block.text,
                                        color = headingColor,
                                        fontSize = when (block.level) {
                                            1 -> 16.sp
                                            2 -> 14.sp
                                            else -> 13.sp
                                        },
                                        fontWeight = FontWeight.Bold,
                                        lineHeight = 20.sp
                                    )
                                }
                                is WordBlock.Paragraph -> {
                                    val annotated = remember(block) {
                                        buildAnnotatedString {
                                            if (block.isBullet) append("• ")
                                            for (run in block.runs) {
                                                withStyle(
                                                    SpanStyle(
                                                        fontWeight = if (run.bold) FontWeight.Bold else FontWeight.Normal,
                                                        fontStyle = if (run.italic) FontStyle.Italic else FontStyle.Normal,
                                                        textDecoration = if (run.underline) TextDecoration.Underline else TextDecoration.None
                                                    )
                                                ) {
                                                    append(run.text)
                                                }
                                            }
                                        }
                                    }
                                    Text(
                                        text = annotated,
                                        color = textColor,
                                        fontSize = 12.sp,
                                        lineHeight = 17.sp
                                    )
                                }
                                is WordBlock.TableBlock -> {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(cardBg, RoundedCornerShape(6.dp))
                                            .padding(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        block.rows.forEach { row ->
                                            Text(
                                                text = row.joinToString(" | "),
                                                color = textColor,
                                                fontSize = 11.sp,
                                                lineHeight = 14.sp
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

        // Minimal Auto-Hiding HUD (no clock!)
        AnimatedVisibility(
            visible = showControls && !showDeleteConfirm,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(250)),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Row(
                modifier = Modifier
                    .padding(top = 10.dp)
                    .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(20.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable { onClose() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                }

                val label = if (pdfManager != null && pdfManager.pageCount > 0) {
                    "$currentPageNumber/${pdfManager.pageCount}"
                } else {
                    record.document.type.displayName
                }
                Text(
                    text = if (currentScale > 1.05f) "$label • ${String.format("%.1fx", currentScale)}" else label,
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )

                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable {
                            markActivity()
                            onToggleDarkMode()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Brightness4,
                        contentDescription = "Paper Mode",
                        tint = Color(0xFF90CAF9),
                        modifier = Modifier.size(15.dp)
                    )
                }

                if (currentScale > 1.05f) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.14f))
                            .clickable {
                                coroutineScope.launch {
                                    launch { scaleAnim.animateTo(MIN_ZOOM, spring(stiffness = Spring.StiffnessMediumLow)) }
                                    launch { offsetAnim.animateTo(Offset.Zero, spring(stiffness = Spring.StiffnessMediumLow)) }
                                }
                                markActivity()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.ZoomOutMap,
                            contentDescription = "Reset Zoom",
                            tint = Color.White,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFE53935).copy(alpha = 0.25f))
                            .clickable { showDeleteConfirm = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Delete",
                            tint = Color(0xFFFF8A80),
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
        }

        if (showDeleteConfirm) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.88f)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(
                        text = "Delete file?",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color(0xFF37474F))
                                .clickable { showDeleteConfirm = false }
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text("Cancel", color = Color.White, fontSize = 12.sp)
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color(0xFFE53935))
                                .clickable {
                                    showDeleteConfirm = false
                                    onDelete(record.document.id)
                                }
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text("Delete", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfPageItem(
    pdfManager: PdfPageManager,
    pageIndex: Int,
    pageCount: Int,
    baseWidthPx: Int,
    targetWidthPx: Int,
    darkMode: Boolean
) {
    val aspectRatio by produceState(initialValue = 0.707f, pageIndex) {
        value = pdfManager.getPageAspectRatio(pageIndex)
    }

    var bitmap by remember(pageIndex, darkMode) {
        mutableStateOf(
            pdfManager.getCachedPage(pageIndex, targetWidthPx, darkMode)
                ?: pdfManager.getCachedPage(pageIndex, baseWidthPx, darkMode)
        )
    }

    LaunchedEffect(pageIndex, targetWidthPx, darkMode) {
        val rendered = pdfManager.renderPage(pageIndex, targetWidthPx, darkMode)
        if (rendered != null) {
            bitmap = rendered
        }
        if (pageIndex + 1 < pageCount) {
            launch {
                pdfManager.renderPage(pageIndex + 1, baseWidthPx, darkMode)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(aspectRatio.coerceIn(0.4f, 2.0f))
            .background(if (darkMode) Color(0xFF1A1D24) else Color.White, RoundedCornerShape(4.dp)),
        contentAlignment = Alignment.Center
    ) {
        val bmp = bitmap
        if (bmp != null && !bmp.isRecycled) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "Page ${pageIndex + 1}",
                contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            CircularProgressIndicator(
                indicatorColor = Color(0xFF42A5F5),
                modifier = Modifier.size(22.dp)
            )
        }
    }
}
