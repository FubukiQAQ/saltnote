package com.saltnote.desktop

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.saltnote.ui.components.SaltCrystalLogo
import com.saltnote.ui.i18n.AppLanguage
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.state.MaterialStudyWorkspace
import com.saltnote.ui.state.NavTab
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltMotion
import com.saltnote.ui.theme.SaltTheme
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Frame
import java.awt.GraphicsEnvironment
import java.awt.MouseInfo
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.awt.event.WindowStateListener
import javax.swing.SwingUtilities
import kotlin.math.hypot
import kotlin.math.roundToInt

internal const val DESKTOP_MIN_WINDOW_WIDTH = 360
internal const val DESKTOP_MIN_WINDOW_HEIGHT = 560
internal val DESKTOP_TITLE_BAR_HEIGHT = 36.dp
private val CAPTION_BUTTON_WIDTH = 46.dp

internal enum class WindowResizeEdge {
    North,
    South,
    East,
    West,
    NorthWest,
    NorthEast,
    SouthWest,
    SouthEast,
}

internal data class WindowRect(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
)

internal fun isWindowsDesktopPlatform(): Boolean =
    (System.getProperty("os.name") ?: "").lowercase().contains("win")

internal fun argbToWin32ColorRef(argb: Int): Int {
    val r = (argb ushr 16) and 0xFF
    val g = (argb ushr 8) and 0xFF
    val b = argb and 0xFF
    return (b shl 16) or (g shl 8) or r
}

internal fun computeResizedWindowRect(
    start: WindowRect,
    edge: WindowResizeEdge,
    dx: Int,
    dy: Int,
    minWidth: Int = DESKTOP_MIN_WINDOW_WIDTH,
    minHeight: Int = DESKTOP_MIN_WINDOW_HEIGHT,
): WindowRect {
    var x = start.x
    var y = start.y
    var width = start.width
    var height = start.height
    val right = start.x + start.width
    val bottom = start.y + start.height

    when (edge) {
        WindowResizeEdge.East,
        WindowResizeEdge.NorthEast,
        WindowResizeEdge.SouthEast,
        -> {
            width = (start.width + dx).coerceAtLeast(minWidth)
        }
        WindowResizeEdge.West,
        WindowResizeEdge.NorthWest,
        WindowResizeEdge.SouthWest,
        -> {
            width = (start.width - dx).coerceAtLeast(minWidth)
            x = right - width
        }
        else -> Unit
    }

    when (edge) {
        WindowResizeEdge.South,
        WindowResizeEdge.SouthEast,
        WindowResizeEdge.SouthWest,
        -> {
            height = (start.height + dy).coerceAtLeast(minHeight)
        }
        WindowResizeEdge.North,
        WindowResizeEdge.NorthEast,
        WindowResizeEdge.NorthWest,
        -> {
            height = (start.height - dy).coerceAtLeast(minHeight)
            y = bottom - height
        }
        else -> Unit
    }

    return WindowRect(x = x, y = y, width = width, height = height)
}

internal fun computeDragUnmaximizedRect(
    pointerX: Int,
    pointerY: Int,
    maximizedRect: WindowRect,
    restoreWidth: Int,
    restoreHeight: Int,
    workAreaTop: Int,
): WindowRect {
    val targetWidth = restoreWidth.coerceAtLeast(DESKTOP_MIN_WINDOW_WIDTH)
    val targetHeight = restoreHeight.coerceAtLeast(DESKTOP_MIN_WINDOW_HEIGHT)
    val fraction = ((pointerX - maximizedRect.x).toDouble() / maximizedRect.width.coerceAtLeast(1))
        .coerceIn(0.15, 0.85)
    val newX = (pointerX - targetWidth * fraction).roundToInt()
    val newY = (pointerY - 18).coerceAtLeast(workAreaTop)
    return WindowRect(x = newX, y = newY, width = targetWidth, height = targetHeight)
}

internal fun clampRestoreRectToScreens(
    saved: WindowRect,
    screens: List<WindowRect>,
    fallbackUsable: WindowRect,
): WindowRect {
    val visibleEnough = screens.any { screen ->
        val overlapX = minOf(saved.x + saved.width, screen.x + screen.width) - maxOf(saved.x, screen.x)
        val overlapY = minOf(saved.y + saved.height, screen.y + screen.height) - maxOf(saved.y, screen.y)
        val titleVisible = saved.y >= screen.y - 8 && saved.y <= screen.y + screen.height - 36
        overlapX >= 80 && overlapY >= 48 && titleVisible
    }
    if (visibleEnough) return saved
    val clampedWidth = saved.width.coerceIn(
        DESKTOP_MIN_WINDOW_WIDTH,
        fallbackUsable.width.coerceAtLeast(DESKTOP_MIN_WINDOW_WIDTH),
    )
    val clampedHeight = saved.height.coerceIn(
        DESKTOP_MIN_WINDOW_HEIGHT,
        fallbackUsable.height.coerceAtLeast(DESKTOP_MIN_WINDOW_HEIGHT),
    )
    val maxX = (fallbackUsable.x + fallbackUsable.width - clampedWidth).coerceAtLeast(fallbackUsable.x)
    val maxY = (fallbackUsable.y + fallbackUsable.height - clampedHeight).coerceAtLeast(fallbackUsable.y)
    return WindowRect(
        x = saved.x.coerceIn(fallbackUsable.x, maxX),
        y = saved.y.coerceIn(fallbackUsable.y, maxY),
        width = clampedWidth,
        height = clampedHeight,
    )
}

private fun Rectangle.toWindowRect(): WindowRect = WindowRect(x, y, width, height)
private fun WindowRect.toAwtRectangle(): Rectangle = Rectangle(x, y, width, height)

private fun usableMonitorBounds(window: ComposeWindow): Rectangle {
    val gc = window.graphicsConfiguration
        ?: GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration
    val screen = gc.bounds
    val insets = Toolkit.getDefaultToolkit().getScreenInsets(gc)
    return Rectangle(
        screen.x + insets.left,
        screen.y + insets.top,
        (screen.width - insets.left - insets.right).coerceAtLeast(DESKTOP_MIN_WINDOW_WIDTH),
        (screen.height - insets.top - insets.bottom).coerceAtLeast(DESKTOP_MIN_WINDOW_HEIGHT),
    )
}

@Stable
internal class DesktopWindowController(
    private val window: ComposeWindow,
) {
    var isMaximized by mutableStateOf(false)
        private set

    private var restoreBounds: WindowRect? = null

    init {
        window.minimumSize = Dimension(DESKTOP_MIN_WINDOW_WIDTH, DESKTOP_MIN_WINDOW_HEIGHT)
    }

    fun minimize() {
        window.extendedState = window.extendedState or Frame.ICONIFIED
    }

    fun toggleMaximize() {
        if (isMaximized) {
            restore()
        } else {
            maximize()
        }
    }

    fun maximize() {
        if (isMaximized) return
        val current = window.bounds.toWindowRect()
        if (current.width >= DESKTOP_MIN_WINDOW_WIDTH && current.height >= DESKTOP_MIN_WINDOW_HEIGHT) {
            restoreBounds = current
        }
        window.bounds = usableMonitorBounds(window)
        isMaximized = true
    }

    fun restore() {
        if (!isMaximized) return
        val usable = usableMonitorBounds(window)
        val saved = restoreBounds ?: WindowRect(
            x = usable.x + ((usable.width - 1280).coerceAtLeast(0)) / 2,
            y = usable.y + ((usable.height - 820).coerceAtLeast(0)) / 2,
            width = 1280.coerceAtMost(usable.width),
            height = 820.coerceAtMost(usable.height),
        )
        val screens = runCatching {
            GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices
                .map { it.defaultConfiguration.bounds.toWindowRect() }
        }.getOrDefault(listOf(usable.toWindowRect()))
        val safeBounds = clampRestoreRectToScreens(saved, screens, usable.toWindowRect())
        window.bounds = safeBounds.toAwtRectangle()
        isMaximized = false
    }

    fun handleWindowStateChanged() {
        val state = window.extendedState
        if ((state and Frame.MAXIMIZED_BOTH) != 0) {
            // Intercept OS-triggered maximize (e.g. Win+Up) on undecorated windows so we
            // respect the monitor work area and never cover the Windows taskbar.
            window.extendedState = state and Frame.MAXIMIZED_BOTH.inv()
            if (!isMaximized) {
                maximize()
            } else {
                window.bounds = usableMonitorBounds(window)
            }
        }
    }

    fun restoreForDrag(pointerX: Int, pointerY: Int): WindowRect {
        val usable = usableMonitorBounds(window)
        val maxRect = window.bounds.toWindowRect()
        val saved = restoreBounds
        val restored = computeDragUnmaximizedRect(
            pointerX = pointerX,
            pointerY = pointerY,
            maximizedRect = maxRect,
            restoreWidth = saved?.width ?: 1280.coerceAtMost(usable.width),
            restoreHeight = saved?.height ?: 820.coerceAtMost(usable.height),
            workAreaTop = usable.y,
        )
        window.bounds = restored.toAwtRectangle()
        isMaximized = false
        return restored
    }

    fun currentBounds(): WindowRect = window.bounds.toWindowRect()

    fun setLocation(x: Int, y: Int) {
        window.setLocation(x, y)
    }

    fun setBounds(rect: WindowRect) {
        window.bounds = rect.toAwtRectangle()
    }
}

private interface Win32DwmApi : StdCallLibrary {
    fun DwmSetWindowAttribute(
        hwnd: WinDef.HWND,
        dwAttribute: Int,
        pvAttribute: Pointer,
        cbAttribute: Int,
    ): Int
}

internal object WindowsDwmHelper {
    private const val DWMWA_USE_IMMERSIVE_DARK_MODE = 20
    private const val DWMWA_WINDOW_CORNER_PREFERENCE = 33
    private const val DWMWA_BORDER_COLOR = 34
    private const val DWMWCP_DONOTROUND = 1
    private const val DWMWCP_ROUND = 2
    private const val DWMWA_COLOR_NONE = 0xFFFFFFFE.toInt()

    private val dwmApi: Win32DwmApi? by lazy {
        if (!isWindowsDesktopPlatform()) {
            null
        } else {
            runCatching { Native.load("dwmapi", Win32DwmApi::class.java) }.getOrNull()
        }
    }

    fun applyChromeAttributes(
        window: ComposeWindow,
        darkTheme: Boolean,
        isMaximized: Boolean,
        borderArgb: Int,
    ) {
        val api = dwmApi ?: return
        if (!window.isDisplayable) return
        runCatching {
            val pointer = Native.getComponentPointer(window) ?: return
            val hwnd = WinDef.HWND(pointer)
            setIntAttr(api, hwnd, DWMWA_USE_IMMERSIVE_DARK_MODE, if (darkTheme) 1 else 0)
            setIntAttr(
                api,
                hwnd,
                DWMWA_WINDOW_CORNER_PREFERENCE,
                if (isMaximized) DWMWCP_DONOTROUND else DWMWCP_ROUND,
            )
            setIntAttr(
                api,
                hwnd,
                DWMWA_BORDER_COLOR,
                if (isMaximized) DWMWA_COLOR_NONE else argbToWin32ColorRef(borderArgb),
            )
        }
    }

    private fun setIntAttr(api: Win32DwmApi, hwnd: WinDef.HWND, attr: Int, value: Int) {
        val ref = IntByReference(value)
        api.DwmSetWindowAttribute(hwnd, attr, ref.pointer, 4)
    }
}

private data class WindowControlLabels(
    val minimize: String,
    val maximize: String,
    val restore: String,
    val close: String,
)

private fun windowControlLabelsFor(language: AppLanguage): WindowControlLabels = when (language) {
    AppLanguage.ZhCn -> WindowControlLabels("最小化", "最大化", "还原", "关闭")
    AppLanguage.ZhTw -> WindowControlLabels("最小化", "最大化", "還原", "關閉")
    AppLanguage.Ja -> WindowControlLabels("最小化", "最大化", "元に戻す", "閉じる")
    AppLanguage.Ko -> WindowControlLabels("최소화", "최대화", "복원", "닫기")
    else -> WindowControlLabels("Minimize", "Maximize", "Restore", "Close")
}

@Composable
internal fun WindowsFramelessWindowFrame(
    window: ComposeWindow,
    state: SaltAppState,
    onRequestClose: () -> Unit,
    content: @Composable () -> Unit,
) {
    val controller = remember(window) { DesktopWindowController(window) }
    val colors = SaltTheme.colors
    val isMaximized = controller.isMaximized
    val borderArgb = colors.border.toArgb()
    val latestDark by rememberUpdatedState(colors.isDark)
    val latestMaximized by rememberUpdatedState(isMaximized)
    val latestBorderArgb by rememberUpdatedState(borderArgb)

    fun applyDwmNow() {
        WindowsDwmHelper.applyChromeAttributes(
            window = window,
            darkTheme = latestDark,
            isMaximized = latestMaximized,
            borderArgb = latestBorderArgb,
        )
    }

    DisposableEffect(window, controller) {
        val stateListener = WindowStateListener {
            controller.handleWindowStateChanged()
        }
        val openListener = object : WindowAdapter() {
            override fun windowOpened(e: WindowEvent?) = applyDwmNow()
        }
        val hierarchyListener = HierarchyListener { ev ->
            if ((ev.changeFlags and HierarchyEvent.DISPLAYABILITY_CHANGED.toLong()) != 0L && window.isDisplayable) {
                applyDwmNow()
            }
        }
        window.addWindowStateListener(stateListener)
        window.addWindowListener(openListener)
        window.addHierarchyListener(hierarchyListener)
        onDispose {
            window.removeWindowStateListener(stateListener)
            window.removeWindowListener(openListener)
            window.removeHierarchyListener(hierarchyListener)
        }
    }

    LaunchedEffect(window, colors.isDark, isMaximized, borderArgb) {
        if (window.isDisplayable) {
            applyDwmNow()
        } else {
            SwingUtilities.invokeLater { applyDwmNow() }
        }
    }

    val outerModifier = if (isMaximized) {
        Modifier.fillMaxSize().background(colors.paper)
    } else {
        Modifier
            .fillMaxSize()
            .background(colors.paper)
            .border(1.dp, colors.border)
    }

    Box(modifier = outerModifier) {
        Column(modifier = Modifier.fillMaxSize()) {
            SaltDesktopTitleBar(
                state = state,
                controller = controller,
                onRequestClose = onRequestClose,
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                content()
            }
        }

        if (!isMaximized) {
            WindowResizeHandles(controller = controller)
        }
    }
}

@Composable
private fun SaltDesktopTitleBar(
    state: SaltAppState,
    controller: DesktopWindowController,
    onRequestClose: () -> Unit,
) {
    val colors = SaltTheme.colors
    val fonts = SaltTheme.fonts
    val strings = LocalSaltStrings.current
    val controlLabels = remember(state.activeAppLanguage) {
        windowControlLabelsFor(state.activeAppLanguage)
    }
    val contextLabel = resolveTitleBarContextLabel(state)

    Column(modifier = Modifier.fillMaxWidth()) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(DESKTOP_TITLE_BAR_HEIGHT)
                .background(colors.nav),
        ) {
            val showCenterCommandPill = maxWidth >= 680.dp && !state.isClosedBookExamActive

            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Left brand + context + flexible drag area
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .windowDragGesture(controller)
                        .padding(start = 12.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    SaltCrystalLogo(
                        size = 15.dp,
                        monochromeTint = colors.secondary,
                    )
                    Text(
                        text = "SaltNote",
                        fontFamily = fonts.displayLatin,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        lineHeight = 16.sp,
                        color = colors.title,
                        maxLines = 1,
                    )
                    if (contextLabel.isNotBlank()) {
                        Text(
                            text = "·",
                            fontSize = 12.sp,
                            color = colors.tertiary,
                            maxLines = 1,
                        )
                        Text(
                            text = contextLabel,
                            fontFamily = fonts.ui,
                            fontWeight = FontWeight.Normal,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = colors.secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // Center command palette quick trigger (flanked by draggable zones)
                if (showCenterCommandPill) {
                    TitleBarCommandTrigger(
                        placeholder = strings.searchPlaceholder,
                        shortcutLabel = "Ctrl+K",
                        onClick = { state.showCommandPalette = !state.showCommandPalette },
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .windowDragGesture(controller),
                    )
                }

                // Right Windows-style custom caption buttons
                Row(
                    modifier = Modifier.fillMaxHeight(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    WindowCaptionButton(
                        contentDescription = controlLabels.minimize,
                        isClose = false,
                        onClick = controller::minimize,
                    ) { strokeColor ->
                        Canvas(modifier = Modifier.size(10.dp)) {
                            val y = size.height / 2f
                            drawLine(
                                color = strokeColor,
                                start = Offset(0f, y),
                                end = Offset(size.width, y),
                                strokeWidth = 1.25.dp.toPx(),
                                cap = StrokeCap.Round,
                            )
                        }
                    }

                    WindowCaptionButton(
                        contentDescription = if (controller.isMaximized) {
                            controlLabels.restore
                        } else {
                            controlLabels.maximize
                        },
                        isClose = false,
                        onClick = controller::toggleMaximize,
                    ) { strokeColor ->
                        Canvas(modifier = Modifier.size(10.dp)) {
                            val strokePx = 1.2.dp.toPx()
                            val stroke = Stroke(
                                width = strokePx,
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round,
                            )
                            if (controller.isMaximized) {
                                val backOffset = 2.dp.toPx()
                                val boxW = size.width - backOffset
                                val boxH = size.height - backOffset
                                // Back sheet top & right edges
                                drawLine(
                                    color = strokeColor,
                                    start = Offset(backOffset, 0.5f),
                                    end = Offset(size.width - 0.5f, 0.5f),
                                    strokeWidth = strokePx,
                                    cap = StrokeCap.Round,
                                )
                                drawLine(
                                    color = strokeColor,
                                    start = Offset(size.width - 0.5f, 0.5f),
                                    end = Offset(size.width - 0.5f, boxH),
                                    strokeWidth = strokePx,
                                    cap = StrokeCap.Round,
                                )
                                // Front square
                                drawRoundRect(
                                    color = strokeColor,
                                    topLeft = Offset(0.5f, backOffset + 0.5f),
                                    size = Size(boxW - 1f, boxH - 1f),
                                    cornerRadius = CornerRadius(1.2.dp.toPx()),
                                    style = stroke,
                                )
                            } else {
                                drawRoundRect(
                                    color = strokeColor,
                                    topLeft = Offset(0.5f, 0.5f),
                                    size = Size(size.width - 1f, size.height - 1f),
                                    cornerRadius = CornerRadius(1.5.dp.toPx()),
                                    style = stroke,
                                )
                            }
                        }
                    }

                    WindowCaptionButton(
                        contentDescription = controlLabels.close,
                        isClose = true,
                        onClick = onRequestClose,
                    ) { strokeColor ->
                        Canvas(modifier = Modifier.size(10.dp)) {
                            val strokePx = 1.25.dp.toPx()
                            val pad = 0.6.dp.toPx()
                            drawLine(
                                color = strokeColor,
                                start = Offset(pad, pad),
                                end = Offset(size.width - pad, size.height - pad),
                                strokeWidth = strokePx,
                                cap = StrokeCap.Round,
                            )
                            drawLine(
                                color = strokeColor,
                                start = Offset(size.width - pad, pad),
                                end = Offset(pad, size.height - pad),
                                strokeWidth = strokePx,
                                cap = StrokeCap.Round,
                            )
                        }
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.divider),
        )
    }
}

@Composable
private fun TitleBarCommandTrigger(
    placeholder: String,
    shortcutLabel: String,
    onClick: () -> Unit,
) {
    val colors = SaltTheme.colors
    val fonts = SaltTheme.fonts
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val borderColor by animateColorAsState(
        targetValue = if (hovered) colors.border else colors.divider,
        animationSpec = tween(SaltMotion.QuickToggleMs),
    )

    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        shape = SaltContours.Control,
        color = colors.paper,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .widthIn(min = 210.dp, max = 300.dp)
            .height(24.dp)
            .hoverable(interactionSource),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = colors.tertiary,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = placeholder,
                fontFamily = fonts.ui,
                fontSize = 11.5.sp,
                lineHeight = 14.sp,
                color = colors.tertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = shortcutLabel,
                fontFamily = fonts.mono,
                fontSize = 10.sp,
                lineHeight = 12.sp,
                color = colors.tertiary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun WindowCaptionButton(
    contentDescription: String,
    isClose: Boolean,
    onClick: () -> Unit,
    icon: @Composable (Color) -> Unit,
) {
    val colors = SaltTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()

    val hoverBg = if (isClose) {
        Color(0xFFC42B1C)
    } else if (colors.isDark) {
        Color.White.copy(alpha = 0.08f)
    } else {
        Color.Black.copy(alpha = 0.06f)
    }
    val bgColor by animateColorAsState(
        targetValue = if (hovered) hoverBg else Color.Transparent,
        animationSpec = tween(120),
    )
    val fgColor by animateColorAsState(
        targetValue = if (isClose && hovered) Color.White else colors.body,
        animationSpec = tween(120),
    )

    Box(
        modifier = Modifier
            .width(CAPTION_BUTTON_WIDTH)
            .fillMaxHeight()
            .background(bgColor)
            .hoverable(interactionSource)
            .pointerHoverIcon(PointerIcon.Default)
            .semantics {
                this.role = Role.Button
                this.contentDescription = contentDescription
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        icon(fgColor)
    }
}

@Composable
private fun resolveTitleBarContextLabel(state: SaltAppState): String {
    val strings = LocalSaltStrings.current
    return when (val ws = state.materialStudyState.workspace) {
        is MaterialStudyWorkspace.Exam -> strings.v10RcStrings.exam.examWorkspaceTitle
        is MaterialStudyWorkspace.Reader -> {
            val mat = ws.state.request.material.material
            mat.title.ifBlank { mat.fileName }
        }
        is MaterialStudyWorkspace.Atlas -> strings.v08BetaStrings.saltAtlasTitle
        is MaterialStudyWorkspace.Recall -> strings.v08BetaStrings.recallTitle
        null -> when (state.selectedTab) {
            NavTab.Home -> strings.v4Strings.navToday
            NavTab.Notes -> state.activePage?.meta?.title?.takeIf { it.isNotBlank() } ?: strings.navNotes
            NavTab.Hub -> strings.navInbox
            NavTab.Review -> strings.navReview
            NavTab.Sync -> strings.navSync
            NavTab.Settings -> strings.navSettings
        }
    }
}

private fun Modifier.windowDragGesture(controller: DesktopWindowController): Modifier =
    pointerInput(controller) {
        var lastClickTimeMs = 0L
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (!currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture

            val startPointer = MouseInfo.getPointerInfo()?.location ?: return@awaitEachGesture
            var startBounds = controller.currentBounds()
            var dragged = false
            var dragAnchorPointer = startPointer
            val startedMaximized = controller.isMaximized

            while (true) {
                val event = awaitPointerEvent()
                if (event.type == PointerEventType.Release || !event.buttons.isPrimaryPressed) {
                    if (!dragged) {
                        val now = System.currentTimeMillis()
                        if (now - lastClickTimeMs in 1..320L) {
                            lastClickTimeMs = 0L
                            controller.toggleMaximize()
                        } else {
                            lastClickTimeMs = now
                        }
                    }
                    break
                }
                if (event.type == PointerEventType.Move) {
                    val currentPointer = MouseInfo.getPointerInfo()?.location ?: continue
                    val totalDx = currentPointer.x - startPointer.x
                    val totalDy = currentPointer.y - startPointer.y
                    if (!dragged && hypot(totalDx.toDouble(), totalDy.toDouble()) < 4.0) {
                        continue
                    }
                    if (!dragged) {
                        dragged = true
                        lastClickTimeMs = 0L
                        if (startedMaximized && controller.isMaximized) {
                            startBounds = controller.restoreForDrag(currentPointer.x, currentPointer.y)
                            dragAnchorPointer = currentPointer
                            continue
                        }
                    }
                    val dx = currentPointer.x - dragAnchorPointer.x
                    val dy = currentPointer.y - dragAnchorPointer.y
                    controller.setLocation(startBounds.x + dx, startBounds.y + dy)
                }
            }
            down.consume()
        }
    }

@Composable
private fun WindowResizeHandles(controller: DesktopWindowController) {
    val sideThickness = 4.dp
    val topThickness = 3.dp
    val cornerSize = 8.dp
    val captionClusterWidth = CAPTION_BUTTON_WIDTH * 3

    Box(modifier = Modifier.fillMaxSize()) {
        // Edges (keep top-right caption buttons completely unobstructed for reliable clicking)
        ResizeHandleBox(
            edge = WindowResizeEdge.North,
            controller = controller,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(topThickness)
                .padding(start = cornerSize, end = captionClusterWidth),
        )
        ResizeHandleBox(
            edge = WindowResizeEdge.South,
            controller = controller,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(sideThickness)
                .padding(horizontal = cornerSize),
        )
        ResizeHandleBox(
            edge = WindowResizeEdge.West,
            controller = controller,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .fillMaxHeight()
                .width(sideThickness)
                .padding(vertical = cornerSize),
        )
        ResizeHandleBox(
            edge = WindowResizeEdge.East,
            controller = controller,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(sideThickness)
                .padding(top = DESKTOP_TITLE_BAR_HEIGHT, bottom = cornerSize),
        )

        // Corners (omit NorthEast overlay so top-right Close corner obeys Fitts's Law)
        ResizeHandleBox(
            edge = WindowResizeEdge.NorthWest,
            controller = controller,
            modifier = Modifier
                .align(Alignment.TopStart)
                .size(cornerSize),
        )
        ResizeHandleBox(
            edge = WindowResizeEdge.SouthWest,
            controller = controller,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .size(cornerSize),
        )
        ResizeHandleBox(
            edge = WindowResizeEdge.SouthEast,
            controller = controller,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .size(cornerSize),
        )
    }
}

@Composable
private fun ResizeHandleBox(
    edge: WindowResizeEdge,
    controller: DesktopWindowController,
    modifier: Modifier,
) {
    val cursorType = when (edge) {
        WindowResizeEdge.North -> Cursor.N_RESIZE_CURSOR
        WindowResizeEdge.South -> Cursor.S_RESIZE_CURSOR
        WindowResizeEdge.East -> Cursor.E_RESIZE_CURSOR
        WindowResizeEdge.West -> Cursor.W_RESIZE_CURSOR
        WindowResizeEdge.NorthWest -> Cursor.NW_RESIZE_CURSOR
        WindowResizeEdge.NorthEast -> Cursor.NE_RESIZE_CURSOR
        WindowResizeEdge.SouthWest -> Cursor.SW_RESIZE_CURSOR
        WindowResizeEdge.SouthEast -> Cursor.SE_RESIZE_CURSOR
    }
    val pointerIcon = remember(cursorType) { PointerIcon(Cursor.getPredefinedCursor(cursorType)) }

    Box(
        modifier = modifier
            .pointerHoverIcon(pointerIcon)
            .pointerInput(controller, edge) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = true)
                    if (!currentEvent.buttons.isPrimaryPressed || controller.isMaximized) return@awaitEachGesture
                    val startPointer = MouseInfo.getPointerInfo()?.location ?: return@awaitEachGesture
                    val startBounds = controller.currentBounds()
                    down.consume()

                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == PointerEventType.Release || !event.buttons.isPrimaryPressed) {
                            break
                        }
                        if (event.type == PointerEventType.Move) {
                            val current = MouseInfo.getPointerInfo()?.location ?: continue
                            val next = computeResizedWindowRect(
                                start = startBounds,
                                edge = edge,
                                dx = current.x - startPointer.x,
                                dy = current.y - startPointer.y,
                            )
                            controller.setBounds(next)
                        }
                    }
                }
            },
    )
}
