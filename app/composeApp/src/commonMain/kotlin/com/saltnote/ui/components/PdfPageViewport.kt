package com.saltnote.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import com.saltnote.bridge.AnchorKindDto
import com.saltnote.bridge.MaterialAnchorDetailDto
import com.saltnote.bridge.NormalizedRectDto
import com.saltnote.bridge.PageGeometryDto
import com.saltnote.bridge.ReaderViewportPrefsDto
import kotlin.math.abs
import kotlin.math.roundToInt

private const val PDF_LOGICAL_LONG_EDGE = 1600f

data class PageTransform(val origin: Offset, val scale: Float, val logicalSize: Size) {
    val pixelSize get() = logicalSize * scale

    fun toViewport(point: Offset) = origin + point * scale
    fun toPage(point: Offset) = (point - origin) / scale

    fun normalizedRect(start: Offset, end: Offset): NormalizedRectDto? {
        val a = toPage(start)
        val b = toPage(end)
        if (!Rect(Offset.Zero, logicalSize).includes(a)) return null
        val left = minOf(a.x, b.x).coerceAtLeast(0f)
        val top = minOf(a.y, b.y).coerceAtLeast(0f)
        val right = maxOf(a.x, b.x).coerceAtMost(logicalSize.width)
        val bottom = maxOf(a.y, b.y).coerceAtMost(logicalSize.height)
        if ((right - left) * scale < 4f || (bottom - top) * scale < 4f) return null
        return NormalizedRectDto(left / logicalSize.width, top / logicalSize.height,
            right / logicalSize.width, bottom / logicalSize.height)
    }

    fun toViewport(rect: NormalizedRectDto) = Rect(
        toViewport(Offset(rect.x0 * logicalSize.width, rect.y0 * logicalSize.height)),
        toViewport(Offset(rect.x1 * logicalSize.width, rect.y1 * logicalSize.height)),
    )

    fun move(viewport: IntSize, current: ReaderViewportPrefsDto, pan: Offset, factor: Float, pivot: Offset): ReaderViewportPrefsDto {
        val zoom = (current.zoom * factor).coerceIn(1f, 8f)
        val nextScale = scale * zoom / current.zoom
        val nextOrigin = pivot + pan - toPage(pivot) * nextScale
        val nextSize = logicalSize * nextScale
        fun center(length: Int, page: Float, offset: Float) = if (page <= length) 0.5f
            else ((length / 2f - offset) / page).coerceIn(length / (2f * page), 1f - length / (2f * page))
        return current.copy(zoom = zoom, centerX = center(viewport.width, nextSize.width, nextOrigin.x),
            centerY = center(viewport.height, nextSize.height, nextOrigin.y))
    }

    fun zoomTo(rect: NormalizedRectDto, viewport: IntSize, current: ReaderViewportPrefsDto): ReaderViewportPrefsDto {
        val fit = pixelSize / current.zoom
        val zoom = minOf(viewport.width * 0.85f / (fit.width * (rect.x1 - rect.x0)),
            viewport.height * 0.85f / (fit.height * (rect.y1 - rect.y0)))
        return current.copy(zoom = zoom.coerceIn(1f, 8f), centerX = (rect.x0 + rect.x1) / 2f,
            centerY = (rect.y0 + rect.y1) / 2f)
    }

    companion object {
        fun fit(viewport: IntSize, aspectRatio: Float, zoom: Float, center: Offset): PageTransform {
            val aspect = aspectRatio.takeIf { it.isFinite() && it > 0 } ?: 1f
            val logical = if (aspect >= 1) Size(PDF_LOGICAL_LONG_EDGE, PDF_LOGICAL_LONG_EDGE / aspect)
                else Size(PDF_LOGICAL_LONG_EDGE * aspect, PDF_LOGICAL_LONG_EDGE)
            val scale = minOf(viewport.width / logical.width, viewport.height / logical.height) * zoom
            val size = logical * scale
            return PageTransform(
                Offset(
                    pageOrigin(viewport.width, size.width, center.x),
                    pageOrigin(viewport.height, size.height, center.y),
                ), scale, logical,
            )
        }

        private fun pageOrigin(viewport: Int, page: Float, center: Float): Float =
            if (page <= viewport) (viewport - page) / 2f
            else (viewport / 2f - center * page).coerceIn(viewport - page, 0f)
    }
}

internal fun PageGeometryDto.matchesBitmap(bitmap: ImageBitmap?): Boolean =
    bitmap != null && abs(bitmap.width - bitmap.height * aspectRatio) <= maxOf(2f, bitmap.width * 0.006f)

internal fun alignedRegion(
    detail: MaterialAnchorDetailDto?,
    geometry: PageGeometryDto?,
    fallback: String? = null,
): NormalizedRectDto? {
    val stored = detail?.geometry ?: return null
    val current = geometry ?: return null
    fun near(a: Float, b: Float) = abs(a - b) <= 0.001f
    return detail.rect?.takeIf {
        fallback == null && detail.kind == AnchorKindDto.Region &&
            current.coordVersion == stored.coordVersion && current.rotationDeg == stored.rotationDeg &&
            near(current.widthPts, stored.widthPts) && near(current.heightPts, stored.heightPts) &&
            near(current.logicalWidth, stored.logicalWidth) && near(current.logicalHeight, stored.logicalHeight) &&
            near(current.aspectRatio, stored.aspectRatio) && current.cropBox.size == 4 && stored.cropBox.size == 4 &&
            current.cropBox.zip(stored.cropBox).all { (a, b) -> near(a, b) }
    }
}

@Composable
internal fun PdfPageViewport(
    bitmap: ImageBitmap?,
    viewport: ReaderViewportPrefsDto,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    aspectRatio: Float? = null,
    onBaseWidth: (Int) -> Unit = {},
    zoomRange: ClosedFloatingPointRange<Float> = 1f..8f,
    onViewportChange: (zoom: Float, centerX: Float, centerY: Float) -> Unit,
    onPageSwipe: (Int) -> Unit,
    browseGestures: Boolean = true,
    overlay: @Composable (PageTransform) -> Unit = {},
) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    val aspect = aspectRatio ?: bitmap?.let { it.width.toFloat() / it.height } ?: 0.707f
    val center = Offset(viewport.centerX, viewport.centerY)
    val transform = PageTransform.fit(size, aspect, viewport.zoom, center)
    val fitWidth = PageTransform.fit(size, aspect, 1f, center).pixelSize.width.roundToInt()
    LaunchedEffect(fitWidth) { if (fitWidth > 0) onBaseWidth(fitWidth) }

    val currentViewport by rememberUpdatedState(viewport)
    val currentAspect by rememberUpdatedState(aspect)
    val onChange by rememberUpdatedState(onViewportChange)
    val onSwipe by rememberUpdatedState(onPageSwipe)
    Box(modifier.clipToBounds().onSizeChanged { size = it }.pointerInput(viewport.pageIndex, browseGestures) {
        if (!browseGestures) return@pointerInput
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            val viewportSize = IntSize(size.width, size.height)
            val initial = currentViewport
            val pageAspect = currentAspect
            var zoom = initial.zoom
            var page = PageTransform.fit(viewportSize, pageAspect, zoom, Offset(initial.centerX, initial.centerY))
            var totalPan = Offset.Zero
            var edgeDistance = 0f
            var translating = false
            var pinched = false
            do {
                val event = awaitPointerEvent()
                if (event.changes.any { it.isConsumed }) break
                val pan = event.calculatePan()
                val factor = event.calculateZoom()
                pinched = pinched || event.changes.count { it.pressed } > 1
                totalPan += pan
                translating = translating || totalPan.getDistance() > viewConfiguration.touchSlop ||
                    pinched && abs(factor - 1f) > 0.01f
                if (translating && page.scale > 0 && (pan != Offset.Zero || factor != 1f)) {
                    val pivot = event.calculateCentroid(useCurrent = false)
                    val point = page.toPage(pivot)
                    val nextZoom = (zoom * factor).coerceIn(zoomRange)
                    val scale = page.scale * nextZoom / zoom
                    val origin = pivot + pan - point * scale
                    val pageSize = page.logicalSize * scale
                    val next = Offset(
                        if (pageSize.width > viewportSize.width) {
                            ((viewportSize.width / 2f - origin.x) / pageSize.width)
                                .coerceIn(viewportSize.width / (2f * pageSize.width), 1f - viewportSize.width / (2f * pageSize.width))
                        } else 0.5f,
                        if (pageSize.height > viewportSize.height) {
                            ((viewportSize.height / 2f - origin.y) / pageSize.height)
                                .coerceIn(viewportSize.height / (2f * pageSize.height), 1f - viewportSize.height / (2f * pageSize.height))
                        } else 0.5f,
                    )
                    zoom = nextZoom
                    val updated = PageTransform.fit(viewportSize, pageAspect, zoom, next)
                    if (!pinched) {
                        val remaining = origin.x - updated.origin.x
                        edgeDistance = if (abs(remaining) > 0.5f) edgeDistance + remaining else 0f
                    }
                    page = updated
                    onChange(zoom, next.x, next.y)
                    event.changes.forEach { if (it.pressed) it.consume() }
                }
            } while (event.changes.any { it.pressed })
            if (!pinched && abs(totalPan.x) > abs(totalPan.y) && abs(edgeDistance) > 56 * density) {
                onSwipe(if (edgeDistance < 0) 1 else -1)
            }
        }
    }) {
        if (bitmap != null && transform.scale > 0f) {
            Canvas(Modifier.fillMaxSize().semantics {
                if (contentDescription != null) this.contentDescription = contentDescription
            }) {
                val pageSize = transform.pixelSize
                withTransform({
                    translate(transform.origin.x, transform.origin.y)
                    scale(pageSize.width / bitmap.width, pageSize.height / bitmap.height, pivot = Offset.Zero)
                }) {
                    drawImage(bitmap, dstSize = IntSize(bitmap.width, bitmap.height), filterQuality = FilterQuality.Medium)
                }
            }
        }
        Box(Modifier.fillMaxSize()) { overlay(transform) }
    }
}
