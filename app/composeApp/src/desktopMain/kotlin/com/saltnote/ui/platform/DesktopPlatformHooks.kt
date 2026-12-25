package com.saltnote.ui.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.pdfbox.Loader
import org.apache.pdfbox.io.IOUtils
import org.apache.pdfbox.rendering.PDFRenderer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.dp
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.saltnote.bridge.MaterialItemViewDto
import com.saltnote.bridge.SaltNoteClient
import com.saltnote.bridge.StrokeSample
import com.saltnote.ui.components.SaltFilterChip
import com.saltnote.ui.components.StrokeGeometry
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.i18n.SaltStrings
import com.saltnote.ui.theme.APPEARANCE_KEY_MODE
import com.saltnote.ui.theme.APPEARANCE_KEY_READING
import com.saltnote.ui.theme.AppearancePrefs
import com.saltnote.ui.theme.AppearanceStore
import com.saltnote.ui.theme.SaltFontFamilies
import com.saltnote.ui.theme.parseAppearanceMode
import com.saltnote.ui.theme.parseReadingFace
import java.util.Properties
import org.jetbrains.skia.Canvas as SkiaCanvas
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.Rect as SkiaRect
import org.jetbrains.skia.Surface as SkiaSurface
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.imageio.ImageIO
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip
import javax.sound.sampled.DataLine
import javax.sound.sampled.LineEvent
import javax.sound.sampled.TargetDataLine
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter
import kotlin.concurrent.thread
import kotlin.math.hypot
import kotlin.math.roundToInt

private val cachedDesktopFontFamilies: SaltFontFamilies by lazy {
    val uiFamily = runCatching {
        FontFamily(
            bundledDesktopFont("fonts/plus_jakarta_sans_regular.ttf", FontWeight.Normal),
            bundledDesktopFont("fonts/plus_jakarta_sans_medium.ttf", FontWeight.Medium),
            bundledDesktopFont("fonts/plus_jakarta_sans_semibold.ttf", FontWeight.SemiBold),
            bundledDesktopFont("fonts/plus_jakarta_sans_bold.ttf", FontWeight.Bold),
        )
    }.getOrDefault(FontFamily.SansSerif)
    val monoFamily = runCatching {
        FontFamily(
            bundledDesktopFont("fonts/jetbrains_mono_regular.ttf", FontWeight.Normal),
            bundledDesktopFont("fonts/jetbrains_mono_medium.ttf", FontWeight.Medium),
            bundledDesktopFont("fonts/jetbrains_mono_semibold.ttf", FontWeight.SemiBold),
        )
    }.getOrDefault(FontFamily.Monospace)
    val headingCjkFamily = loadDesktopCjkSerifFamily()
    val bodyCjkFamily = loadDesktopCjkSansFamily()
    val displayLatinFamily = loadDesktopDisplayLatinFamily()

    SaltFontFamilies(
        ui = uiFamily,
        mono = monoFamily,
        headingCjk = headingCjkFamily,
        bodyCjk = bodyCjkFamily,
        displayLatin = displayLatinFamily,
    )
}

private fun systemFontDirs(): List<File> {
    val home = System.getProperty("user.home").orEmpty()
    val os = (System.getProperty("os.name") ?: "").lowercase()
    return when {
        os.contains("win") -> listOf(
            File(System.getenv("WINDIR") ?: "C:\\Windows", "Fonts"),
            File(home, "AppData/Local/Microsoft/Windows/Fonts"),
        )
        os.contains("mac") -> listOf(
            File("/System/Library/Fonts"),
            File("/Library/Fonts"),
            File(home, "Library/Fonts"),
        )
        else -> listOf(
            File("/usr/share/fonts"),
            File("/usr/local/share/fonts"),
            File(home, ".local/share/fonts"),
        )
    }.filter { it.isDirectory }
}

private fun findSystemFontFile(names: List<String>): File? {
    val dirs = systemFontDirs()
    for (name in names) {
        for (dir in dirs) {
            val direct = File(dir, name)
            if (direct.isFile) return direct
        }
    }
    return null
}

private fun loadVariableOrStaticFontFamily(
    vfFile: File,
    weights: List<FontWeight>,
): FontFamily? = runCatching {
    FontFamily(
        weights.map { w ->
            Font(
                file = vfFile,
                weight = w,
                style = FontStyle.Normal,
                variationSettings = FontVariation.Settings(FontVariation.weight(w.weight)),
            )
        },
    )
}.getOrNull() ?: runCatching {
    FontFamily(Font(file = vfFile, weight = FontWeight.Normal))
}.getOrNull()

private fun loadDesktopCjkSerifFamily(): FontFamily {
    val bundled = runCatching {
        FontFamily(
            bundledDesktopFont("fonts/noto_serif_sc_regular.ttf", FontWeight.Normal),
            bundledDesktopFont("fonts/noto_serif_sc_semibold.ttf", FontWeight.SemiBold),
            bundledDesktopFont("fonts/noto_serif_sc_bold.ttf", FontWeight.Bold),
        )
    }.getOrNull()
    if (bundled != null) return bundled

    val vf = findSystemFontFile(listOf("NotoSerifSC-VF.ttf", "NotoSerifCJKsc-VF.ttf"))
    if (vf != null) {
        val loaded = loadVariableOrStaticFontFamily(
            vf,
            listOf(FontWeight(490), FontWeight.Normal, FontWeight(625), FontWeight(650), FontWeight(655), FontWeight.SemiBold, FontWeight.Bold),
        )
        if (loaded != null) return loaded
    }

    val staticSerif = findSystemFontFile(listOf("STSONG.TTF", "Songti.ttc", "NotoSerifSC-Regular.otf"))
    if (staticSerif != null) {
        runCatching { FontFamily(Font(file = staticSerif, weight = FontWeight.Normal)) }.getOrNull()?.let { return it }
    }
    return FontFamily.Serif
}

private fun loadDesktopCjkSansFamily(): FontFamily {
    val bundled = runCatching {
        FontFamily(
            bundledDesktopFont("fonts/noto_sans_sc_regular.ttf", FontWeight.Normal),
            bundledDesktopFont("fonts/noto_sans_sc_medium.ttf", FontWeight.Medium),
            bundledDesktopFont("fonts/noto_sans_sc_semibold.ttf", FontWeight.SemiBold),
            bundledDesktopFont("fonts/noto_sans_sc_bold.ttf", FontWeight.Bold),
        )
    }.getOrNull()
    if (bundled != null) return bundled

    val vf = findSystemFontFile(listOf("NotoSansSC-VF.ttf", "NotoSansCJKsc-VF.ttf"))
    if (vf != null) {
        val loaded = loadVariableOrStaticFontFamily(
            vf,
            listOf(FontWeight.Normal, FontWeight(425), FontWeight(450), FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold),
        )
        if (loaded != null) return loaded
    }

    val regular = findSystemFontFile(listOf("Noto Sans SC (TrueType).otf", "SourceHanSansSC-Regular.otf"))
    if (regular != null) {
        val fonts = buildList {
            add(Font(file = regular, weight = FontWeight.Normal))
            findSystemFontFile(listOf("Noto Sans SC Medium (TrueType).otf", "SourceHanSansSC-Medium.otf"))
                ?.let { add(Font(file = it, weight = FontWeight.Medium)) }
            findSystemFontFile(listOf("Noto Sans SC Bold (TrueType).otf", "SourceHanSansSC-Bold.otf"))
                ?.let { add(Font(file = it, weight = FontWeight.Bold)) }
        }
        runCatching { FontFamily(fonts) }.getOrNull()?.let { return it }
    }
    return FontFamily.SansSerif
}

private fun loadDesktopDisplayLatinFamily(): FontFamily {
    val bundled = runCatching {
        FontFamily(
            bundledDesktopFont("fonts/stix_two_text_regular.ttf", FontWeight.Normal),
            bundledDesktopFont("fonts/stix_two_text_semibold.ttf", FontWeight.SemiBold),
            bundledDesktopFont("fonts/stix_two_text_bold.ttf", FontWeight.Bold),
        )
    }.getOrNull()
    if (bundled != null) return bundled

    val stix = findSystemFontFile(listOf("STIXTwoText[wght].ttf", "STIXTwoText-Regular.ttf"))
    if (stix != null) {
        loadVariableOrStaticFontFamily(
            stix,
            listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight(690), FontWeight.Bold),
        )?.let { return it }
    }

    val georgia = findSystemFontFile(listOf("georgia.ttf", "Georgia.ttf"))
    if (georgia != null) {
        val fonts = buildList {
            add(Font(file = georgia, weight = FontWeight.Normal))
            findSystemFontFile(listOf("georgiab.ttf", "Georgia Bold.ttf"))?.let {
                add(Font(file = it, weight = FontWeight.Bold))
                add(Font(file = it, weight = FontWeight(690)))
            }
            findSystemFontFile(listOf("georgiai.ttf", "Georgia Italic.ttf"))?.let {
                add(Font(file = it, weight = FontWeight.Normal, style = FontStyle.Italic))
                add(Font(file = it, weight = FontWeight.Medium, style = FontStyle.Italic))
            }
        }
        runCatching { FontFamily(fonts) }.getOrNull()?.let { return it }
    }
    return FontFamily.Serif
}

private fun bundledDesktopFont(resource: String, weight: FontWeight) =
    Font(resource = resource, weight = weight).also {
        // Compose resolves the bytes later, so verify the resource before choosing the family.
        checkNotNull(Thread.currentThread().contextClassLoader?.getResource(resource))
    }

actual fun platformSaltFontFamilies(): SaltFontFamilies = cachedDesktopFontFamilies

internal class FileAppearanceStore(private val fileProvider: () -> File) : AppearanceStore {
    override fun load(): AppearancePrefs = runCatching {
        val file = fileProvider()
        if (!file.isFile) return AppearancePrefs()
        val props = Properties()
        file.inputStream().use { props.load(it) }
        AppearancePrefs(
            mode = parseAppearanceMode(props.getProperty(APPEARANCE_KEY_MODE)),
            reading = parseReadingFace(props.getProperty(APPEARANCE_KEY_READING)),
        )
    }.getOrDefault(AppearancePrefs())

    override fun save(prefs: AppearancePrefs): Result<Unit> = runCatching {
        val target = fileProvider()
        val parentDir = target.absoluteFile.parentFile
        parentDir?.mkdirs()
        val props = Properties().apply {
            setProperty(APPEARANCE_KEY_MODE, prefs.mode.key)
            setProperty(APPEARANCE_KEY_READING, prefs.reading.key)
        }
        val tmpPath = java.nio.file.Files.createTempFile(
            (parentDir ?: File(".")).toPath(),
            "${target.name}.",
            ".tmp",
        )
        try {
            java.nio.file.Files.newOutputStream(tmpPath).use {
                props.store(it, "SaltNote device appearance preferences")
            }
            try {
                java.nio.file.Files.move(
                    tmpPath,
                    target.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                java.nio.file.Files.move(
                    tmpPath,
                    target.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                )
            }
        } finally {
            runCatching { java.nio.file.Files.deleteIfExists(tmpPath) }
        }
    }
}

private val desktopAppearanceStore: AppearanceStore = FileAppearanceStore {
    val overridePath = System.getProperty("saltnote.appearance.file")?.takeIf { it.isNotBlank() }
    if (overridePath != null) File(overridePath) else File(saltNoteDesktopConfigDir(), "appearance.properties")
}

actual fun platformAppearanceStore(): AppearanceStore = desktopAppearanceStore

actual fun platformSystemDarkTheme(): Boolean? = runCatching {
    val os = (System.getProperty("os.name") ?: "").lowercase()
    when {
        os.contains("win") -> {
            val proc = ProcessBuilder(
                "reg", "query",
                "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize",
                "/v", "AppsUseLightTheme",
            ).redirectErrorStream(true).start()
            val out = proc.inputStream.bufferedReader().readText()
            if (!proc.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) {
                proc.destroyForcibly()
                return@runCatching null
            }
            if (proc.exitValue() != 0) return@runCatching null
            val hex = Regex("""REG_DWORD\s+0x([0-9a-fA-F]+)""").find(out)?.groupValues?.getOrNull(1)
            hex?.toIntOrNull(16)?.let { it == 0 }
        }
        os.contains("mac") -> {
            val proc = ProcessBuilder("defaults", "read", "-g", "AppleInterfaceStyle")
                .redirectErrorStream(true).start()
            val out = proc.inputStream.bufferedReader().readText()
            if (!proc.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) {
                proc.destroyForcibly()
                return@runCatching null
            }
            out.trim().equals("Dark", ignoreCase = true)
        }
        else -> null
    }
}.getOrNull()

@Composable
actual fun rememberPlatformSystemDarkTheme(): Boolean = isSystemInDarkTheme()

private fun saltNoteDesktopConfigDir(): File {
    val os = (System.getProperty("os.name") ?: "").lowercase()
    val base = when {
        os.contains("win") -> System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }?.let(::File)
            ?: File(System.getProperty("user.home") ?: ".", "AppData/Local")
        os.contains("mac") -> File(System.getProperty("user.home") ?: ".", "Library/Application Support")
        else -> System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() }?.let(::File)
            ?: File(System.getProperty("user.home") ?: ".", ".config")
    }
    return File(base, "SaltNote").apply { mkdirs() }
}

private fun vaultConfigFile(): File = File(saltNoteDesktopConfigDir(), "vault_path.txt")

actual fun systemLanguageTag(): String = Locale.getDefault().toLanguageTag()

actual fun isDesktopPlatform(): Boolean = true

actual fun isMacOsPlatform(): Boolean =
    (System.getProperty("os.name") ?: "").lowercase().contains("mac")

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) = Unit

actual fun saveLastVaultDirectory(path: String) {
    runCatching {
        vaultConfigFile().writeText(path.trim())
    }
}

actual fun defaultVaultDirectory(): String {
    val saved = runCatching {
        vaultConfigFile().takeIf { it.isFile }?.readText()?.trim()
    }.getOrNull()
    if (!saved.isNullOrBlank()) {
        val dir = File(saved)
        if (dir.exists() || dir.mkdirs()) {
            return dir.absolutePath
        }
    }
    val home = System.getProperty("user.home")
    return File(home, "SaltNoteVault").apply { mkdirs() }.absolutePath
}

actual fun defaultDeviceName(): String {
    val host = runCatching { InetAddress.getLocalHost().hostName }.getOrNull().orEmpty()
    val os = System.getProperty("os.name").orEmpty().split(" ").firstOrNull() ?: "Desktop"
    return if (host.isNotBlank()) "$host ($os)" else "SaltNote-$os"
}

private fun resolveSafeVaultFile(vaultPath: String, relPath: String): File? {
    val cleanRel = relPath
        .trim()
        .replace('\\', '/')
        .removePrefix("./")
        .trimStart('/')
    if (cleanRel.isEmpty() || cleanRel.contains("..")) return null
    return runCatching {
        val root = File(vaultPath).canonicalFile
        val target = File(root, cleanRel).canonicalFile
        target.takeIf { it != root && it.toPath().startsWith(root.toPath()) }
    }.getOrNull()
}

actual suspend fun getPdfPageCount(filePath: String): Int? = withContext(Dispatchers.IO) {
    try {
        Loader.loadPDF(previewPdfFile(filePath), IOUtils.createTempFileOnlyStreamCache()).use { it.numberOfPages }
    } catch (_: Exception) {
        null
    }
}

internal actual fun openPlatformPdfReader(
    client: SaltNoteClient,
    material: MaterialItemViewDto,
    expectedHash: String?,
) = client.openPdfReader(material.material.materialId, expectedHash)

actual fun openPdfRenderSession(renderPath: String): PdfRenderSession? = try {
    val document = Loader.loadPDF(previewPdfFile(renderPath), IOUtils.createTempFileOnlyStreamCache())
    try {
        val renderer = PDFRenderer(document).apply { isSubsamplingAllowed = true }
        CachedPdfRenderSession(document.numberOfPages, 64L * 1024 * 1024, { index, width ->
            renderDesktopPdfPage(document, renderer, index, width, MAX_READER_PAGE_PIXELS)
        }, document::close)
    } catch (error: Exception) {
        document.close()
        throw error
    }
} catch (_: Exception) {
    null
}

actual suspend fun renderPdfPageBitmap(
    filePath: String,
    pageIndex: Int,
    targetWidthPx: Int,
    maxPixels: Int,
): PdfPageRenderResult = withContext(Dispatchers.IO) {
    try {
        Loader.loadPDF(previewPdfFile(filePath), IOUtils.createTempFileOnlyStreamCache()).use { document ->
            if (pageIndex !in 0 until document.numberOfPages) return@withContext PdfPageRenderResult.Unavailable
            val renderer = PDFRenderer(document).apply { isSubsamplingAllowed = true }
            renderDesktopPdfPage(document, renderer, pageIndex, targetWidthPx, maxPixels)
                ?.let { PdfPageRenderResult.Rendered(it.bitmap) } ?: PdfPageRenderResult.Unavailable
        }
    } catch (_: Exception) {
        PdfPageRenderResult.Unavailable
    }
}

private fun renderDesktopPdfPage(
    document: org.apache.pdfbox.pdmodel.PDDocument,
    renderer: PDFRenderer,
    pageIndex: Int,
    targetWidthPx: Int,
    maxPixels: Int,
): PdfRenderedPage? {
    val page = document.getPage(pageIndex)
    val crop = page.cropBox
    val rotated = page.rotation == 90 || page.rotation == 270
    val width = if (rotated) crop.height else crop.width
    val height = if (rotated) crop.width else crop.height
    val scale = pdfPreviewScale(width.toDouble(), height.toDouble(), targetWidthPx, maxPixels) ?: return null
    // Leave room for the renderer's float-based DPI conversion at the pixel budget boundary.
    val image = renderer.renderImageWithDPI(pageIndex, (scale * 72 * 0.999999).toFloat())
    return try {
        if (image.width.toLong() * image.height > minOf(maxPixels, MAX_PDF_PREVIEW_PIXELS)) return null
        val bitmap = image.toComposeImageBitmap()
        PdfRenderedPage(bitmap, bitmap.asSkiaBitmap().rowBytes.toLong() * bitmap.height)
    } finally {
        image.flush()
    }
}

private fun previewPdfFile(path: String): File = File(path).also {
    require(it.isFile && it.length() in 1..MAX_VAULT_MATERIAL_BYTES)
}

actual fun loadImageBitmapFromVault(vaultPath: String, relPath: String): ImageBitmap? {
    val file = resolveSafeVaultFile(vaultPath, relPath) ?: return null
    if (!file.isFile) return null
    return runCatching {
        val bytes = file.readBytes()
        SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap()
    }.getOrNull()
}

actual fun readVaultAssetBytes(vaultPath: String, relPath: String): ByteArray? {
    val file = resolveSafeVaultFile(vaultPath, relPath) ?: return null
    if (!file.isFile) return null
    return runCatching { file.readBytes() }.getOrNull()
}

actual fun pickLocalImageBytes(): ByteArray? {
    val chooser = JFileChooser().apply {
        dialogTitle = "SaltNote"
        fileFilter = FileNameExtensionFilter("Images (PNG, JPG, WebP)", "png", "jpg", "jpeg", "webp")
    }
    return if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
        runCatching { chooser.selectedFile.readBytes() }.getOrNull()
    } else {
        null
    }
}

actual fun pickMaterialFile(
    strings: SaltStrings,
    onPicked: (PickedMaterialFile) -> Unit,
    onError: (String) -> Unit,
) {
    val picked = runCatching {
        val chooser = JFileChooser().apply {
            dialogTitle = strings.v05BetaStrings.cmdAddMaterial
            fileFilter = FileNameExtensionFilter(
                "Documents & Media (PDF, PPT, DOCX, XLSX, ...)",
                "pdf", "ppt", "pptx", "doc", "docx", "xls", "xlsx", "csv", "odp", "odt", "ods", "rtf", "txt", "md", "zip",
            )
            isAcceptAllFileFilterUsed = true
            fileSelectionMode = JFileChooser.FILES_ONLY
        }
        if (chooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) return
        val file = chooser.selectedFile
        require(file.isFile)
        val ext = file.extension.lowercase()
        PickedMaterialFile(file.name, ext, materialMimeType(ext), file.length(), file.absolutePath)
    }.getOrElse {
        onError(strings.v05BetaStrings.materialFileMissingHint)
        return
    }
    onPicked(picked)
}

actual fun stageMaterialSourceFile(localUriOrPath: String, fileExt: String): Pair<String, Boolean>? =
    File(localUriOrPath).takeIf { it.isFile }?.let { it.absolutePath to false }

internal actual fun deleteStagedMaterialFile(localPath: String) = Unit

private fun resolveMaterialFile(vaultPath: String, material: MaterialItemViewDto): File? =
    if (material.material.storageMode == VAULT_MATERIAL_STORAGE) {
        material.material.assetRelPath?.let { resolveSafeVaultFile(vaultPath, it) }
    } else {
        material.localUriOrPath?.takeIf { it.isNotBlank() }?.let(::File)
    }

actual fun openMaterialExternally(
    vaultPath: String,
    material: MaterialItemViewDto,
    strings: SaltStrings,
    onError: (String) -> Unit,
) {
    val file = resolveMaterialFile(vaultPath, material)?.takeIf { it.isFile }
    if (file == null) {
        onError(materialMissingMessage(material, strings))
        return
    }
    runCatching { Desktop.getDesktop().open(file) }
        .onFailure { onError(strings.v05BetaStrings.materialOpenFailedPrefix) }
}

actual fun revealMaterialInFolder(vaultPath: String, material: MaterialItemViewDto, onError: (String) -> Unit) {
    val strings = com.saltnote.ui.i18n.stringsFor(
        com.saltnote.ui.i18n.resolveAppLanguage("system", systemLanguageTag()),
    )
    val file = resolveMaterialFile(vaultPath, material)?.takeIf { it.isFile }
    if (file == null) {
        onError(materialMissingMessage(material, strings))
        return
    }
    runCatching {
        val os = System.getProperty("os.name").orEmpty().lowercase()
        when {
            os.startsWith("windows") -> ProcessBuilder("explorer.exe", "/select,${file.absolutePath}").start()
            os.startsWith("mac") -> ProcessBuilder("open", "-R", file.absolutePath).start()
            else -> Desktop.getDesktop().open(file.absoluteFile.parentFile)
        }
    }.onFailure { onError(strings.v05BetaStrings.materialOpenFailedPrefix) }
}

actual fun pickVaultDirectory(
    initialPath: String,
    strings: SaltStrings,
    onPicked: (String) -> Unit,
    onMessage: (String) -> Unit,
) {
    val chooser = JFileChooser(File(initialPath).takeIf { it.exists() }).apply {
        dialogTitle = strings.vaultDirectoryTitle
        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        isAcceptAllFileFilterUsed = false
    }
    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
        val selected = chooser.selectedFile.absolutePath
        onPicked(selected)
    }
}

actual fun exportMarkdownBackupWithPicker(
    client: SaltNoteClient,
    initialPath: String,
    strings: SaltStrings,
    onResult: (String) -> Unit,
) {
    val chooser = JFileChooser(File(initialPath).takeIf { it.exists() }).apply {
        dialogTitle = strings.exportMarkdownBackup
        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        isAcceptAllFileFilterUsed = false
    }
    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
        val outDir = chooser.selectedFile.absolutePath
        runCatching {
            client.exportMarkdownBackup(outDir)
        }.onSuccess { count ->
            onResult("${strings.backupExportedToast} ($count)")
        }.onFailure { err ->
            onResult("${strings.backupFailedPrefix}${err.message ?: ""}")
        }
    }
}

private val utcFmt: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())

actual fun formatUtcTimestamp(utcMs: Long): String {
    if (utcMs <= 0L) return "-"
    return runCatching { utcFmt.format(Instant.ofEpochMilli(utcMs)) }.getOrDefault("-")
}

actual fun currentHourOfDay(): Int = java.time.LocalTime.now().hour

actual fun setLanMulticastLock(enabled: Boolean) = Unit

@Volatile
private var headlessClipboardFallback: String? = null

actual fun copyTextToClipboard(text: String) {
    headlessClipboardFallback = text
    if (java.awt.GraphicsEnvironment.isHeadless()) return
    runCatching {
        val clipboard = Toolkit.getDefaultToolkit().systemClipboard
        clipboard.setContents(StringSelection(text), null)
    }
}

actual fun readTextFromClipboard(): String? {
    if (java.awt.GraphicsEnvironment.isHeadless()) return headlessClipboardFallback
    return runCatching {
        val clipboard = Toolkit.getDefaultToolkit().systemClipboard
        if (clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor)) {
            clipboard.getData(DataFlavor.stringFlavor) as? String
        } else {
            null
        }
    }.getOrElse { headlessClipboardFallback }
}

actual fun supportsLiveCameraQrScan(): Boolean = false

actual fun supportsInboxCameraCapture(): Boolean = false

actual fun hasMicrophonePermission(): Boolean = true

actual fun requestMicrophonePermission(onResult: (Boolean) -> Unit) {
    onResult(true)
}

actual fun currentNetworkState(): PlatformNetworkState =
    PlatformNetworkState(isOnline = true, isMetered = false, isWifiOrEthernet = true)

actual fun observeNetworkState(onChange: (PlatformNetworkState) -> Unit): () -> Unit {
    onChange(currentNetworkState())
    return {}
}

actual fun isNetworkMetered(): Boolean = false

actual fun observeNetworkMetered(onChange: (Boolean) -> Unit): () -> Unit {
    onChange(false)
    return {}
}

actual fun startVoiceRecording(onError: (String) -> Unit): PlatformVoiceRecorderSession? {
    return runCatching {
        val format = AudioFormat(16_000f, 16, 1, true, false)
        val info = DataLine.Info(TargetDataLine::class.java, format)
        if (!AudioSystem.isLineSupported(info)) {
            onError("No supported microphone input found on desktop")
            return null
        }
        val line = (AudioSystem.getLine(info) as TargetDataLine).apply {
            open(format)
            start()
        }
        val startedAtMs = System.currentTimeMillis()
        val pcmBuffer = ByteArrayOutputStream()
        val stopped = java.util.concurrent.atomic.AtomicBoolean(false)
        val worker = thread(isDaemon = true, name = "saltnote-desktop-rec") {
            val buf = ByteArray(4096)
            while (!stopped.get()) {
                val n = runCatching { line.read(buf, 0, buf.size) }.getOrDefault(-1)
                if (n > 0) {
                    synchronized(pcmBuffer) { pcmBuffer.write(buf, 0, n) }
                }
            }
        }
        object : PlatformVoiceRecorderSession {
            override fun stopAndRead(): RecordedAudioClip? {
                stopped.set(true)
                runCatching {
                    line.stop()
                    line.close()
                }
                runCatching { worker.join(500) }
                val pcmBytes = synchronized(pcmBuffer) { pcmBuffer.toByteArray() }
                if (pcmBytes.isEmpty()) return null
                val wavOut = ByteArrayOutputStream()
                val ais = javax.sound.sampled.AudioInputStream(
                    ByteArrayInputStream(pcmBytes),
                    format,
                    (pcmBytes.size / format.frameSize).toLong(),
                )
                AudioSystem.write(ais, AudioFileFormat.Type.WAVE, wavOut)
                val durationMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(100L).toInt()
                return RecordedAudioClip(wavOut.toByteArray(), "wav", durationMs)
            }

            override fun cancel() {
                stopped.set(true)
                runCatching {
                    line.stop()
                    line.close()
                }
            }
        }
    }.getOrElse { err ->
        onError(err.message ?: "Failed to start microphone")
        null
    }
}

actual fun playVaultAudio(
    vaultPath: String,
    relPath: String,
    onCompleted: () -> Unit,
    onError: (String) -> Unit,
): PlatformAudioPlaybackHandle? {
    val file = resolveSafeVaultFile(vaultPath, relPath)
    if (file == null || !file.exists()) {
        onError("Audio file not found: $relPath")
        return null
    }
    if (file.extension.equals("wav", ignoreCase = true) ||
        file.extension.equals("aiff", ignoreCase = true)
    ) {
        return runCatching {
            val clip: Clip = AudioSystem.getClip().apply {
                AudioSystem.getAudioInputStream(file).use { stream ->
                    open(stream)
                }
                addLineListener { ev ->
                    if (ev.type == LineEvent.Type.STOP && microsecondPosition >= microsecondLength - 10_000) {
                        close()
                        onCompleted()
                    }
                }
                start()
            }
            object : PlatformAudioPlaybackHandle {
                override fun isPlaying(): Boolean = clip.isRunning
                override fun pause() {
                    if (clip.isRunning) clip.stop()
                }
                override fun resume() {
                    if (!clip.isRunning) clip.start()
                }
                override fun stop() {
                    runCatching {
                        clip.stop()
                        clip.close()
                    }
                }
            }
        }.getOrElse {
            openWithSystemPlayer(file, onCompleted, onError)
            null
        }
    }
    // Option 2.A: Lightweight OS media handoff for .opus/.ogg/.m4a on Desktop (zero C-toolchain bloat)
    openWithSystemPlayer(file, onCompleted, onError)
    return null
}

private fun openWithSystemPlayer(
    file: File,
    onCompleted: () -> Unit,
    onError: (String) -> Unit,
) {
    runCatching {
        if (Desktop.isDesktopSupported()) {
            Desktop.getDesktop().open(file)
            onCompleted()
        } else {
            onError("Desktop media opener not supported on this OS")
        }
    }.onFailure { err ->
        onError(err.message ?: "Failed to open audio file")
    }
}

private fun encodeSkiaWebpScaled(rawBytes: ByteArray, maxLongEdge: Int, quality: Int): ByteArray? = runCatching {
    SkiaImage.makeFromEncoded(rawBytes).use { src ->
        val srcW = src.width.coerceAtLeast(1)
        val srcH = src.height.coerceAtLeast(1)
        val longEdge = maxOf(srcW, srcH)
        val scale = if (longEdge > maxLongEdge) maxLongEdge.toFloat() / longEdge.toFloat() else 1f
        val dstW = (srcW * scale).roundToInt().coerceAtLeast(1)
        val dstH = (srcH * scale).roundToInt().coerceAtLeast(1)
        SkiaSurface.makeRasterN32Premul(dstW, dstH).use { surface ->
            val canvas: SkiaCanvas = surface.canvas
            canvas.drawImageRect(
                src,
                SkiaRect.makeWH(srcW.toFloat(), srcH.toFloat()),
                SkiaRect.makeWH(dstW.toFloat(), dstH.toFloat()),
            )
            surface.makeImageSnapshot().use { snapshot ->
                snapshot.encodeToData(EncodedImageFormat.WEBP, quality)?.bytes
            }
        }
    }
}.getOrNull()

@Composable
actual fun PlatformInboxCameraCaptureDialog(
    initialPrivate: Boolean,
    onCaptured: (primaryWebp: ByteArray, thumbWebp: ByteArray, isPrivate: Boolean, noteText: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    var isBoardMode by remember { mutableStateOf(true) }
    var isPrivate by remember { mutableStateOf(initialPrivate) }
    var noteText by remember { mutableStateOf("") }
    var pickedBytes by remember { mutableStateOf<ByteArray?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings.capturePhoto) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SaltFilterChip(
                        selected = isBoardMode,
                        onClick = { isBoardMode = true },
                        label = { Text(strings.cameraModeBoard) },
                    )
                    SaltFilterChip(
                        selected = !isBoardMode,
                        onClick = { isBoardMode = false },
                        label = { Text(strings.cameraModeJournal) },
                    )
                }
                FilledTonalButton(
                    onClick = {
                        val bytes = pickLocalImageBytes()
                        if (bytes != null) {
                            pickedBytes = bytes
                            errorText = null
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.PhotoLibrary, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (pickedBytes == null) strings.insertImageDesc else "${strings.insertImageDesc} ✓")
                }
                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    label = { Text(strings.captureText) },
                    singleLine = false,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (isPrivate) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(strings.privateLabel, modifier = Modifier.weight(1f))
                    Switch(checked = isPrivate, onCheckedChange = { isPrivate = it })
                }
                if (errorText != null) {
                    Text(errorText!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = pickedBytes != null,
                onClick = {
                    val raw = pickedBytes ?: return@Button
                    val maxEdge = if (isBoardMode) 1600 else 1280
                    val primary = encodeSkiaWebpScaled(raw, maxEdge, 82)
                    val thumb = encodeSkiaWebpScaled(raw, 320, 75)
                    if (primary != null && thumb != null) {
                        onCaptured(primary, thumb, isPrivate, noteText.trim().ifBlank { null })
                    } else {
                        errorText = "Failed to encode WebP image"
                    }
                },
            ) { Text(strings.save) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(strings.cancel) }
        },
    )
}

private fun decodeQrFromImageFile(file: File): String? = runCatching {
    val img = ImageIO.read(file) ?: return null
    val w = img.width
    val h = img.height
    val pixels = IntArray(w * h)
    img.getRGB(0, 0, w, h, pixels, 0, w)
    val source = RGBLuminanceSource(w, h, pixels)
    val bitmap = BinaryBitmap(HybridBinarizer(source))
    MultiFormatReader().decode(bitmap).text
}.getOrNull()

@Composable
actual fun PlatformQrScannerDialog(
    onScanned: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    var pastedUri by remember { mutableStateOf(readTextFromClipboard().orEmpty().takeIf { it.contains("saltnote://pair") }.orEmpty()) }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings.pairingDialogTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = strings.pairingDialogPrompt,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = pastedUri,
                    onValueChange = {
                        pastedUri = it
                        errorText = null
                    },
                    label = { Text(strings.pairingUriLabel) },
                    placeholder = { Text("saltnote://pair?host=192.168.1.10&port=47821&fp=...") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
                FilledTonalButton(
                    onClick = {
                        val chooser = JFileChooser().apply {
                            dialogTitle = strings.decodeQrFromImage
                            fileFilter = FileNameExtensionFilter("Images (PNG, JPG)", "png", "jpg", "jpeg")
                        }
                        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                            val decoded = decodeQrFromImageFile(chooser.selectedFile)
                            if (!decoded.isNullOrBlank()) {
                                onScanned(decoded)
                            } else {
                                errorText = strings.invalidQrImageError
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(strings.decodeQrFromImage)
                }
                if (errorText != null) {
                    Text(
                        text = errorText!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = pastedUri.trim()
                    if (trimmed.isNotEmpty()) {
                        onScanned(trimmed)
                    } else {
                        errorText = strings.missingPairingUriError
                    }
                },
            ) {
                Text(strings.connectAndSync)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(strings.cancel) }
        },
    )
}

private data class DesktopWetPoint(
    val x: Float,
    val y: Float,
    val pressure: Float,
)

@OptIn(ExperimentalComposeUiApi::class)
@Composable
actual fun PlatformInkSurface(
    modifier: Modifier,
    toolKind: String,
    strokeColor: Color,
    strokeWidth: Float,
    panX: Float,
    panY: Float,
    zoom: Float,
    stylusOnlyMode: Boolean,
    allowTouchScrollPassThrough: Boolean,
    inkBounds: Rect?,
    onPanZoom: (dx: Float, dy: Float, zoomFactor: Float, pivotX: Float, pivotY: Float) -> Unit,
    onStrokeCompleted: (worldPoints: List<StrokeSample>) -> Unit,
    onEraserMove: (worldX: Float, worldY: Float) -> Unit,
    onInkingStateChanged: (Boolean) -> Unit,
) {
    val currentBounds by rememberUpdatedState(inkBounds)
    val currentTool by rememberUpdatedState(toolKind)
    val currentPanX by rememberUpdatedState(panX)
    val currentPanY by rememberUpdatedState(panY)
    val currentZoom by rememberUpdatedState(zoom)
    val currentStylusOnly by rememberUpdatedState(stylusOnlyMode)
    val currentPassThrough by rememberUpdatedState(allowTouchScrollPassThrough)
    val currentOnPanZoom by rememberUpdatedState(onPanZoom)
    val currentOnStrokeCompleted by rememberUpdatedState(onStrokeCompleted)
    val currentOnEraserMove by rememberUpdatedState(onEraserMove)
    val currentOnInkingChanged by rememberUpdatedState(onInkingStateChanged)

    val activeWetPoints = remember { mutableStateListOf<DesktopWetPoint>() }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .drawWithContent {
                if (inkBounds == null) drawContent()
                else clipRect(panX + inkBounds.left * zoom, panY + inkBounds.top * zoom,
                    panX + inkBounds.right * zoom, panY + inkBounds.bottom * zoom) { this@drawWithContent.drawContent() }
            }
            .onPointerEvent(PointerEventType.Scroll) { event ->
                if (currentPassThrough) return@onPointerEvent
                if (activeWetPoints.isNotEmpty()) return@onPointerEvent
                val change = event.changes.firstOrNull() ?: return@onPointerEvent
                val deltaY = change.scrollDelta.y
                if (deltaY != 0f) {
                    val factor = if (deltaY < 0f) 1.12f else 1f / 1.12f
                    currentOnPanZoom(0f, 0f, factor, change.position.x, change.position.y)
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val isTouch = down.type == PointerType.Touch
                    val isRightDrag = currentEvent.buttons.isSecondaryPressed
                    val tool = currentTool

                    // In stylus-only mode on touch-screen laptops, let finger scroll/pan instead of drawing
                    if (currentStylusOnly && isTouch) {
                        if (currentPassThrough) return@awaitEachGesture
                        do {
                            val event = awaitPointerEvent()
                            val pan = event.calculatePan()
                            val factor = event.calculateZoom()
                            val pivot = event.calculateCentroid(useCurrent = false)
                            if (pivot != Offset.Unspecified && (pan != Offset.Zero || factor != 1f)) {
                                currentOnPanZoom(pan.x, pan.y, factor, pivot.x, pivot.y)
                                event.changes.forEach { it.consume() }
                            }
                        } while (event.changes.any { it.pressed })
                        return@awaitEachGesture
                    }

                    if (tool == "pan" || isRightDrag) {
                        down.consume()
                        var lastPos = down.position
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: break
                            if (!change.pressed) break
                            val dx = change.position.x - lastPos.x
                            val dy = change.position.y - lastPos.y
                            lastPos = change.position
                            currentOnPanZoom(dx, dy, 1f, change.position.x, change.position.y)
                            change.consume()
                        }
                        return@awaitEachGesture
                    }

                    if (tool == "eraser") {
                        down.consume()
                        currentOnInkingChanged(true)
                        try {
                            fun emitErase(pos: Offset) {
                                val wx = (pos.x - currentPanX) / currentZoom
                                val wy = (pos.y - currentPanY) / currentZoom
                                currentOnEraserMove(wx, wy)
                            }
                            emitErase(down.position)
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull() ?: break
                                if (!change.pressed) break
                                emitErase(change.position)
                                change.consume()
                            }
                        } finally {
                            currentOnInkingChanged(false)
                        }
                        return@awaitEachGesture
                    }

                    if (tool == "select") {
                        return@awaitEachGesture
                    }

                    val bounds = currentBounds
                    if (bounds != null) {
                        val x = (down.position.x - currentPanX) / currentZoom
                        val y = (down.position.y - currentPanY) / currentZoom
                        if (x !in bounds.left..bounds.right || y !in bounds.top..bounds.bottom) return@awaitEachGesture
                    }

                    // Consume down immediately so vertical strokes inside inline canvases never fight parent scroll
                    down.consume()
                    currentOnInkingChanged(true)
                    try {
                        val collected = mutableListOf<StrokeSample>()
                        activeWetPoints.clear()
                        var prevScreen = down.position
                        var prevTime = down.uptimeMillis
                        var smoothedP: Float? = null

                        fun appendSample(screenPos: Offset, uptimeMs: Long, rawPressure: Float, forceAccept: Boolean = false) {
                            val dt = (uptimeMs - prevTime).coerceAtLeast(1L)
                            val dist = hypot(
                                (screenPos.x - prevScreen.x).toDouble(),
                                (screenPos.y - prevScreen.y).toDouble(),
                            ).toFloat()
                            if (!forceAccept && collected.isNotEmpty() && dist < 0.75f) return

                            val targetP = if (rawPressure > 0.01f && rawPressure != 1f) {
                                rawPressure.coerceIn(StrokeGeometry.PRESSURE_MIN, StrokeGeometry.PRESSURE_MAX)
                            } else if (collected.isEmpty()) {
                                0.62f
                            } else {
                                StrokeGeometry.simulateDesktopMousePressure(dist, dt)
                            }
                            val finalP = StrokeGeometry.smoothPressure(smoothedP, targetP)
                            smoothedP = finalP

                            val wx = (screenPos.x - currentPanX) / currentZoom
                            val wy = (screenPos.y - currentPanY) / currentZoom
                            collected.add(StrokeSample(wx, wy, finalP, dt.toInt()))
                            activeWetPoints.add(DesktopWetPoint(screenPos.x, screenPos.y, finalP))
                            prevScreen = screenPos
                            prevTime = uptimeMs
                        }

                        appendSample(down.position, down.uptimeMillis, down.pressure, forceAccept = true)

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                appendSample(change.position, change.uptimeMillis, change.pressure, forceAccept = false)
                                break
                            }
                            appendSample(change.position, change.uptimeMillis, change.pressure, forceAccept = false)
                            change.consume()
                        }

                        // Synchronously publish optimistic dry-ink BEFORE clearing wet ink -> 0-frame blink!
                        if (collected.isNotEmpty()) {
                            currentOnStrokeCompleted(collected)
                        }
                    } finally {
                        activeWetPoints.clear()
                        currentOnInkingChanged(false)
                    }
                }
            },
    ) {
        val count = activeWetPoints.size
        if (count == 0) return@Canvas

        val isHalo = StrokeGeometry.isHalo(toolKind)
        val isHighlighter = StrokeGeometry.isHighlighter(toolKind)
        val effectiveColor = if (isHighlighter) strokeColor.copy(alpha = StrokeGeometry.HIGHLIGHTER_ALPHA) else strokeColor
        val dashEffect = if (isHalo) PathEffect.dashPathEffect(floatArrayOf(14f, 10f), 0f) else null

        if (count == 1) {
            val pt = activeWetPoints[0]
            val r = StrokeGeometry.dotRadius(toolKind, strokeWidth, pt.pressure) * zoom
            drawCircle(color = effectiveColor, radius = r, center = Offset(pt.x, pt.y))
            return@Canvas
        }

        if (isHighlighter || isHalo) {
            val path = Path().apply {
                moveTo(activeWetPoints[0].x, activeWetPoints[0].y)
                if (count == 2) {
                    lineTo(activeWetPoints[1].x, activeWetPoints[1].y)
                } else {
                    for (i in 1 until count - 1) {
                        val cur = activeWetPoints[i]
                        val next = activeWetPoints[i + 1]
                        quadraticTo(cur.x, cur.y, (cur.x + next.x) * 0.5f, (cur.y + next.y) * 0.5f)
                    }
                    val last = activeWetPoints.last()
                    lineTo(last.x, last.y)
                }
            }
            val w = StrokeGeometry.worldWidth(toolKind, strokeWidth, 0.65f) * zoom
            drawPath(
                path = path,
                color = effectiveColor,
                style = Stroke(
                    width = w,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                    pathEffect = dashEffect,
                ),
            )
            return@Canvas
        }

        // Exact 1:1 midpoint quadratic-Bezier per-segment pressure rendering matching StrokeRenderer.kt
        var prevMidX = activeWetPoints[0].x
        var prevMidY = activeWetPoints[0].y
        val segPath = Path()
        for (i in 1 until count) {
            val prev = activeWetPoints[i - 1]
            val cur = activeWetPoints[i]
            val midX = if (i == count - 1) cur.x else (prev.x + cur.x) * 0.5f
            val midY = if (i == count - 1) cur.y else (prev.y + cur.y) * 0.5f
            val avgP = (prev.pressure + cur.pressure) * 0.5f
            val w = StrokeGeometry.worldWidth(toolKind, strokeWidth, avgP) * zoom

            segPath.reset()
            segPath.moveTo(prevMidX, prevMidY)
            segPath.quadraticTo(prev.x, prev.y, midX, midY)
            drawPath(
                path = segPath,
                color = effectiveColor,
                style = Stroke(
                    width = w,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
            prevMidX = midX
            prevMidY = midY
        }
    }
}

internal actual fun <T> withLivePdfSource(
    client: SaltNoteClient,
    material: MaterialItemViewDto,
    action: (String?) -> T,
): T = action(null)

internal actual fun cropPdfBitmapToPngBase64(
    bitmap: ImageBitmap,
    rect: com.saltnote.bridge.NormalizedRectDto,
    maxLongEdge: Int,
): CroppedImagePayload? = runCatching {
    val skiaBmp = bitmap.asSkiaBitmap()
    val srcW = skiaBmp.width
    val srcH = skiaBmp.height
    if (srcW <= 0 || srcH <= 0) return@runCatching null
    val x0 = (rect.x0 * srcW).toInt().coerceIn(0, srcW - 1)
    val y0 = (rect.y0 * srcH).toInt().coerceIn(0, srcH - 1)
    val x1 = (rect.x1 * srcW).toInt().coerceIn(x0 + 1, srcW)
    val y1 = (rect.y1 * srcH).toInt().coerceIn(y0 + 1, srcH)
    val cropW = (x1 - x0).coerceAtLeast(1)
    val cropH = (y1 - y0).coerceAtLeast(1)
    val info = org.jetbrains.skia.ImageInfo(
        cropW,
        cropH,
        org.jetbrains.skia.ColorType.BGRA_8888,
        org.jetbrains.skia.ColorAlphaType.UNPREMUL,
    )
    val bgra = skiaBmp.readPixels(info, cropW * 4, x0, y0)
        ?: error("Skia readPixels returned null for ${srcW}x${srcH} crop ${cropW}x${cropH}")
    val sub = java.awt.image.BufferedImage(cropW, cropH, java.awt.image.BufferedImage.TYPE_INT_ARGB)
    val argb = IntArray(cropW * cropH)
    var p = 0
    var i = 0
    while (p < argb.size) {
        val b = bgra[i].toInt() and 0xFF
        val g = bgra[i + 1].toInt() and 0xFF
        val r = bgra[i + 2].toInt() and 0xFF
        val a = bgra[i + 3].toInt() and 0xFF
        argb[p] = (a shl 24) or (r shl 16) or (g shl 8) or b
        p++
        i += 4
    }
    sub.setRGB(0, 0, cropW, cropH, argb, 0, cropW)
    val maxDim = maxOf(cropW, cropH)
    val (outW, outH) = if (maxDim > maxLongEdge) {
        val scale = maxLongEdge.toDouble() / maxDim.toDouble()
        (cropW * scale).toInt().coerceAtLeast(1) to (cropH * scale).toInt().coerceAtLeast(1)
    } else cropW to cropH
    val outImg = if (outW == cropW && outH == cropH) {
        sub
    } else {
        java.awt.image.BufferedImage(outW, outH, java.awt.image.BufferedImage.TYPE_INT_ARGB).also { scaled ->
            val g = scaled.createGraphics()
            try {
                g.setRenderingHint(
                    java.awt.RenderingHints.KEY_INTERPOLATION,
                    java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR,
                )
                g.drawImage(sub, 0, 0, outW, outH, null)
            } finally {
                g.dispose()
            }
        }
    }
    val baos = java.io.ByteArrayOutputStream()
    ImageIO.write(outImg, "png", baos)
    val encoded = java.util.Base64.getEncoder().encodeToString(baos.toByteArray())
    CroppedImagePayload(outW, outH, "image/png", encoded)
}.onFailure { it.printStackTrace() }.getOrNull()

internal actual fun decodeBase64ImageBitmap(base64: String): ImageBitmap? = runCatching {
    val bytes = java.util.Base64.getDecoder().decode(base64.trim())
    SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap()
}.getOrNull()

actual fun currentTimeZoneId(): String = ZoneId.systemDefault().id

actual fun currentDayWindow(
    zoneIdOverride: String?,
    dayOffset: Int,
): com.saltnote.bridge.DayWindowDto {
    val zone = runCatching {
        if (zoneIdOverride.isNullOrBlank()) ZoneId.systemDefault() else ZoneId.of(zoneIdOverride.trim())
    }.getOrDefault(ZoneId.systemDefault())
    val nowInstant = Instant.now()
    val localDate = nowInstant.atZone(zone).toLocalDate().plusDays(dayOffset.toLong())
    val startInstant = localDate.atStartOfDay(zone).toInstant()
    val endInstant = localDate.plusDays(1).atStartOfDay(zone).toInstant()
    return com.saltnote.bridge.DayWindowDto(
        localDate = localDate.toString(),
        weekday = localDate.dayOfWeek.value,
        zoneId = zone.id,
        dayStartUtc = startInstant.toEpochMilli(),
        dayEndUtc = endInstant.toEpochMilli(),
        nowUtc = nowInstant.toEpochMilli(),
    )
}

actual fun weekDayWindows(
    days: Int,
    zoneIdOverride: String?,
): List<com.saltnote.bridge.DayWindowDto> =
    (0 until days.coerceIn(1, 31)).map { offset -> currentDayWindow(zoneIdOverride, offset) }

actual fun monotonicMillis(): Long = System.nanoTime() / 1_000_000L

actual fun currentUtcMillis(): Long = System.currentTimeMillis()

actual fun defaultStagingParentDir(vaultPath: String): String {
    val parent = File(vaultPath).absoluteFile.parentFile ?: File(System.getProperty("java.io.tmpdir"))
    return File(parent, ".saltnote-staging").apply { mkdirs() }.absolutePath
}

actual fun writeTempFileBytes(prefix: String, suffix: String, bytes: ByteArray): String {
    val file = File.createTempFile(prefix, suffix)
    file.writeBytes(bytes)
    return file.absolutePath
}

actual fun deleteTempFileQuietly(path: String) {
    runCatching { File(path).delete() }
}

actual fun pickBackupSavePath(
    initialDir: String,
    suggestedName: String,
    strings: SaltStrings,
    onPicked: (String) -> Unit,
    onError: (String) -> Unit,
) {
    val baseDir = File(initialDir).absoluteFile.parentFile?.takeIf { it.exists() }
        ?: File(System.getProperty("user.home"))
    val chooser = JFileChooser(baseDir).apply {
        dialogTitle = strings.v10RcStrings.recovery.createFullBackupAction
        selectedFile = File(baseDir, suggestedName)
    }
    if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) {
        var target = chooser.selectedFile.absolutePath
        if (!target.endsWith(".saltbackup", ignoreCase = true)) {
            target += ".saltbackup"
        }
        onPicked(target)
    }
}

actual fun pickBackupArchivePath(
    initialDir: String,
    strings: SaltStrings,
    onPicked: (String) -> Unit,
    onError: (String) -> Unit,
) {
    val baseDir = File(initialDir).absoluteFile.parentFile?.takeIf { it.exists() }
        ?: File(System.getProperty("user.home"))
    val chooser = JFileChooser(baseDir).apply {
        dialogTitle = strings.v10RcStrings.recovery.selectArchiveAction
        fileSelectionMode = JFileChooser.FILES_ONLY
    }
    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
        onPicked(chooser.selectedFile.absolutePath)
    }
}

actual fun pickRestoreTargetDir(
    initialDir: String,
    strings: SaltStrings,
    onPicked: (String) -> Unit,
    onError: (String) -> Unit,
) {
    val baseDir = File(initialDir).absoluteFile.parentFile?.takeIf { it.exists() }
        ?: File(System.getProperty("user.home"))
    val chooser = JFileChooser(baseDir).apply {
        dialogTitle = strings.v10RcStrings.recovery.selectRestoreDirAction
        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        isAcceptAllFileFilterUsed = false
    }
    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
        val chosen = chooser.selectedFile
        val resolved = if (chosen.exists() && chosen.isDirectory && !chosen.list().isNullOrEmpty()) {
            File(chosen, "SaltNote-Restored-${System.currentTimeMillis()}")
        } else {
            chosen
        }
        onPicked(resolved.absolutePath)
    }
}

actual fun finalizeBackupSaveTarget(
    stagedPath: String,
    targetUriOrPath: String,
    expectedSha256: String,
): com.saltnote.bridge.BackupVerificationStatusDto =
    com.saltnote.bridge.BackupVerificationStatusDto.Verified

actual fun prepareBackupArchiveForRead(uriOrPath: String): Pair<String, Boolean>? =
    File(uriOrPath).takeIf { it.isFile }?.let { it.absolutePath to false }
