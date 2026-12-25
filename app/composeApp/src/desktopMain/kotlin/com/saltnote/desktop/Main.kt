package com.saltnote.desktop

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.saltnote.bridge.DesktopSecretVault
import com.saltnote.bridge.openSaltNoteClient
import com.saltnote.ui.SaltNoteApp
import com.saltnote.ui.platform.defaultDeviceName
import com.saltnote.ui.platform.defaultVaultDirectory
import com.saltnote.ui.platform.rememberPlatformSystemDarkTheme
import com.saltnote.ui.state.SaltAppState
import org.jetbrains.skia.Image

fun main() = application {
    val windowState = rememberWindowState(size = DpSize(1280.dp, 820.dp))
    val windowIcon = remember {
        runCatching {
            Thread.currentThread().contextClassLoader?.getResourceAsStream("saltnote-icon.png")?.use { bytes ->
                Image.makeFromEncoded(bytes.readBytes()).toComposeImageBitmap()
            }?.let(::BitmapPainter)
        }.getOrNull()
    }
    val appState = remember {
        val vaultDir = defaultVaultDirectory()
        val deviceName = defaultDeviceName()
        val client = openSaltNoteClient(
            vaultPath = vaultDir,
            deviceName = deviceName,
            secretVault = DesktopSecretVault(),
        )
        SaltAppState(initialClient = client, deviceName = deviceName)
    }

    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    val useCustomWindowsChrome = remember { isWindowsDesktopPlatform() }
    val requestWindowClose: () -> Unit = {
        if (!closing) appState.afterReaderWrites {
            closing = true
            val readerClose = appState.dispose()
            scope.launch {
                readerClose?.join()
                withContext(Dispatchers.IO) {
                    runCatching { appState.client.flushDeltas() }
                    runCatching { appState.client.close() }
                }
                exitApplication()
            }
        }
    }
    Window(
        onCloseRequest = requestWindowClose,
        state = windowState,
        title = "SaltNote",
        icon = windowIcon,
        undecorated = useCustomWindowsChrome,
        resizable = true,
    ) {
        val systemDark = rememberPlatformSystemDarkTheme()
        LaunchedEffect(systemDark) {
            appState.updateSystemDarkTheme(systemDark)
        }
        val resolvedDark = appState.resolveDarkTheme(systemDark)
        LaunchedEffect(window, resolvedDark) {
            window.background = if (resolvedDark) {
                java.awt.Color(0x19, 0x1C, 0x22)
            } else {
                java.awt.Color(0xFF, 0xFD, 0xF8)
            }
        }
        DisposableEffect(window) {
            val listener = object : WindowAdapter() {
                override fun windowLostFocus(event: WindowEvent) = appState.onAppPaused()
                override fun windowGainedFocus(event: WindowEvent) = appState.onAppResumed()
            }
            window.addWindowFocusListener(listener)
            onDispose { window.removeWindowFocusListener(listener) }
        }
        SaltNoteApp(
            state = appState,
            windowDecorator = if (useCustomWindowsChrome) {
                { appContent ->
                    WindowsFramelessWindowFrame(
                        window = window,
                        state = appState,
                        onRequestClose = requestWindowClose,
                        content = appContent,
                    )
                }
            } else {
                null
            },
        )
    }
}
