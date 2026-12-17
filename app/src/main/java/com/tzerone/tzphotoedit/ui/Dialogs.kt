package com.tzerone.tzphotoedit.ui

import android.content.Context
import android.graphics.Bitmap
import com.tzerone.tzphotoedit.model.AdvanceSizeSettings
import com.tzerone.tzphotoedit.model.AppStorageManager
import com.tzerone.tzphotoedit.model.AssetTextStyle
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.SavedTextStyle
import com.tzerone.tzphotoedit.ui.dialogs.ArtboardDialogs
import com.tzerone.tzphotoedit.ui.dialogs.DialogUiHelpers
import com.tzerone.tzphotoedit.ui.dialogs.ExportAndSizeDialogs
import com.tzerone.tzphotoedit.ui.dialogs.ProjectsManagerDialogs
import com.tzerone.tzphotoedit.ui.dialogs.StylesBrowserDialog
import com.tzerone.tzphotoedit.ui.dialogs.ShapeTemplateBrowserDialog
import com.tzerone.tzphotoedit.model.SavedShapeTemplate
import java.io.File

object Dialogs {

    fun showColorPickerDialog(
        context: Context,
        initialColor: Int,
        project: ProjectState? = null,
        allowImportExport: Boolean = false,
        initialEnabled: Boolean = true,
        onDisable: (() -> Unit)? = null,
        onLiveChange: ((Int) -> Unit)? = null,
        onCancel: (() -> Unit)? = null,
        onConfirm: (Int) -> Unit
    ) = ColorAndGradientDialogs.showColorPickerDialog(
        context = context,
        initialColor = initialColor,
        project = project,
        allowImportExport = allowImportExport,
        initialEnabled = initialEnabled,
        onDisable = onDisable,
        onLiveChange = onLiveChange,
        onCancel = onCancel,
        onConfirm = onConfirm
    )

    fun showTextEditorDialog(
        context: Context,
        initialText: String,
        onConfirm: (String) -> Unit
    ) = DialogUiHelpers.showTextEditorDialog(context, initialText, onConfirm)

    fun showFontPickerDialog(
        context: Context,
        currentFont: String,
        sampleText: String,
        onSelect: (String) -> Unit
    ) = DialogUiHelpers.showFontPickerDialog(context, currentFont, sampleText, onSelect)

    fun showGradientMakerDialog(
        context: Context,
        initial: GradientFill,
        project: ProjectState? = null,
        allowImportExport: Boolean = false,
        onLiveChange: ((GradientFill) -> Unit)? = null,
        onCancel: (() -> Unit)? = null,
        onConfirm: (GradientFill) -> Unit
    ) = ColorAndGradientDialogs.showGradientMakerDialog(
        context = context,
        initial = initial,
        project = project,
        allowImportExport = allowImportExport,
        onLiveChange = onLiveChange,
        onCancel = onCancel,
        onConfirm = onConfirm
    )

    fun showImageSizeDialog(
        context: Context,
        currentW: Int,
        currentH: Int,
        onConfirm: (Int, Int) -> Unit
    ) = ExportAndSizeDialogs.showImageSizeDialog(context, currentW, currentH, onConfirm)

    fun showAddArtboardDialog(
        context: Context,
        fitWidth: Int,
        fitHeight: Int,
        onConfirm: (Int, Int) -> Unit
    ) = ArtboardDialogs.showAddArtboardDialog(context, fitWidth, fitHeight, onConfirm)

    fun showExportDialog(
        context: Context,
        project: ProjectState,
        initialExportScope: Int = 0,
        onAdvanceSettingsUpdated: ((AdvanceSizeSettings) -> Unit)? = null
    ) = ExportAndSizeDialogs.showExportDialog(context, project, initialExportScope, onAdvanceSettingsUpdated)

    fun showSaveAsFileDialog(
        context: Context,
        project: ProjectState
    ) = ExportAndSizeDialogs.showSaveAsFileDialog(context, project)

    fun loadProjectThumbnail(context: Context, projectFile: File): Bitmap? =
        ProjectsManagerDialogs.loadProjectThumbnail(context, projectFile)

    fun showSaveProjectDialog(context: Context, project: ProjectState, onSaved: (String) -> Unit) =
        ExportAndSizeDialogs.showSaveProjectDialog(context, project, onSaved)

    fun showProjectsDialog(
        context: Context,
        onRequestImportProject: ((onImported: (ProjectState) -> Unit) -> Unit)? = null,
        onDisplayedProjectsChanged: (() -> Unit)? = null,
        onLoadProject: (ProjectState) -> Unit
    ) = ProjectsManagerDialogs.showProjectsDialog(
        context = context,
        onRequestImportProject = onRequestImportProject,
        onDisplayedProjectsChanged = onDisplayedProjectsChanged,
        onLoadProject = onLoadProject
    )

    fun showAutoSaveHistoryDialog(
        context: Context,
        onRestoreProject: (ProjectState) -> Unit,
        onSwitchToProjects: (() -> Unit)? = null
    ) = ProjectsManagerDialogs.showAutoSaveHistoryDialog(context, onRestoreProject, onSwitchToProjects)

    fun showExportJsonConfirmDialog(
        context: Context,
        title: String,
        defaultFileNameBase: String,
        folderType: AppStorageManager.JsonFolderType,
        jsonContent: String,
        isNested: Boolean = false,
        fixedHeight: Int? = null,
        onExported: ((File?) -> Unit)? = null
    ) = ExportAndSizeDialogs.showExportJsonConfirmDialog(
        context = context,
        title = title,
        defaultFileNameBase = defaultFileNameBase,
        folderType = folderType,
        jsonContent = jsonContent,
        isNested = isNested,
        fixedHeight = fixedHeight,
        onExported = onExported
    )

    fun showExportColorsSelectionDialog(
        context: Context,
        activeColor: Int?,
        isNested: Boolean = false,
        fixedHeight: Int? = null,
        onExported: ((List<File>) -> Unit)? = null
    ) = ExportAndSizeDialogs.showExportColorsSelectionDialog(
        context = context,
        activeColor = activeColor,
        isNested = isNested,
        fixedHeight = fixedHeight,
        onExported = onExported
    )

    fun showExportGradientsSelectionDialog(
        context: Context,
        activeGradient: GradientFill?,
        isNested: Boolean = false,
        fixedHeight: Int? = null,
        onExported: ((List<File>) -> Unit)? = null
    ) = ExportAndSizeDialogs.showExportGradientsSelectionDialog(
        context = context,
        activeGradient = activeGradient,
        isNested = isNested,
        fixedHeight = fixedHeight,
        onExported = onExported
    )

    fun showExportTextStylesSelectionDialog(
        context: Context,
        styles: List<SavedTextStyle>,
        preselectedIds: Set<String> = emptySet(),
        isNested: Boolean = true,
        fixedHeight: Int? = null,
        onExported: ((List<File>) -> Unit)? = null
    ) = ExportAndSizeDialogs.showExportTextStylesSelectionDialog(
        context = context,
        styles = styles,
        preselectedIds = preselectedIds,
        isNested = isNested,
        fixedHeight = fixedHeight,
        onExported = onExported
    )

    fun showImportJsonSourceDialog(
        context: Context,
        title: String,
        folderType: AppStorageManager.JsonFolderType,
        isNested: Boolean = false,
        fixedHeight: Int? = null,
        onJsonLoaded: (String) -> Unit
    ) = ExportAndSizeDialogs.showImportJsonSourceDialog(
        context = context,
        title = title,
        folderType = folderType,
        isNested = isNested,
        fixedHeight = fixedHeight,
        onJsonLoaded = onJsonLoaded
    )

    fun showConfirmDialog(
        context: Context,
        title: String,
        message: String,
        isNested: Boolean = false,
        confirmLabel: String = "OK",
        cancelLabel: String = "CANCEL",
        destructive: Boolean = false,
        onConfirm: () -> Unit
    ) = DialogUiHelpers.showConfirmDialog(
        context = context,
        title = title,
        message = message,
        isNested = isNested,
        confirmLabel = confirmLabel,
        cancelLabel = cancelLabel,
        destructive = destructive,
        onConfirm = onConfirm
    )

    fun showStylesDialog(
        context: Context,
        project: ProjectState,
        onApplySavedStyle: (SavedTextStyle) -> Unit,
        onApplyAssetStyle: (AssetTextStyle) -> Unit,
        onRequestImportStyles: (fixedDialogHeight: Int, onImported: (List<SavedTextStyle>) -> Unit) -> Unit,
        onRequestExportStyles: (allMyStyles: List<SavedTextStyle>, preselectedIds: Set<String>, fixedDialogHeight: Int) -> Unit
    ) = StylesBrowserDialog.showStylesDialog(
        context, project, onApplySavedStyle, onApplyAssetStyle, onRequestImportStyles, onRequestExportStyles
    )

    fun showExportShapeTemplatesSelectionDialog(
        context: Context,
        templates: List<SavedShapeTemplate>,
        preselectedIds: Set<String> = emptySet(),
        isNested: Boolean = true,
        fixedHeight: Int? = null,
        onExported: ((List<File>) -> Unit)? = null
    ) = ExportAndSizeDialogs.showExportShapeTemplatesSelectionDialog(
        context = context,
        templates = templates,
        preselectedIds = preselectedIds,
        isNested = isNested,
        fixedHeight = fixedHeight,
        onExported = onExported
    )

    fun showShapeTemplatesDialog(
        context: Context,
        project: ProjectState,
        onApplyTemplate: (SavedShapeTemplate) -> Unit,
        onRequestImportTemplates: (fixedDialogHeight: Int, onImported: (List<SavedShapeTemplate>) -> Unit) -> Unit,
        onRequestExportTemplates: (allMyTemplates: List<SavedShapeTemplate>, preselectedIds: Set<String>, fixedDialogHeight: Int) -> Unit
    ) = ShapeTemplateBrowserDialog.showShapeTemplatesDialog(
        context, project, onApplyTemplate, onRequestImportTemplates, onRequestExportTemplates
    )
}
