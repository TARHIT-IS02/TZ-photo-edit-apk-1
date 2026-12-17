package com.tzerone.tzphotoedit.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.GridGuideMath
import com.tzerone.tzphotoedit.model.AppSettingsData
import com.tzerone.tzphotoedit.model.AppSettingsStore
import com.tzerone.tzphotoedit.model.AppStorageManager
import com.tzerone.tzphotoedit.model.GridState
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.SettingsBackupCodec
import com.tzerone.tzphotoedit.model.ToolArea
import com.tzerone.tzphotoedit.model.ToolsModifierStore
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal fun buildBackupResetSettingsTab(ui: SettingsTabUiContext, onSyncControlsFromState: () -> Unit): ScrollView {
    val context = ui.context
    val callbacks = ui.callbacks
    val dp = ui.dp
    val makeSectionLabel = ui.makeSectionLabel
    val makeSectionCard = ui.makeSectionCard
    val makeActionButton = ui.makeActionButton
    val wrapInScrollPage = ui.wrapInScrollPage
        // =========================================================================
        // TAB 5: BACKUP & RESET
        // =========================================================================
        val pageBackup = wrapInScrollPage { root ->
            root.addView(makeSectionLabel("SETTINGS BACKUP (JSON)"))
            val btnExport = makeActionButton("Export Settings JSON", false, 8) {
                val payload = SettingsBackupCodec.exportFromApp(context, callbacks.getProject().grid)
                Dialogs.showExportJsonConfirmDialog(
                    context = context,
                    title = "Export Settings JSON",
                    defaultFileNameBase = "tz_settings_backup",
                    folderType = AppStorageManager.JsonFolderType.SETTINGS_BACKUPS,
                    jsonContent = payload,
                    isNested = true
                )
            }
            val btnImport = makeActionButton("Import Settings JSON", false, 14) {
                Dialogs.showImportJsonSourceDialog(
                    context = context,
                    title = "Import Settings JSON",
                    folderType = AppStorageManager.JsonFolderType.SETTINGS_BACKUPS,
                    isNested = true
                ) { rawJson ->
                    val parsed = SettingsBackupCodec.parseAndValidateBackupJson(rawJson)
                    parsed.onSuccess { backup ->
                        ThemeManager.setThemeMode(context, backup.themeMode)
                        AppSettingsStore.replace(context, backup.appSettings)
                        ToolsModifierStore.importJson(context, ToolsModifierStore.encodeToJson(backup.toolsModifier))
                        callbacks.onUpdateGrid(backup.grid, true)
                        callbacks.onApplyTheme()
                        callbacks.onSettingsChanged(backup.appSettings)
                        callbacks.onToolsModifierChanged()
                        onSyncControlsFromState()
                        Toast.makeText(context, "Settings imported successfully", Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(
                            context,
                            err.message ?: "Invalid settings backup file",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
            root.addView(btnExport)
            root.addView(btnImport)

            root.addView(makeSectionLabel("RESET TO DEFAULTS"))
            val btnResetAll = makeActionButton("Reset All Settings", true, 0) {
                // Wired below with dialog theme refresh
            }
            btnResetAll.tag = "reset_all_settings"
            root.addView(btnResetAll)
        }

    return pageBackup
}
