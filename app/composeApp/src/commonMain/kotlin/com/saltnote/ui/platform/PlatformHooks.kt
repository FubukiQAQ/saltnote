package com.saltnote.ui.platform

import kotlin.math.sqrt
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import com.saltnote.bridge.MaterialItemViewDto
import com.saltnote.bridge.ReaderSessionDto
import com.saltnote.bridge.SaltNoteClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import com.saltnote.bridge.StrokeSample
import com.saltnote.ui.i18n.SaltStrings
import com.saltnote.ui.theme.AppearanceStore
import com.saltnote.ui.theme.SaltFontFamilies

expect fun platformSaltFontFamilies(): SaltFontFamilies
expect fun platformAppearanceStore(): AppearanceStore
expect fun platformSystemDarkTheme(): Boolean?

@Composable
expect fun rememberPlatformSystemDarkTheme(): Boolean

expect fun defaultVaultDirectory(): String
expect fun defaultDeviceName(): String
expect fun systemLanguageTag(): String
expect fun isDesktopPlatform(): Boolean
expect fun isMacOsPlatform(): Boolean

@Composable
expect fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit)

expect fun saveLastVaultDirectory(path: String)
expect fun loadImageBitmapFromVault(vaultPath: String, relPath: String): ImageBitmap?
expect fun readVaultAssetBytes(vaultPath: String, relPath: String): ByteArray?
expect fun pickLocalImageBytes(): ByteArray?

data class PickedMaterialFile(
    val displayName: String,
    val fileExt: String,
    val mimeType: String,
    val sizeBytes: Long,
    val localUriOrPath: String,
)

expect fun pickMaterialFile(strings: SaltStrings, onPicked: (PickedMaterialFile) -> Unit, onError: (String) -> Unit)
expect fun stageMaterialSourceFile(localUriOrPath: String, fileExt: String): Pair<String, Boolean>?
expect fun openMaterialExternally(
    vaultPath: String,
    material: MaterialItemViewDto,
    strings: SaltStrings,
    onError: (String) -> Unit,
)
expect fun revealMaterialInFolder(vaultPath: String, material: MaterialItemViewDto, onError: (String) -> Unit)
internal expect fun deleteStagedMaterialFile(localPath: String)

const val MAX_PDF_PREVIEW_PIXELS = 6_000_000

sealed interface PdfPageRenderResult {
    data class Rendered(val bitmap: ImageBitmap) : PdfPageRenderResult
    data object Unavailable : PdfPageRenderResult
}

expect suspend fun getPdfPageCount(filePath: String): Int?
expect suspend fun renderPdfPageBitmap(
    filePath: String,
    pageIndex: Int,
    targetWidthPx: Int,
    maxPixels: Int = MAX_PDF_PREVIEW_PIXELS,
): PdfPageRenderResult

data class PdfRenderedPage(val bitmap: ImageBitmap, val byteCount: Long)

interface PdfRenderSession {
    val pageCount: Int
    suspend fun renderPage(pageIndex: Int, targetWidthPx: Int): PdfRenderedPage?
    suspend fun renderThumbnail(pageIndex: Int, targetWidthPx: Int): PdfRenderedPage?
    fun setVisiblePage(pageIndex: Int) {}
    fun trimPrefetchCache(keepPageIndex: Int)
    suspend fun close()
}

/** Open on an I/O dispatcher. The caller owns the returned handle. */
expect fun openPdfRenderSession(renderPath: String): PdfRenderSession?

/** Open on an I/O dispatcher. Android resolves local content URI bindings here. */
internal expect fun openPlatformPdfReader(
    client: SaltNoteClient,
    material: MaterialItemViewDto,
    expectedHash: String?,
): ReaderSessionDto

internal const val MAX_READER_PAGE_PIXELS = 2_000_000

internal class CachedPdfRenderSession(
    override val pageCount: Int,
    private val byteBudget: Long,
    private val drawPage: (Int, Int) -> PdfRenderedPage?,
    private val closeRenderer: () -> Unit,
) : PdfRenderSession {
    private data class Key(val index: Int, val width: Int, val thumbnail: Boolean)

    private val rendererLock = Mutex()
    private val pendingTrim = MutableStateFlow<Int?>(null)
    private val cache = linkedMapOf<Key, PdfRenderedPage>()
    private var bytes = 0L
    private val focusPage = MutableStateFlow(0)
    private var closed = false

    internal fun cachedByteCount(): Long = bytes

    override suspend fun renderPage(pageIndex: Int, targetWidthPx: Int) =
        render(Key(pageIndex, targetWidthPx, false))

    override suspend fun renderThumbnail(pageIndex: Int, targetWidthPx: Int) =
        render(Key(pageIndex, targetWidthPx, true))

    private suspend fun render(key: Key): PdfRenderedPage? = withContext(Dispatchers.IO) {
        rendererLock.withLock {
            if (closed || key.index !in 0 until pageCount || key.width <= 0) return@withLock null
            try {
                val existing = cache.remove(key)
                if (existing != null) {
                    cache[key] = existing
                    return@withLock existing
                }
                val rendered = drawPage(key.index, key.width) ?: return@withLock null
                cache[key] = rendered
                bytes += rendered.byteCount
                while (bytes > byteBudget) {
                    // Map order is least to most recently used. Prefer evicting distant pages.
                    val victim = cache.keys.maxBy { kotlin.math.abs(it.index - focusPage.value) }
                    bytes -= cache.remove(victim)!!.byteCount
                }
                rendered
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } finally {
                applyPendingTrim()
            }
        }
    }

    override fun setVisiblePage(pageIndex: Int) {
        focusPage.value = pageIndex
    }

    override fun trimPrefetchCache(keepPageIndex: Int) {
        pendingTrim.value = keepPageIndex
        if (!rendererLock.tryLock()) {
            CoroutineScope(Dispatchers.IO).launch { rendererLock.withLock { applyPendingTrim() } }
            return
        }
        try {
            applyPendingTrim()
        } finally {
            rendererLock.unlock()
        }
    }

    private fun applyPendingTrim() {
        val keep = pendingTrim.getAndUpdate { null } ?: return
        focusPage.value = keep
        val entries = cache.iterator()
        while (entries.hasNext()) {
            val (key, page) = entries.next()
            if (key.index != keep) {
                bytes -= page.byteCount
                entries.remove()
            }
        }
    }

    override suspend fun close() = withContext(Dispatchers.IO + NonCancellable) {
        rendererLock.withLock {
            if (!closed) {
                closed = true
                cache.clear()
                bytes = 0
                closeRenderer()
            }
        }
    }
}

internal fun pdfPreviewScale(width: Double, height: Double, targetWidth: Int, maxPixels: Int): Double? {
    if (!width.isFinite() || !height.isFinite() || width <= 0 || height <= 0 || targetWidth <= 0 || maxPixels <= 0) {
        return null
    }
    val budget = maxPixels.coerceAtMost(MAX_PDF_PREVIEW_PIXELS).toDouble()
    val edge = minOf(8192.0, budget)
    return minOf(targetWidth / width, sqrt(budget / (width * height)), edge / width, edge / height)
        .takeIf { it.isFinite() && it > 0 }
}

internal const val MAX_VAULT_MATERIAL_BYTES = 100L * 1024 * 1024
internal const val LOCAL_MATERIAL_STORAGE = "local_link"
internal const val VAULT_MATERIAL_STORAGE = "vault_asset"
internal class MaterialFileTooLargeException : Exception()

internal fun materialMimeType(fileExt: String): String = when (fileExt.lowercase()) {
    "pdf" -> "application/pdf"
    "ppt" -> "application/vnd.ms-powerpoint"
    "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
    "doc" -> "application/msword"
    "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    "xls" -> "application/vnd.ms-excel"
    "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    "odp" -> "application/vnd.oasis.opendocument.presentation"
    "odt" -> "application/vnd.oasis.opendocument.text"
    "ods" -> "application/vnd.oasis.opendocument.spreadsheet"
    "csv" -> "text/csv"
    "rtf" -> "application/rtf"
    "txt" -> "text/plain"
    "md" -> "text/markdown"
    "json" -> "application/json"
    "zip" -> "application/zip"
    "png" -> "image/png"
    "jpg", "jpeg" -> "image/jpeg"
    "webp" -> "image/webp"
    "gif" -> "image/gif"
    "svg" -> "image/svg+xml"
    "ogg", "opus" -> "audio/ogg"
    "mp3" -> "audio/mpeg"
    "wav" -> "audio/wav"
    "m4a" -> "audio/mp4"
    else -> "application/octet-stream"
}

internal fun materialMissingMessage(material: MaterialItemViewDto, strings: SaltStrings): String {
    val labels = strings.v05BetaStrings
    return if (material.material.storageMode == LOCAL_MATERIAL_STORAGE && material.material.sourceDeviceName.isNotBlank()) {
        "${labels.materialFileMissingHint} ${labels.materialOnlyOnDevicePrefix} · ${material.material.sourceDeviceName}"
    } else {
        labels.materialFileMissingHint
    }
}

expect fun pickVaultDirectory(
    initialPath: String,
    strings: com.saltnote.ui.i18n.SaltStrings,
    onPicked: (String) -> Unit,
    onMessage: (String) -> Unit,
)
expect fun exportMarkdownBackupWithPicker(
    client: com.saltnote.bridge.SaltNoteClient,
    initialPath: String,
    strings: com.saltnote.ui.i18n.SaltStrings,
    onResult: (String) -> Unit,
)
expect fun formatUtcTimestamp(utcMs: Long): String

expect fun currentHourOfDay(): Int
expect fun setLanMulticastLock(enabled: Boolean)

expect fun copyTextToClipboard(text: String)
expect fun readTextFromClipboard(): String?
expect fun supportsLiveCameraQrScan(): Boolean
expect fun supportsInboxCameraCapture(): Boolean
expect fun hasMicrophonePermission(): Boolean
expect fun requestMicrophonePermission(onResult: (Boolean) -> Unit)
data class PlatformNetworkState(
    val isOnline: Boolean,
    val isMetered: Boolean,
    val isWifiOrEthernet: Boolean,
)

expect fun currentNetworkState(): PlatformNetworkState
expect fun observeNetworkState(onChange: (PlatformNetworkState) -> Unit): () -> Unit
expect fun isNetworkMetered(): Boolean
expect fun observeNetworkMetered(onChange: (Boolean) -> Unit): () -> Unit

data class RecordedAudioClip(
    val bytes: ByteArray,
    val ext: String,
    val durationMs: Int,
)

interface PlatformVoiceRecorderSession {
    fun stopAndRead(): RecordedAudioClip?
    fun cancel()
}

expect fun startVoiceRecording(onError: (String) -> Unit): PlatformVoiceRecorderSession?

interface PlatformAudioPlaybackHandle {
    fun isPlaying(): Boolean
    fun pause()
    fun resume()
    fun stop()
}

expect fun playVaultAudio(
    vaultPath: String,
    relPath: String,
    onCompleted: () -> Unit,
    onError: (String) -> Unit,
): PlatformAudioPlaybackHandle?

@Composable
expect fun PlatformInboxCameraCaptureDialog(
    initialPrivate: Boolean = false,
    onCaptured: (primaryWebp: ByteArray, thumbWebp: ByteArray, isPrivate: Boolean, noteText: String?) -> Unit,
    onDismiss: () -> Unit,
)

/**
 * Cross-platform QR pairing scanner dialog:
 * - Android: Live CameraX + ZXing offline QR scanner with runtime CAMERA permission request.
 * - Desktop: Decode QR code from a local image file or paste pairing URI from clipboard.
 */
@Composable
expect fun PlatformQrScannerDialog(
    onScanned: (String) -> Unit,
    onDismiss: () -> Unit,
)

/**
 * Platform-specialized low-latency wet-ink input overlay with hardware palm rejection,
 * unified `StrokeGeometry` WYSIWYG rendering, VSync-aligned zero-blink handoff,
 * and scroll-conflict prevention for both full-page canvas and inline document canvas blocks.
 */
@Composable
expect fun PlatformInkSurface(
    modifier: Modifier,
    toolKind: String,
    strokeColor: Color,
    strokeWidth: Float,
    panX: Float,
    panY: Float,
    zoom: Float,
    stylusOnlyMode: Boolean = false,
    allowTouchScrollPassThrough: Boolean = false,
    inkBounds: Rect? = null,
    onPanZoom: (dx: Float, dy: Float, zoomFactor: Float, pivotX: Float, pivotY: Float) -> Unit,
    onStrokeCompleted: (worldPoints: List<StrokeSample>) -> Unit,
    onEraserMove: (worldX: Float, worldY: Float) -> Unit,
    onInkingStateChanged: (Boolean) -> Unit = {},
)

/** Run a source-verified write with a fresh controlled stage for content URIs. Call on IO. */
internal expect fun <T> withLivePdfSource(
    client: SaltNoteClient,
    material: MaterialItemViewDto,
    action: (String?) -> T,
): T

internal data class CroppedImagePayload(
    val widthPx: Int,
    val heightPx: Int,
    val mimeType: String,
    val imageBase64: String,
)

/** Crops a normalized rectangle directly from a rendered original PDF page bitmap (excluding UI/ink overlays). */
internal expect fun cropPdfBitmapToPngBase64(
    bitmap: ImageBitmap,
    rect: com.saltnote.bridge.NormalizedRectDto,
    maxLongEdge: Int = 1280,
): CroppedImagePayload?

/** Decodes a base64 PNG/WebP preview slice returned by Rust into an ImageBitmap. */
internal expect fun decodeBase64ImageBitmap(base64: String): ImageBitmap?

// ============================================================================
// v1.0-RC: Timezone DayWindow, Monotonic Clock, Backup/Restore Pickers & Temps
// ============================================================================
expect fun currentTimeZoneId(): String
expect fun currentDayWindow(
    zoneIdOverride: String? = null,
    dayOffset: Int = 0,
): com.saltnote.bridge.DayWindowDto
expect fun weekDayWindows(
    days: Int = 7,
    zoneIdOverride: String? = null,
): List<com.saltnote.bridge.DayWindowDto>
expect fun monotonicMillis(): Long
expect fun currentUtcMillis(): Long
expect fun defaultStagingParentDir(vaultPath: String): String
expect fun writeTempFileBytes(prefix: String, suffix: String, bytes: ByteArray): String
expect fun deleteTempFileQuietly(path: String)
expect fun pickBackupSavePath(
    initialDir: String,
    suggestedName: String,
    strings: SaltStrings,
    onPicked: (String) -> Unit,
    onError: (String) -> Unit,
)
expect fun pickBackupArchivePath(
    initialDir: String,
    strings: SaltStrings,
    onPicked: (String) -> Unit,
    onError: (String) -> Unit,
)
expect fun pickRestoreTargetDir(
    initialDir: String,
    strings: SaltStrings,
    onPicked: (String) -> Unit,
    onError: (String) -> Unit,
)
expect fun finalizeBackupSaveTarget(
    stagedPath: String,
    targetUriOrPath: String,
    expectedSha256: String,
): com.saltnote.bridge.BackupVerificationStatusDto
expect fun prepareBackupArchiveForRead(uriOrPath: String): Pair<String, Boolean>?
