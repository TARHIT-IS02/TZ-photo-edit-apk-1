package com.tzerone.tzphotoedit

import com.tzerone.tzphotoedit.MainActivity.PickSingleRasterImageContract
import com.tzerone.tzphotoedit.MainActivity.PickMultipleRasterImagesContract
import com.tzerone.tzphotoedit.MainActivity.PickSvgFromGalleryContract

import android.Manifest
import android.app.Activity
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updateLayoutParams
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzerone.tzphotoedit.databinding.ActivityMainBinding
import com.tzerone.tzphotoedit.engine.LayerCopyHelper
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.SvgVectorCodec
import com.tzerone.tzphotoedit.engine.TextToShapeConverter
import com.tzerone.tzphotoedit.model.AppSettingsData
import com.tzerone.tzphotoedit.model.AppSettingsStore
import com.tzerone.tzphotoedit.model.AppStorageManager
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.AssetRepository
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.BoundedShapeLabel
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.DrawingLayer
import com.tzerone.tzphotoedit.model.FontEntry
import com.tzerone.tzphotoedit.model.GridState
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.JsonPresetCodec
import com.tzerone.tzphotoedit.model.LayerGroup
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.SavedBackgroundPreset
import com.tzerone.tzphotoedit.model.SavedTextStyle
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.StickerRepository
import com.tzerone.tzphotoedit.model.StudioTab
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.model.ToolArea
import com.tzerone.tzphotoedit.model.ToolsModifierStore
import com.tzerone.tzphotoedit.ui.AdvanceDialogs
import com.tzerone.tzphotoedit.ui.BottomStripCallbacks
import com.tzerone.tzphotoedit.ui.BottomStripController
import com.tzerone.tzphotoedit.ui.BrushPickerController
import com.tzerone.tzphotoedit.ui.CompactDropdown
import com.tzerone.tzphotoedit.ui.Dialogs
import com.tzerone.tzphotoedit.ui.LayersDrawerController
import com.tzerone.tzphotoedit.ui.OptionExpandController
import com.tzerone.tzphotoedit.ui.SettingsDialogController
import com.tzerone.tzphotoedit.ui.StickerDialog
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.ui.dialogs.DialogUiHelpers
import com.tzerone.tzphotoedit.ui.dialogs.LayoutPresetDialog
import com.tzerone.tzphotoedit.ui.dialogs.StartupRecoveryDialog
import com.tzerone.tzphotoedit.ui.dialogs.SvgInputDialogs
import com.tzerone.tzphotoedit.undo.HistoryManager
import com.tzerone.tzphotoedit.view.CanvasStageView
import com.google.android.material.snackbar.Snackbar
import android.webkit.MimeTypeMap
import com.tzerone.tzphotoedit.engine.BrushPackCodec
import com.tzerone.tzphotoedit.engine.adobe.PsdCodec
import java.util.Locale
import com.tzerone.tzphotoedit.model.BrushPackRepository
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

internal fun MainActivity.openImportProjectPickerImpl(onImported: (ProjectState) -> Unit) {
    pendingProjectImportCallback = onImported
    importProjectLauncher.launch(arrayOf("*/*"))
}

internal fun MainActivity.createExportJsonLauncher() =
    registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val payload = pendingExportJson
        pendingExportJson = null
        if (uri != null && payload != null) {
            RenderCacheManager.ioExecutor.execute {
                try {
                    val res = runCatching {
                        contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(payload.toByteArray(Charsets.UTF_8))
                        }
                    }
                    RenderCacheManager.postMain {
                        if (isDestroyed || isFinishing) return@postMain
                        res.onSuccess {
                            Toast.makeText(this, "Exported JSON", Toast.LENGTH_SHORT).show()
                        }.onFailure {
                            Toast.makeText(this, "Failed to export JSON", Toast.LENGTH_SHORT).show()
                        }
                    }
            
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                } catch (_: Throwable) {}
            }
        }
    }

internal fun MainActivity.createImportJsonLauncher() =
    registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val cb = pendingImportCallback
        pendingImportCallback = null
        if (uri != null && cb != null) {
            val appCtx = applicationContext
            RenderCacheManager.ioExecutor.execute {
                try {
                    val res = runCatching {
                        appCtx.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    }
                    RenderCacheManager.postMain {
                        if (isDestroyed || isFinishing) return@postMain
                        res.onSuccess { text ->
                            if (!text.isNullOrBlank()) {
                                cb(text)
                            } else {
                                Toast.makeText(this, "Selected file is empty", Toast.LENGTH_SHORT).show()
                            }
                        }.onFailure {
                            Toast.makeText(this, "Failed to read JSON file", Toast.LENGTH_SHORT).show()
                        }
                    }
            
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                } catch (_: Throwable) {}
            }
        }
    }

internal fun MainActivity.requestExportJsonImpl(suggestedName: String, content: String) {
    pendingExportJson = content
    exportJsonLauncher.launch(suggestedName)
}

internal fun MainActivity.requestImportJsonImpl(onLoaded: (String) -> Unit) {
    pendingImportCallback = onLoaded
    importJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
}

internal fun MainActivity.createImportCustomFontsLauncher() =
    registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val cb = pendingFontImportCallback
        pendingFontImportCallback = null
        if (uris.isNullOrEmpty()) {
            cb?.invoke(emptyList())
            return@registerForActivityResult
        }
        val appCtx = applicationContext
        RenderCacheManager.ioExecutor.execute {
            try {
                val imported = AppStorageManager.importCustomFontUris(appCtx, uris)
                RenderCacheManager.postMain {
                    if (isDestroyed || isFinishing) return@postMain
                    if (imported.isNotEmpty()) {
                        Toast.makeText(
                            this,
                            if (imported.size == 1) "Imported font: ${imported.first().displayName}"
                            else "Imported ${imported.size} fonts to fonts/",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        Toast.makeText(
                            this,
                            "Select valid .ttf, .otf, or .ttc font files",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    cb?.invoke(imported)
                }
        
            } catch (_: OutOfMemoryError) {
                com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
            } catch (_: Throwable) {}
        }
    }

internal fun MainActivity.requestImportCustomFontsImpl(onImported: (List<FontEntry>) -> Unit) {
    pendingFontImportCallback = onImported
    importCustomFontsLauncher.launch(
        arrayOf("font/*", "application/x-font-ttf", "application/x-font-otf", "application/octet-stream", "*/*")
    )
}

internal fun MainActivity.createImportBrushFilesLauncher() =
    registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val cb = pendingBrushImportCallback
        pendingBrushImportCallback = null
        if (uris.isNullOrEmpty() || cb == null) {
            cb?.invoke(emptyList())
            return@registerForActivityResult
        }
        val appCtx = applicationContext
        RenderCacheManager.ioExecutor.execute {
            val loaded = ArrayList<Pair<String, ByteArray>>()
            var lastErrorMsg: String? = null
            try {
                for (uri in uris) {
                    val name = queryUriDisplayName(appCtx, uri) ?: "brush_file"
                    val readRes = runCatching {
                        appCtx.contentResolver.openInputStream(uri)?.use { ins ->
                            val buf = java.io.ByteArrayOutputStream()
                            val chunk = ByteArray(32768)
                            var total = 0
                            while (true) {
                                val n = ins.read(chunk)
                                if (n <= 0) break
                                total += n
                                if (total > BrushPackCodec.MAX_INPUT_BYTES) {
                                    val mb = BrushPackCodec.MAX_INPUT_BYTES / (1024 * 1024)
                                    throw IllegalStateException("$name exceeds $mb MB limit")
                                }
                                buf.write(chunk, 0, n)
                            }
                            buf.toByteArray()
                        } ?: throw IllegalStateException("Could not open $name")
                    }
                    readRes.onSuccess { bytes ->
                        if (bytes.isNotEmpty()) {
                            loaded.add(name to bytes)
                        }
                    }.onFailure { err ->
                        lastErrorMsg = err.message
                    }
                }
            } catch (_: OutOfMemoryError) {
                com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                lastErrorMsg = "Out of memory while reading brush file"
            } catch (t: Throwable) {
                lastErrorMsg = t.message
            } finally {
                RenderCacheManager.postMain {
                    if (isDestroyed || isFinishing) return@postMain
                    if (loaded.isEmpty() && !lastErrorMsg.isNullOrBlank()) {
                        Toast.makeText(this, lastErrorMsg, Toast.LENGTH_SHORT).show()
                    }
                    cb(loaded)
                }
            }
        }
    }

internal fun MainActivity.createExportBrushFileLauncher() =
    registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val payload = pendingExportBrushBytes
        val fileName = pendingExportBrushName
        val mime = pendingExportBrushMime
        val cb = pendingExportBrushCallback
        pendingExportBrushBytes = null
        pendingExportBrushCallback = null
        if (uri == null || payload == null) {
            cb?.invoke(false)
            return@registerForActivityResult
        }
        val appCtx = applicationContext
        RenderCacheManager.ioExecutor.execute {
            try {
                val ok = runCatching {
                    appCtx.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(payload)
                        out.flush()
                    } ?: error("Cannot open output stream")
                }.isSuccess
                val cachedShare = if (ok) writeBrushShareCacheFile(appCtx, fileName, payload) else null
                RenderCacheManager.postMain {
                    if (isDestroyed || isFinishing) return@postMain
                    cb?.invoke(ok)
                    if (ok) {
                        val bar = Snackbar.make(binding.root, "Saved $fileName", Snackbar.LENGTH_LONG)
                        if (cachedShare != null) {
                            bar.setAction("Share") {
                                shareBrushCacheFile(cachedShare, mime, fileName)
                            }
                        }
                        bar.show()
                    } else {
                        Toast.makeText(this, "Failed to save $fileName", Toast.LENGTH_SHORT).show()
                    }
                }
        
            } catch (_: OutOfMemoryError) {
                com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
            } catch (_: Throwable) {}
        }
    }

internal fun MainActivity.queryUriDisplayNameImpl(context: Context, uri: Uri): String? {
    var name: String? = null
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) name = c.getString(idx)?.takeIf { it.isNotBlank() }
            }
        }
    }
    if (name.isNullOrBlank()) {
        name = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
    }
    if (!name.isNullOrBlank() && !name!!.contains('.')) {
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()?.lowercase(Locale.US)
        val ext = when {
            mime == null -> null
            mime.contains("photoshop") -> "psd"
            mime.contains("svg") -> "svg"
            else -> MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
        }
        if (!ext.isNullOrBlank()) {
            name = "$name.$ext"
        }
    }
    return name
}

internal fun MainActivity.writeBrushShareCacheFileImpl(context: Context, fileName: String, bytes: ByteArray): File? {
    return runCatching {
        val dir = File(context.cacheDir, "shared_brushes").apply { mkdirs() }
        val safe = AppStorageManager.sanitizeFileName(fileName, "brushes.brushpack")
        val out = File(dir, safe)
        out.writeBytes(bytes)
        out
    }.getOrNull()
}

internal fun MainActivity.shareBrushCacheFileImpl(file: File, mimeType: String, title: String) {
    runCatching {
        val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, "Share Brushes"))
    }.onFailure {
        Toast.makeText(this, "No share app available", Toast.LENGTH_SHORT).show()
    }
}

internal fun MainActivity.requestImportBrushFilesImpl(onLoaded: (List<Pair<String, ByteArray>>) -> Unit) {
    pendingBrushImportCallback = onLoaded
    importBrushFilesLauncher.launch(arrayOf("*/*"))
}

internal fun MainActivity.requestExportBrushFileImpl(
        suggestedFileName: String,
        mimeType: String,
        bytes: ByteArray,
        onSaved: (Boolean) -> Unit
    ) {
    pendingExportBrushName = suggestedFileName
    pendingExportBrushMime = mimeType
    pendingExportBrushBytes = bytes
    pendingExportBrushCallback = onSaved
    exportBrushFileLauncher.launch(suggestedFileName)
}

internal fun MainActivity.requestShareBrushBytesImpl(fileName: String, mimeType: String, bytes: ByteArray) {
    val appCtx = applicationContext
    RenderCacheManager.ioExecutor.execute {
        try {
            val file = writeBrushShareCacheFile(appCtx, fileName, bytes)
            RenderCacheManager.postMain {
                if (isDestroyed || isFinishing) return@postMain
                if (file != null) {
                    shareBrushCacheFile(file, mimeType, fileName)
                } else {
                    Toast.makeText(this, "Could not prepare brush file for sharing", Toast.LENGTH_SHORT).show()
                }
            }
    
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
        } catch (_: Throwable) {}
    }
}

internal fun MainActivity.createPickLayerImageLauncher() = registerForActivityResult(PickSingleRasterImageContract()) { uri ->
    val reselectId = reselectingImageLayerId
    reselectingImageLayerId = null
    if (uri != null) {
        if (reselectId != null) {
            RenderCacheManager.ioExecutor.execute {
                try {
                    val localPath = MediaImportHelper.copyUriToLocalCache(applicationContext, uri, "layer_img")
                    val dims = localPath?.let { MediaImportHelper.readBitmapDimensions(it) }
                    mainHandler.post {
                        if (isDestroyed || isFinishing) return@post
                        if (localPath == null || dims == null) {
                            Toast.makeText(this, "Please select a PNG/JPG raster image", Toast.LENGTH_SHORT).show()
                            return@post
                        }
                        val maxSide = 520f
                        val scale = min(
                            maxSide / dims.first.coerceAtLeast(1),
                            maxSide / dims.second.coerceAtLeast(1)
                        ).coerceAtMost(1f)
                        val w = (dims.first * scale).coerceAtLeast(120f)
                        val h = (dims.second * scale).coerceAtLeast(120f)
                        mutateProject(pushToHistory = true) { p ->
                            p.copy(layers = p.layers.map { l ->
                                if (l is ImageLayer && l.id == reselectId) {
                                    l.copy(
                                        uriString = localPath,
                                        width = w,
                                        height = h,
                                        cropOriginalUri = null,
                                        cropLeft = 0f,
                                        cropTop = 0f,
                                        cropRight = 1f,
                                        cropBottom = 1f,
                                        cropStraightenAngle = 0f,
                                        cropFlipH = false,
                                        cropFlipV = false
                                    )
                                } else l
                            })
                        }
                    }
            
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                } catch (_: Throwable) {}
            }
        } else {
            importMultipleLayerImages(listOf(uri))
        }
    }
}

internal fun MainActivity.createPickMultipleLayerImagesLauncher() =
    registerForActivityResult(PickMultipleRasterImagesContract()) { uris ->
        reselectingImageLayerId = null
        if (uris.isNotEmpty()) {
            importMultipleLayerImages(uris)
        }
    }

internal fun MainActivity.createImportSvgGalleryLauncher() =
    registerForActivityResult(PickSvgFromGalleryContract()) { uri ->
        if (uri != null) {
            handleImportedSvgUri(uri)
        }
    }

internal fun MainActivity.openUniversalDesignFilesPickerImpl() {
    openUniversalFilesLauncher.launch(arrayOf("*/*"))
}

internal fun MainActivity.createOpenUniversalFilesLauncher() =
    registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            openUniversalDesignUri(uri)
        }
    }

internal data class StreamedUriTempResult(
    val file: File,
    val headerBytes: ByteArray,
    val byteLength: Long,
    val displayName: String?,
    val mime: String
)

internal fun MainActivity.streamUriToTempFile(
    appCtx: Context,
    uri: Uri,
    defaultMaxBytes: Long = 64L * 1024L * 1024L
): StreamedUriTempResult {
    val displayName = queryUriDisplayName(appCtx, uri) ?: MediaImportHelper.resolveUriDisplayName(appCtx, uri)
    val lowerName = displayName?.lowercase(Locale.US).orEmpty()
    val mime = runCatching { appCtx.contentResolver.getType(uri) }.getOrNull()?.lowercase(Locale.US).orEmpty()
    val isPsdHint = lowerName.endsWith(".psd") || mime.contains("photoshop")
    val isTzHint = lowerName.endsWith(".tz") || lowerName.endsWith(".zip")
    val maxPsdBytes = 500L * 1024L * 1024L
    val maxTzBytes = 256L * 1024L * 1024L
    val knownSize = runCatching {
        appCtx.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0 && !c.isNull(idx)) c.getLong(idx) else -1L
            } else -1L
        } ?: -1L
    }.getOrDefault(-1L)
    val initialLimit = when {
        isPsdHint -> maxPsdBytes
        isTzHint -> maxTzBytes
        else -> maxPsdBytes
    }
    if (knownSize > initialLimit) {
        throw IllegalStateException("File too large (>${initialLimit / (1024L * 1024L)} MB)")
    }

    val tmpFile = File.createTempFile("tz_imp_", ".tmp", appCtx.cacheDir)
    var succeeded = false
    try {
        val headBuf = ByteArray(512)
        var headLen = 0
        var total = 0L
        var resolvedMax = when {
            isPsdHint -> maxPsdBytes
            isTzHint -> maxTzBytes
                else -> defaultMaxBytes.coerceAtLeast(16L * 1024L * 1024L)
        }
        var headerChecked = isPsdHint || isTzHint
        appCtx.contentResolver.openInputStream(uri)?.use { stream ->
            FileOutputStream(tmpFile).use { fos ->
                val chunk = ByteArray(65536)
                while (true) {
                    val read = stream.read(chunk)
                    if (read <= 0) break
                    if (headLen < headBuf.size) {
                        val copyLen = min(read, headBuf.size - headLen)
                        System.arraycopy(chunk, 0, headBuf, headLen, copyLen)
                        headLen += copyLen
                    }
                    total += read
                    if (!headerChecked && headLen >= 16) {
                        headerChecked = true
                        val headSlice = headBuf.copyOf(headLen)
                        when {
                            PsdCodec.isPsdMagicPrefix(headSlice) -> resolvedMax = maxPsdBytes
                            headLen >= 4 && headSlice[0] == 'P'.code.toByte() && headSlice[1] == 'K'.code.toByte() -> resolvedMax = maxTzBytes
                        }
                    }
                    if (total > resolvedMax) {
                        throw IllegalStateException("File too large (>${resolvedMax / (1024L * 1024L)} MB)")
                    }
                    fos.write(chunk, 0, read)
                }
            }
        } ?: throw IllegalStateException("Unable to read selected file")
        val finalHead = headBuf.copyOf(headLen)
        if (!headerChecked && finalHead.isNotEmpty()) {
            when {
                PsdCodec.isPsdMagicPrefix(finalHead) -> resolvedMax = maxPsdBytes
            }
            if (total > resolvedMax) {
                throw IllegalStateException("File too large (>${resolvedMax / (1024L * 1024L)} MB)")
            }
        }
        succeeded = true
        return StreamedUriTempResult(
            file = tmpFile,
            headerBytes = finalHead,
            byteLength = total,
            displayName = displayName,
            mime = mime
        )
    } finally {
        if (!succeeded) {
            tmpFile.delete()
        }
    }
}

internal fun MainActivity.openUniversalDesignUriImpl(uri: Uri) {
    val appCtx = applicationContext
    RenderCacheManager.ioExecutor.execute {
        try {
            val streamed = streamUriToTempFile(appCtx, uri, BrushPackCodec.MAX_INPUT_BYTES.toLong())
            try {
                val displayName = streamed.displayName
                val lowerName = displayName?.lowercase(Locale.US).orEmpty()
                val mime = streamed.mime
                val head = streamed.headerBytes
                val safeName = displayName?.takeIf { it.isNotBlank() } ?: "Opened Design"

                val isRasterMagic = (head.size >= 8 && head[0] == 0x89.toByte() && head[1] == 0x50.toByte() && head[2] == 0x4E.toByte() && head[3] == 0x47.toByte()) ||
                    (head.size >= 3 && head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() && head[2] == 0xFF.toByte()) ||
                    (head.size >= 6 && head[0] == 0x47.toByte() && head[1] == 0x49.toByte() && head[2] == 0x46.toByte() && head[3] == 0x38.toByte()) ||
                    (head.size >= 2 && head[0] == 0x42.toByte() && head[1] == 0x4D.toByte()) ||
                    (head.size >= 12 && head[0] == 0x52.toByte() && head[1] == 0x49.toByte() && head[2] == 0x46.toByte() && head[3] == 0x46.toByte() && head[8] == 0x57.toByte() && head[9] == 0x45.toByte())
                val isRasterExt = lowerName.endsWith(".png") || lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg") ||
                    lowerName.endsWith(".webp") || lowerName.endsWith(".bmp") || lowerName.endsWith(".gif") ||
                    lowerName.endsWith(".heic") || lowerName.endsWith(".heif") ||
                    (mime.startsWith("image/") && !mime.contains("svg") && !mime.contains("photoshop"))

                if (isRasterMagic || isRasterExt) {
                    RenderCacheManager.postMain {
                        if (isDestroyed || isFinishing) return@postMain
                        importMultipleLayerImages(listOf(uri))
                    }
                    return@execute
                }

                if (PsdCodec.isPsdFileHeader(streamed.file) || lowerName.endsWith(".psd")) {
                    val imported = PsdCodec.importPsdFileToProject(appCtx, streamed.file, safeName)
                        ?: throw IllegalStateException("Could not open PSD file")
                    RenderCacheManager.postMain {
                        if (isDestroyed || isFinishing) return@postMain
                        openProjectInNewTab(
                            nextProject = imported,
                            selectedId = imported.layers.lastOrNull()?.id,
                            replaceIfBlankInitial = false
                        )
                        Toast.makeText(this, "Opened PSD: ${imported.name} (${imported.layers.size} layers)", Toast.LENGTH_SHORT).show()
                    }
                    return@execute
                }

                if (streamed.byteLength > 160L * 1024L * 1024L) {
                    throw IllegalStateException("File too large to load into memory")
                }
                val bytes = streamed.file.readBytes()

                val isBrushExt = lowerName.endsWith(".abr") || lowerName.endsWith(".brushpack") ||
                    lowerName.endsWith(".brushset") || lowerName.endsWith(".gbr") || lowerName.endsWith(".tpl")
                if (isBrushExt || BrushPackCodec.isLikelyAbr(bytes)) {
                    val parsedBrushes = BrushPackCodec.parseAnyBrushFile(displayName ?: "brushes.abr", bytes, BrushPackRepository)
                    if (parsedBrushes.brushes.isNotEmpty()) {
                        BrushPackRepository.addImportedBrushes(appCtx, parsedBrushes.brushes, BrushPackRepository.DuplicateStrategy.KEEP_BOTH)
                        RenderCacheManager.postMain {
                            if (isDestroyed || isFinishing) return@postMain
                            Toast.makeText(
                                this,
                                "Imported ${parsedBrushes.brushes.size} brush(es) from ${displayName ?: "file"}",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        return@execute
                    }
                }

                when {
                    AppStorageManager.isZipBytes(bytes) || lowerName.endsWith(".tz") || lowerName.endsWith(".json") ||
                        String(bytes, 0, min(bytes.size, 64), Charsets.UTF_8).trimStart().startsWith("{") -> {
                        val opened = AppStorageManager.readProjectStateFromBytes(appCtx, bytes, extractAssetsToLocalDir = true)
                        RenderCacheManager.postMain {
                            if (isDestroyed || isFinishing) return@postMain
                            if (isBottomStripInitialized) {
                                bottomStripController.invalidateThemesCache()
                            }
                            openProjectInNewTab(
                                nextProject = opened,
                                selectedId = opened.layers.lastOrNull()?.id,
                                replaceIfBlankInitial = false
                            )
                            Toast.makeText(this, "Opened project: ${opened.name}", Toast.LENGTH_SHORT).show()
                        }
                    }
                    else -> {
                        val raw = String(bytes, Charsets.UTF_8)
                        val svgProjName = safeName.substringBeforeLast('.').ifBlank { "SVG Design" }
                        val svgW = 1080
                        val svgH = 1080
                        val parsed = SvgVectorCodec.parseSvgToResult(raw, svgW * 0.5f, svgH * 0.5f, 860f)
                        if (parsed.layers.isEmpty()) {
                            throw IllegalStateException("Unsupported or empty file format")
                        }
                        val svgAb = com.tzerone.tzphotoedit.model.ArtboardState(
                            id = "ab_main",
                            name = svgProjName,
                            width = svgW,
                            height = svgH,
                            background = com.tzerone.tzphotoedit.model.BackgroundState(type = com.tzerone.tzphotoedit.model.BackgroundType.TRANSPARENT)
                        )
                        val svgProject = ProjectState(
                            id = "prj_svg_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
                            name = svgProjName,
                            width = svgW,
                            height = svgH,
                            background = svgAb.background,
                            effects = com.tzerone.tzphotoedit.model.EffectsState(vignetteEnabled = false),
                            layers = parsed.layers,
                            layerGroups = parsed.groups,
                            artboards = listOf(svgAb),
                            activeArtboardId = svgAb.id
                        )
                        RenderCacheManager.postMain {
                            if (isDestroyed || isFinishing) return@postMain
                            openProjectInNewTab(
                                nextProject = svgProject,
                                selectedId = svgProject.layers.lastOrNull()?.id,
                                replaceIfBlankInitial = false
                            )
                            Toast.makeText(this, "Opened SVG: ${svgProject.name} (${svgProject.layers.size} layers)", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            } finally {
                streamed.file.delete()
            }
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
            RenderCacheManager.postMain {
                if (!isDestroyed && !isFinishing) {
                    Toast.makeText(this, "File is too large for device memory", Toast.LENGTH_SHORT).show()
                }
            }
        } catch (t: Throwable) {
            RenderCacheManager.postMain {
                if (!isDestroyed && !isFinishing) {
                    Toast.makeText(
                        this,
                        t.message?.takeIf { it.isNotBlank() } ?: "Could not open selected file",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }
}

internal fun MainActivity.createImportSvgFilesLauncher() =
    registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            handleImportedSvgUri(uri)
        }
    }

private data class ImportedDesignPayload(
    val svgRes: SvgVectorCodec.ParsedSvgResult?,
    val designLayers: List<CanvasLayer>,
    val designGroups: List<LayerGroup>,
    val isVectorDesign: Boolean
)

internal fun MainActivity.handleImportedSvgUriImpl(uri: Uri) {
    val ab = project.activeArtboard()
    val cx = ab.x + ab.width / 2f
    val cy = ab.y + ab.height / 2f
    val maxDim = (min(ab.width, ab.height) * 0.45f).coerceIn(140f, 520f)
    val appCtx = applicationContext
    RenderCacheManager.ioExecutor.execute {
        try {
            val result = runCatching {
                val streamed = streamUriToTempFile(appCtx, uri, 16L * 1024L * 1024L)
                try {
                    val displayName = streamed.displayName
                    val lowerName = displayName?.lowercase(Locale.US).orEmpty()
                    val safeDisplayName = displayName?.takeIf { it.isNotBlank() } ?: "imported"
                    val offsetX = ab.x
                    val offsetY = ab.y
                    when {
                        PsdCodec.isPsdFileHeader(streamed.file) || lowerName.endsWith(".psd") -> {
                            val importedProj = PsdCodec.importPsdFileToProject(appCtx, streamed.file, safeDisplayName)
                                ?: throw IllegalStateException("No layers found in PSD file")
                            if (importedProj.layers.isEmpty()) throw IllegalStateException("No layers found in PSD file")
                            val shifted = importedProj.layers.map { l -> l.copyBase(x = l.x + offsetX, y = l.y + offsetY) }
                            ImportedDesignPayload(null, shifted, importedProj.layerGroups, false)
                        }
                        else -> {
                            if (streamed.byteLength > 16L * 1024L * 1024L) {
                                throw IllegalStateException("File too large (>16 MB)")
                            }
                            val raw = streamed.file.readText(Charsets.UTF_8)
                            val parsed = SvgVectorCodec.parseSvgToResult(raw, cx, cy, maxDim)
                            if (parsed.layers.isEmpty()) throw IllegalStateException("Selected file is not a valid SVG/PSD file")
                            ImportedDesignPayload(parsed, emptyList(), emptyList(), true)
                        }
                    }
                } finally {
                    streamed.file.delete()
                }
            }
            mainHandler.post {
                if (isDestroyed || isFinishing) return@post
                result.onSuccess { payload ->
                    if (payload.svgRes != null) {
                        applyImportedSvgResult(payload.svgRes)
                    } else if (payload.designLayers.isNotEmpty()) {
                        optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
                        mutateProject(pushToHistory = true) { p ->
                            p.copy(
                                layers = p.layers + payload.designLayers,
                                layerGroups = p.layerGroups + payload.designGroups
                            )
                        }
                        binding.canvasStage.activeEnteredGroupId = null
                        val settings = AppSettingsStore.get(this)
                        val allImages = payload.designLayers.all { it is ImageLayer }
                        val targetTab = when {
                            payload.isVectorDesign && isTabVisibleInFooter(StudioTab.SHAPES, settings) -> StudioTab.SHAPES
                            allImages && isTabVisibleInFooter(StudioTab.IMAGE, settings) -> StudioTab.IMAGE
                            else -> null
                        }
                        if (targetTab != null) {
                            activeTab = targetTab
                            lastNonEffectsTab = targetTab
                        }
                        if (payload.designLayers.size == 1) {
                            selectedLayerIds = emptySet()
                            if (isLayersDrawerInitialized) {
                                layersDrawerController.setExternalSelection(emptySet())
                            }
                            selectLayer(payload.designLayers.first().id)
                            Toast.makeText(this, "Imported editable layer", Toast.LENGTH_SHORT).show()
                        } else {
                            val ids = payload.designLayers.mapTo(LinkedHashSet()) { it.id }
                            selectedLayerId = if (payload.isVectorDesign) {
                                payload.designLayers.lastOrNull { it is ShapeLayer || it is BezierLayer || it is ArrowLayer }?.id
                                    ?: payload.designLayers.lastOrNull()?.id
                            } else {
                                payload.designLayers.lastOrNull()?.id
                            }
                            setMultiSelection(ids, updateDrawer = true)
                            Toast.makeText(this, "Imported ${payload.designLayers.size} editable layers", Toast.LENGTH_SHORT).show()
                        }
                    }
                }.onFailure { err ->
                    Toast.makeText(
                        this,
                        err.message?.takeIf { it.isNotBlank() } ?: "Selected file is not a valid SVG/PSD file",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
    
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
        } catch (_: Throwable) {}
    }
}

internal fun MainActivity.importSvgMarkupToCanvasImpl(rawSvg: String, errorMsg: String = "Invalid or empty SVG markup") {
    val ab = project.activeArtboard()
    val cx = ab.x + ab.width / 2f
    val cy = ab.y + ab.height / 2f
    val maxDim = (min(ab.width, ab.height) * 0.45f).coerceIn(140f, 520f)
    RenderCacheManager.ioExecutor.execute {
        try {
            val parsed = runCatching {
                SvgVectorCodec.parseSvgToResult(rawSvg, cx, cy, maxDim)
            }.getOrDefault(SvgVectorCodec.ParsedSvgResult(emptyList()))
            mainHandler.post {
                if (isDestroyed || isFinishing) return@post
                if (parsed.layers.isEmpty()) {
                    Toast.makeText(this, errorMsg, Toast.LENGTH_SHORT).show()
                    return@post
                }
                applyImportedSvgResult(parsed)
            }
    
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
        } catch (_: Throwable) {}
    }
}

internal fun MainActivity.applyImportedSvgResultImpl(parsed: SvgVectorCodec.ParsedSvgResult) {
    val layers = parsed.layers
    if (layers.isEmpty()) return
    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
    mutateProject(pushToHistory = true) { p ->
        p.copy(
            layers = p.layers + layers,
            layerGroups = p.layerGroups + parsed.groups
        )
    }
    binding.canvasStage.activeEnteredGroupId = null
    if (isTabVisibleInFooter(StudioTab.SHAPES, AppSettingsStore.get(this))) {
        activeTab = StudioTab.SHAPES
        lastNonEffectsTab = StudioTab.SHAPES
    }
    if (layers.size == 1) {
        selectedLayerIds = emptySet()
        if (isLayersDrawerInitialized) {
            layersDrawerController.setExternalSelection(emptySet())
        }
        selectLayer(layers.first().id)
        Toast.makeText(this, "Imported editable SVG shape", Toast.LENGTH_SHORT).show()
    } else {
        val ids = layers.mapTo(LinkedHashSet()) { it.id }
        setMultiSelection(ids, updateDrawer = true)
        Toast.makeText(this, "Imported ${layers.size} editable SVG shapes", Toast.LENGTH_SHORT).show()
    }
}

internal fun MainActivity.openPasteSvgDialogImpl() {
    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
    SvgInputDialogs.showPasteSvgDialog(this) { code ->
        importSvgMarkupToCanvas(code, "Invalid or empty SVG markup")
    }
}

internal fun MainActivity.openLayoutPresetsDialogImpl() {
    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
    val currentFrames = project.effectiveArtboards().map { ab ->
        MultiSelectAndArtboardMath.FrameSpec(ab.name, ab.width, ab.height)
    }
    LayoutPresetDialog.show(
        context = this,
        currentArtboards = currentFrames,
        onAddFrames = { specs ->
            if (specs.isEmpty()) return@show
            mutateProject(pushToHistory = true) { p ->
                var next = p
                for (spec in specs) {
                    next = next.addingArtboard(spec.width, spec.height, name = spec.name)
                }
                next
            }
            binding.canvasStage.fitToScreen()
            if (optionExpandController.isOpen() && optionExpandController.activeToolId == "bg_select_artboard") {
                optionExpandController.refreshActiveTool()
            }
            val msg = if (specs.size > 1) {
                "Added ${specs.size} layout frames"
            } else {
                "Added frame: ${specs.first().name}"
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        },
        onResizeCurrentArtboard = { spec ->
            val ab = project.activeArtboard()
            mutateProject(pushToHistory = true) { p ->
                p.resizingArtboard(ab.id, spec.width, spec.height).withActiveArtboardUpdated { cur ->
                    cur.copy(name = spec.name)
                }
            }
            binding.canvasStage.fitToScreen()
            if (optionExpandController.isOpen() && optionExpandController.activeToolId == "bg_select_artboard") {
                optionExpandController.refreshActiveTool()
            }
            Toast.makeText(this, "Resized artboard to ${spec.width}×${spec.height}", Toast.LENGTH_SHORT).show()
        }
    )
}

internal fun MainActivity.importMultipleLayerImagesImpl(uris: List<Uri>) {
    if (uris.isEmpty()) return
    val total = uris.size
    val activeAb = project.activeArtboard()
    val canvasW = activeAb.width.toFloat()
    val canvasH = activeAb.height.toFloat()
    val abX = activeAb.x
    val abY = activeAb.y
    if (total > 3) {
        Toast.makeText(this, "Importing $total images...", Toast.LENGTH_SHORT).show()
    }
    val appCtx = applicationContext
    RenderCacheManager.ioExecutor.execute {
        try {
            val newLayers = ArrayList<ImageLayer>(total)
            for ((idx, uri) in uris.withIndex()) {
                val localPath = MediaImportHelper.copyUriToLocalCache(appCtx, uri, "layer_img") ?: continue
                val dims = MediaImportHelper.readBitmapDimensions(localPath)
                val maxSide = 520f
                val scale = min(
                    maxSide / dims.first.coerceAtLeast(1),
                    maxSide / dims.second.coerceAtLeast(1)
                ).coerceAtMost(1f)
                val w = (dims.first * scale).coerceAtLeast(120f)
                val h = (dims.second * scale).coerceAtLeast(120f)

                val posX: Float
                val posY: Float
                if (total == 1) {
                    posX = abX + canvasW / 2f
                    posY = abY + canvasH / 2f
                } else {
                    val col = (idx % 5) - 2
                    val row = ((idx / 5) % 5) - 2
                    posX = abX + (canvasW / 2f + col * 28f).coerceIn(w / 4f, (canvasW - w / 4f).coerceAtLeast(w / 4f))
                    posY = abY + (canvasH / 2f + row * 28f).coerceIn(h / 4f, (canvasH - h / 4f).coerceAtLeast(h / 4f))
                }

                val displayName = MediaImportHelper.resolveUriDisplayName(appCtx, uri)
                    ?: if (total == 1) "Image" else "Image ${idx + 1}"

                newLayers.add(
                    ImageLayer(
                        id = "img_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
                        name = displayName,
                        x = posX,
                        y = posY,
                        width = w,
                        height = h,
                        uriString = localPath
                    )
                )
            }

            mainHandler.post {
                if (isDestroyed || isFinishing) return@post
                if (newLayers.isEmpty()) {
                    Toast.makeText(this, "Failed to load selected images", Toast.LENGTH_SHORT).show()
                    return@post
                }
                if (isOptionExpandInitialized &&
                    optionExpandController.isOpen() &&
                    !optionExpandController.isCommittingTool
                ) {
                    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
                }
                mutateProject(pushToHistory = true) { p ->
                    p.copy(layers = p.layers + newLayers)
                }
                selectLayer(newLayers.last().id)
                if (newLayers.size > 1) {
                    Toast.makeText(this, "Added ${newLayers.size} images", Toast.LENGTH_SHORT).show()
                }
            }
    
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
        } catch (_: Throwable) {}
    }
}

internal fun MainActivity.createPickCustomStickersLauncher() =
    registerForActivityResult(PickMultipleRasterImagesContract()) { uris ->
        val refresh = pendingStickerRefresh
        pendingStickerRefresh = null
        if (uris.isNotEmpty()) {
            val appCtx = applicationContext
            RenderCacheManager.ioExecutor.execute {
                try {
                    val imported = runCatching {
                        StickerRepository.importStickerUris(appCtx, uris)
                    }.getOrDefault(emptyList())
                    mainHandler.post {
                        if (isDestroyed || isFinishing) return@post
                        if (imported.isNotEmpty()) {
                            Toast.makeText(
                                this@createPickCustomStickersLauncher,
                                if (imported.size == 1) "Sticker added" else "${imported.size} stickers added",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        refresh?.invoke()
                    }
            
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                } catch (_: Throwable) {}
            }
        } else {
            refresh?.invoke()
        }
    }

internal fun MainActivity.createPickBgImageLauncher() = registerForActivityResult(PickSingleRasterImageContract()) { uri ->
    if (uri != null) {
        RenderCacheManager.ioExecutor.execute {
            try {
                val localPath = MediaImportHelper.copyUriToLocalCache(applicationContext, uri, "bg_img")
                val dims = localPath?.let { MediaImportHelper.readBitmapDimensions(it) }
                mainHandler.post {
                    if (isDestroyed || isFinishing) return@post
                    if (localPath != null && dims != null) {
                        applyBackgroundImageToArtboardWithDims(localPath, dims)
                    } else {
                        Toast.makeText(this, "Please select a PNG/JPG raster image", Toast.LENGTH_SHORT).show()
                    }
                }
        
            } catch (_: OutOfMemoryError) {
                com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
            } catch (_: Throwable) {}
        }
    }
}

internal fun MainActivity.createPickBgPresetImageLauncher() =
    registerForActivityResult(PickMultipleRasterImagesContract()) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        val appCtx = applicationContext
        RenderCacheManager.ioExecutor.execute {
            try {
                val imported = ArrayList<Triple<String, String, String>>(uris.size)
                for (uri in uris) {
                    if (MediaImportHelper.isSvgUri(appCtx, uri)) continue
                    val seq = MediaImportHelper.nextSequenceId()
                    val savedPath = MediaImportHelper.copyUriToLocalDir(appCtx, uri, "bg_presets", "preset")

                    if (savedPath != null) {
                        val presetId = "bg_img_${System.currentTimeMillis()}_${seq}"
                        val presetName = MediaImportHelper.resolveUriDisplayName(appCtx, uri) ?: "Custom Image"
                        imported.add(Triple(presetId, presetName, savedPath))
                    }
                }

                mainHandler.post {
                    if (isDestroyed || isFinishing) return@post
                    var lastSavedPath: String? = null
                    for ((presetId, presetName, savedPath) in imported) {
                        lastSavedPath = savedPath
                        JsonPresetCodec.saveBgPreset(
                            this,
                            SavedBackgroundPreset(
                                id = presetId,
                                name = presetName,
                                type = BackgroundType.IMAGE,
                                imageUri = savedPath,
                                isCustom = true
                            )
                        )
                    }

                    if (lastSavedPath != null) {
                        if (optionExpandController.isOpen() && optionExpandController.activeToolId == "bg_presets") {
                            applyProjectLive(
                                project.withActiveArtboardUpdated { ab ->
                                    ab.copy(
                                        background = ab.background.copy(
                                            type = BackgroundType.IMAGE,
                                            imageUri = lastSavedPath,
                                            cropOriginalUri = null,
                                            cropLeft = 0f,
                                            cropTop = 0f,
                                            cropRight = 1f,
                                            cropBottom = 1f,
                                            cropStraightenAngle = 0f,
                                            cropFlipH = false,
                                            cropFlipV = false,
                                            cropImageRotation = 0
                                        )
                                    )
                                }
                            )
                            optionExpandController.refreshActiveTool()
                        } else {
                            mutateProject(pushToHistory = true) { p ->
                                p.withActiveArtboardUpdated { ab ->
                                    ab.copy(
                                        background = ab.background.copy(
                                            type = BackgroundType.IMAGE,
                                            imageUri = lastSavedPath,
                                            cropOriginalUri = null,
                                            cropLeft = 0f,
                                            cropTop = 0f,
                                            cropRight = 1f,
                                            cropBottom = 1f,
                                            cropStraightenAngle = 0f,
                                            cropFlipH = false,
                                            cropFlipV = false,
                                            cropImageRotation = 0
                                        )
                                    )
                                }
                            }
                        }
                        val msg = if (imported.size > 1) "${imported.size} background presets added" else "Background preset added"
                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "Failed to load image", Toast.LENGTH_SHORT).show()
                    }
                }
        
            } catch (_: OutOfMemoryError) {
                com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
            } catch (_: Throwable) {}
        }
    }

internal fun MainActivity.applyPickedQuoteImpl(quote: String) {
    val hasBengali = quote.any { it in '\u0980'..'\u09FF' }
    val defaultSystemFonts = setOf("Sans Regular", "Sans Bold", "Serif Regular", "Serif Bold")
    val selText = getSelectedLayer() as? TextLayer
    if (selText != null) {
        mutateProject(pushToHistory = true) { p ->
            p.copy(layers = p.layers.map { l ->
                if (l is TextLayer && l.id == selText.id) {
                    val nextFont = if (hasBengali && l.fontName in defaultSystemFonts) {
                        if (l.bold) "fonts/Bangla/NotoSansBengali-Bold.ttf" else "fonts/Bangla/NotoSansBengali-Regular.ttf"
                    } else l.fontName
                    val updated = l.copy(text = quote, fontName = nextFont)
                    PixelLabRenderer.remeasureTextLayer(updated, l, this)
                } else l
            })
        }
    } else {
        val ab = project.activeArtboard()
        val tl = TextLayer(
            id = "txt_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
            name = quote.take(18),
            x = ab.x + ab.width / 2f,
            y = ab.y + ab.height / 2f,
            text = quote,
            fontSize = 68f,
            fontName = if (hasBengali) "fonts/Bangla/NotoSansBengali-Regular.ttf" else "Sans Regular"
        )
        val (nw, nh) = PixelLabRenderer.measureTextBounds(tl, this)
        addLayer(tl.copy(width = nw, height = nh))
    }
}

internal fun MainActivity.createQuotesLauncher() = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
    if (res.resultCode == Activity.RESULT_OK) {
        val quote = res.data?.getStringExtra(QuotesActivity.EXTRA_QUOTE) ?: return@registerForActivityResult
        applyPickedQuote(quote)
    }
}

internal fun MainActivity.createPickTextureLauncher() = registerForActivityResult(PickSingleRasterImageContract()) { uri ->
    if (uri != null) {
        val targetIds = if (selectedLayerIds.size >= 2) LinkedHashSet(selectedLayerIds) else setOfNotNull(selectedLayerId)
        if (targetIds.isEmpty()) return@registerForActivityResult
        RenderCacheManager.ioExecutor.execute {
            try {
                val localPath = MediaImportHelper.copyUriToLocalCache(applicationContext, uri, "tex_img") ?: return@execute
                mainHandler.post {
                    if (isDestroyed || isFinishing) return@post
                    mutateProject(pushToHistory = true) { p ->
                        val gMap = p.groupMap()
                        p.copy(layers = p.layers.map { l ->
                            if (l.id in targetIds && !p.isLayerEffectivelyLocked(l, gMap)) {
                                when (l) {
                                    is TextLayer -> l.copy(textureUri = localPath)
                                    is ShapeLayer -> l.copy(textureUri = localPath)
                                    else -> l
                                }
                            } else l
                        })
                    }
                }
        
            } catch (_: OutOfMemoryError) {
                com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
            } catch (_: Throwable) {}
        }
    }
}

internal fun MainActivity.createPickPaletteAnalyzeLauncher() = registerForActivityResult(PickSingleRasterImageContract()) { uri ->
    val cb = pendingPaletteImageCallback
    pendingPaletteImageCallback = null
    if (uri != null && cb != null) {
        RenderCacheManager.ioExecutor.execute {
            try {
                val localPath = MediaImportHelper.copyUriToLocalCache(applicationContext, uri, "palette_src")
                mainHandler.post {
                    if (isDestroyed || isFinishing) return@post
                    if (localPath != null) {
                        cb(localPath)
                    } else {
                        Toast.makeText(this, "Please select a PNG/JPG raster image", Toast.LENGTH_SHORT).show()
                    }
                }
        
            } catch (_: OutOfMemoryError) {
                com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
            } catch (_: Throwable) {}
        }
    }
}

