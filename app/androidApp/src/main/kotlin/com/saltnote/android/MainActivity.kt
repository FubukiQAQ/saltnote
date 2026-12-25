package com.saltnote.android

import android.Manifest
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.glance.appwidget.updateAll
import androidx.lifecycle.lifecycleScope
import com.saltnote.ui.SaltNoteApp
import com.saltnote.ui.platform.AndroidPlatformContext
import com.saltnote.ui.platform.defaultDeviceName
import com.saltnote.ui.platform.rememberPlatformSystemDarkTheme
import com.saltnote.ui.state.LaunchRoute
import com.saltnote.ui.state.SaltAppState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var appState: SaltAppState? = null
    private var pendingCameraPermissionCallback: ((Boolean) -> Unit)? = null
    private var pendingMicPermissionCallback: ((Boolean) -> Unit)? = null
    private var pendingFolderTreeCallback: ((Uri?) -> Unit)? = null
    private var pendingMaterialPickerCallback: ((Uri?) -> Unit)? = null
    private var pendingBackupSaveCallback: ((Uri?) -> Unit)? = null
    private var pendingBackupOpenCallback: ((Uri?) -> Unit)? = null

    private val cameraPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val cb = pendingCameraPermissionCallback
            pendingCameraPermissionCallback = null
            cb?.invoke(granted)
        }

    private val micPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val cb = pendingMicPermissionCallback
            pendingMicPermissionCallback = null
            cb?.invoke(granted)
        }

    private val folderTreePickerLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
            val cb = pendingFolderTreeCallback
            pendingFolderTreeCallback = null
            cb?.invoke(uri)
        }

    private val materialPickerLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            val callback = pendingMaterialPickerCallback
            pendingMaterialPickerCallback = null
            callback?.invoke(uri)
        }

    private val backupSaveLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
            val callback = pendingBackupSaveCallback
            pendingBackupSaveCallback = null
            callback?.invoke(uri)
        }

    private val backupOpenLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            val callback = pendingBackupOpenCallback
            pendingBackupOpenCallback = null
            callback?.invoke(uri)
        }

    private val imagePickerLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            if (uri != null) {
                val bytes = runCatching {
                    contentResolver.openInputStream(uri)?.use { it.readBytes() }
                }.getOrNull()
                if (bytes != null) {
                    appState?.insertImageToActiveCanvas(bytes)
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AndroidPlatformContext.appContext = applicationContext
        AndroidPlatformContext.lifecycleOwner = this
        AndroidPlatformContext.imagePickerBridge = {
            imagePickerLauncher.launch("image/*")
            null
        }
        AndroidPlatformContext.cameraPermissionBridge = { onResult ->
            pendingCameraPermissionCallback = onResult
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
        AndroidPlatformContext.micPermissionBridge = { onResult ->
            pendingMicPermissionCallback = onResult
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
        AndroidPlatformContext.folderTreePickerBridge = { onResult ->
            pendingFolderTreeCallback = onResult
            folderTreePickerLauncher.launch(null)
        }
        AndroidPlatformContext.backupSaveDocumentBridge = { suggestedName, onResult ->
            pendingBackupSaveCallback = onResult
            backupSaveLauncher.launch(suggestedName)
        }
        AndroidPlatformContext.backupOpenDocumentBridge = { onResult ->
            pendingBackupOpenCallback = onResult
            backupOpenLauncher.launch(arrayOf("application/octet-stream", "*/*"))
        }
        AndroidPlatformContext.materialFilePickerBridge = { onResult ->
            if (pendingMaterialPickerCallback == null) {
                pendingMaterialPickerCallback = onResult
                try {
                    materialPickerLauncher.launch(
                        arrayOf(
                            "application/pdf",
                            "application/vnd.ms-powerpoint",
                            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                            "application/msword",
                            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                            "application/vnd.ms-excel",
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                            "text/csv",
                            "text/plain",
                            "*/*",
                        ),
                    )
                } catch (error: RuntimeException) {
                    pendingMaterialPickerCallback = null
                    throw error
                }
            }
        }

        val deviceName = defaultDeviceName()
        val client = SaltClientRegistry.getOrOpen(applicationContext)
        val state = SaltAppState(initialClient = client, deviceName = deviceName)
        appState = state
        applySystemBarsForTheme(state.resolveDarkTheme())
        handleLaunchIntent(intent, state)

        lifecycleScope.launch {
            var lastSeenTick = SaltClientRegistry.ingestTick.value
            SaltClientRegistry.ingestTick.collectLatest { tick ->
                if (tick != lastSeenTick) {
                    lastSeenTick = tick
                    appState?.onExternalVaultMutated()
                }
            }
        }

        setContent {
            val systemDark = rememberPlatformSystemDarkTheme()
            val resolvedDark = state.resolveDarkTheme(systemDark)
            DisposableEffect(resolvedDark) {
                applySystemBarsForTheme(resolvedDark)
                onDispose {}
            }
            LaunchedEffect(state.client) {
                SaltClientRegistry.updateActiveClient(state.client)
            }
            SaltNoteApp(state = state)
        }
    }

    private fun applySystemBarsForTheme(darkTheme: Boolean) {
        val barStyle = if (darkTheme) {
            SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        } else {
            SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
        window.decorView.setBackgroundColor(if (darkTheme) 0xFF191C22.toInt() else 0xFFFFFDF8.toInt())
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        appState?.let { handleLaunchIntent(intent, it) }
    }

    private fun handleLaunchIntent(intent: Intent?, state: SaltAppState) {
        val action = intent?.getStringExtra(SaltClientRegistry.EXTRA_LAUNCH_ACTION) ?: return
        state.pendingLaunchRoute = when (action) {
            SaltClientRegistry.ACTION_CAPTURE_CAMERA -> LaunchRoute.CameraCapture
            SaltClientRegistry.ACTION_CAPTURE_VOICE -> LaunchRoute.VoiceCapture
            SaltClientRegistry.ACTION_MICRO_REVIEW -> LaunchRoute.MicroReview
            else -> LaunchRoute.None
        }
        intent.removeExtra(SaltClientRegistry.EXTRA_LAUNCH_ACTION)
    }

    override fun onResume() {
        super.onResume()
        SaltClientRegistry.isMainActivityActive.set(true)
        appState?.onAppResumed()
    }

    override fun onPause() {
        SaltClientRegistry.isMainActivityActive.set(false)
        appState?.onAppPaused()
        super.onPause()
        runCatching { appState?.flushPendingDraftsBlocking() }
        runCatching { appState?.client?.flushDeltas() }
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching { SaltInboxWidget().updateAll(applicationContext) }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (AndroidPlatformContext.lifecycleOwner === this) {
            AndroidPlatformContext.lifecycleOwner = null
            AndroidPlatformContext.imagePickerBridge = null
            AndroidPlatformContext.cameraPermissionBridge = null
            AndroidPlatformContext.micPermissionBridge = null
            AndroidPlatformContext.folderTreePickerBridge = null
            AndroidPlatformContext.materialFilePickerBridge = null
            AndroidPlatformContext.backupSaveDocumentBridge = null
            AndroidPlatformContext.backupOpenDocumentBridge = null
        }
        SaltClientRegistry.isMainActivityActive.set(false)
        appState?.dispose()
    }
}
