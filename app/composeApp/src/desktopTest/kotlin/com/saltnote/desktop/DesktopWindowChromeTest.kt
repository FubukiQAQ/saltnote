package com.saltnote.desktop

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DesktopWindowChromeTest {

    @Test
    fun eightDirectionResizeComputesBoundsAndClampsWithoutSliding() {
        val start = WindowRect(x = 200, y = 120, width = 1000, height = 700)

        // East & South grow normally
        assertEquals(
            WindowRect(200, 120, 1120, 700),
            computeResizedWindowRect(start, WindowResizeEdge.East, dx = 120, dy = 0),
        )
        assertEquals(
            WindowRect(200, 120, 1000, 780),
            computeResizedWindowRect(start, WindowResizeEdge.South, dx = 0, dy = 80),
        )

        // West & North clamp at minWidth / minHeight while anchoring opposite right / bottom edge
        val shrunkWest = computeResizedWindowRect(
            start = start,
            edge = WindowResizeEdge.West,
            dx = 900,
            dy = 0,
            minWidth = 360,
            minHeight = 560,
        )
        assertEquals(360, shrunkWest.width)
        assertEquals(start.x + start.width, shrunkWest.x + shrunkWest.width)

        val shrunkNorth = computeResizedWindowRect(
            start = start,
            edge = WindowResizeEdge.North,
            dx = 0,
            dy = 400,
            minWidth = 360,
            minHeight = 560,
        )
        assertEquals(560, shrunkNorth.height)
        assertEquals(start.y + start.height, shrunkNorth.y + shrunkNorth.height)

        // Corner NorthWest grows left and up
        assertEquals(
            WindowRect(150, 90, 1050, 730),
            computeResizedWindowRect(start, WindowResizeEdge.NorthWest, dx = -50, dy = -30),
        )
        // Corner SouthEast clamps both axes
        assertEquals(
            WindowRect(200, 120, 360, 560),
            computeResizedWindowRect(start, WindowResizeEdge.SouthEast, dx = -900, dy = -400),
        )
    }

    @Test
    fun dragUnmaximizeKeepsTitleBarUnderCursorAndRespectsWorkAreaTop() {
        val maxRect = WindowRect(x = 0, y = 0, width = 1920, height = 1040)
        val restored = computeDragUnmaximizedRect(
            pointerX = 960,
            pointerY = 12,
            maximizedRect = maxRect,
            restoreWidth = 1280,
            restoreHeight = 820,
            workAreaTop = 0,
        )
        assertEquals(1280, restored.width)
        assertEquals(820, restored.height)
        assertEquals(320, restored.x)
        assertEquals(0, restored.y)

        // Far right drag clamps grab fraction to 0.85 so caption remains reachable
        val farRight = computeDragUnmaximizedRect(
            pointerX = 1900,
            pointerY = 40,
            maximizedRect = maxRect,
            restoreWidth = 1280,
            restoreHeight = 820,
            workAreaTop = 0,
        )
        assertTrue(farRight.x <= 1900 && farRight.x + farRight.width >= 1900)
        assertEquals(22, farRight.y)
    }

    @Test
    fun argbToWin32ColorRefSwapsRedAndBlueChannels() {
        // Light border #FFD8D8D1 -> BGR 0x00D1D8D8
        assertEquals(0x00D1D8D8, argbToWin32ColorRef(0xFFD8D8D1.toInt()))
        // Dark border #FF393E48 -> BGR 0x00483E39
        assertEquals(0x00483E39, argbToWin32ColorRef(0xFF393E48.toInt()))
    }

    @Test
    fun clampRestoreRectRecoversDisconnectedMonitorWindow() {
        val primary = WindowRect(0, 0, 1920, 1080)
        val fallbackUsable = WindowRect(0, 0, 1920, 1040)

        // Window still visible on primary screen is preserved unchanged
        val onScreen = WindowRect(120, 80, 1280, 820)
        assertEquals(onScreen, clampRestoreRectToScreens(onScreen, listOf(primary), fallbackUsable))

        // Window saved on unplugged secondary monitor (x = 2200) is clamped back onto primary
        val offScreen = WindowRect(2200, 100, 1280, 820)
        val recovered = clampRestoreRectToScreens(offScreen, listOf(primary), fallbackUsable)
        assertEquals(1280, recovered.width)
        assertEquals(820, recovered.height)
        assertTrue(recovered.x in 0..(1920 - 1280))
        assertTrue(recovered.y in 0..(1040 - 820))

        // Window whose titlebar drifted above the top of the screen is pulled back down
        val aboveTop = WindowRect(200, -120, 1280, 820)
        val pulledDown = clampRestoreRectToScreens(aboveTop, listOf(primary), fallbackUsable)
        assertEquals(0, pulledDown.y)
    }
}
