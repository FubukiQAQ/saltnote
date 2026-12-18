package com.saltnote.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import com.saltnote.bridge.RenderStrokeDto
import com.saltnote.bridge.StrokeSample
import com.saltnote.ui.platform.PlatformInkSurface

internal enum class StudyInkTool { Pen, Eraser }

/** The input and dry layers share a logical plane. Persistence belongs to the caller. */
@Composable
internal fun StudyInkSurface(
    transform: PageTransform,
    strokes: List<RenderStrokeDto>,
    modifier: Modifier = Modifier,
    tool: StudyInkTool? = null,
    color: Color = Color.Black,
    width: Float = 4f,
    stylusOnlyMode: Boolean = false,
    onPanZoom: (Float, Float, Float, Float, Float) -> Unit = { _, _, _, _, _ -> },
    onStrokeCompleted: (List<List<StrokeSample>>) -> Unit = {},
    onEraserMove: (Offset) -> Unit = {},
    onInkingChanged: (Boolean) -> Unit = {},
) {
    if (transform.scale <= 0f) return
    val bounds = Rect(Offset.Zero, transform.logicalSize)
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            withTransform({
                translate(transform.origin.x, transform.origin.y)
                scale(transform.scale, transform.scale, pivot = Offset.Zero)
            }) {
                clipRect(0f, 0f, bounds.right, bounds.bottom) {
                    drawWysiwygStrokes(strokes, 0f, 0f, bounds.right, bounds.bottom)
                }
            }
        }
        if (tool != null) PlatformInkSurface(
            modifier = Modifier.fillMaxSize(),
            toolKind = if (tool == StudyInkTool.Pen) "pen" else "eraser",
            strokeColor = color,
            strokeWidth = width,
            panX = transform.origin.x,
            panY = transform.origin.y,
            zoom = transform.scale,
            stylusOnlyMode = stylusOnlyMode && tool == StudyInkTool.Pen,
            inkBounds = bounds,
            onPanZoom = onPanZoom,
            onStrokeCompleted = { points ->
                val paths = clipStudyStroke(points, bounds)
                if (paths.isNotEmpty()) onStrokeCompleted(paths)
            },
            onEraserMove = { x, y ->
                val point = Offset(x, y)
                if (bounds.includes(point)) onEraserMove(point)
            },
            onInkingStateChanged = onInkingChanged,
        )
    }
}

internal fun Rect.includes(point: Offset): Boolean =
    point.x in left..right && point.y in top..bottom

/** Each visible run is separate so exiting and re-entering doesn't create a line along the edge. */
internal fun clipStudyStroke(points: List<StrokeSample>, bounds: Rect): List<List<StrokeSample>> {
    fun StrokeSample.position() = Offset(x, y)
    val first = points.firstOrNull()?.takeIf { bounds.includes(it.position()) } ?: return emptyList()
    val paths = mutableListOf(mutableListOf(first))
    var path: MutableList<StrokeSample>? = paths.first()
    for ((from, to) in points.zipWithNext()) {
        val fromIn = bounds.includes(from.position())
        val toIn = bounds.includes(to.position())
        val visible = clipSegment(from.position(), to.position(), bounds)
        if (visible == null) {
            path = null
            continue
        }
        val (entry, exit) = visible
        if (!fromIn || path == null) {
            path = mutableListOf(interpolateStroke(from, to, entry, bounds, 0))
            paths.add(path)
        }
        if (toIn) path.add(to)
        else {
            if (exit > entry) path.add(interpolateStroke(from, to, exit, bounds, to.dtMs))
            path = null
        }
    }
    return paths
}

private fun interpolateStroke(a: StrokeSample, b: StrokeSample, t: Float, bounds: Rect, dt: Int) =
    StrokeSample(
        (a.x + (b.x - a.x) * t).coerceIn(bounds.left, bounds.right),
        (a.y + (b.y - a.y) * t).coerceIn(bounds.top, bounds.bottom),
        a.pressure + (b.pressure - a.pressure) * t,
        dt,
    )

private fun clipSegment(a: Offset, b: Offset, bounds: Rect): Pair<Float, Float>? {
    val delta = b - a
    var enter = 0f
    var leave = 1f
    fun clip(direction: Float, distance: Float): Boolean {
        if (direction == 0f) return distance >= 0f
        val t = distance / direction
        if (direction < 0f) enter = maxOf(enter, t) else leave = minOf(leave, t)
        return enter <= leave
    }
    return if (clip(-delta.x, a.x - bounds.left) && clip(delta.x, bounds.right - a.x) &&
        clip(-delta.y, a.y - bounds.top) && clip(delta.y, bounds.bottom - a.y)
    ) enter to leave else null
}
