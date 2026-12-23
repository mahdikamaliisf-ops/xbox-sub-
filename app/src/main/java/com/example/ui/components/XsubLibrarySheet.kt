package com.example.ui.components

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.engine.XsubDocument
import com.example.engine.XsubDocumentSummary
import com.example.engine.XsubEngineUiState
import com.example.engine.XsubEntry
import com.example.engine.XsubFormatCodec
import com.example.model.ZoneGroup
import com.example.ui.theme.AlertRed
import com.example.ui.theme.LocalXboxThemeColors
import com.example.ui.theme.SubtitleYellow
import kotlinx.coroutines.launch

/**
 * Fullscreen M3 dialog for managing the pure `.xsub` / `.tsv` offline bilingual library.
 * - Tab 0: Library (strict offline ON/OFF toggle, import `.xsub`/`.tsv`, create new game, export, edit header, delete)
 * - Tab 1: Dialogue Lines (search, live 10-rule smart matcher badge, add/edit/delete cues, atomic save)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun XsubLibraryDialog(
    engineState: XsubEngineUiState,
    documents: List<XsubDocumentSummary>,
    activeDocument: XsubDocument?,
    isXsubModeEnabled: Boolean,
    isImporting: Boolean,
    statusMessageFa: String,
    initialTab: Int = 0,
    onToggleXsubMode: (Boolean) -> Unit,
    onSelectGame: (String) -> Unit,
    onImportUri: (Uri) -> Unit,
    onCreateEmptyGame: suspend (gameName: String, author: String) -> Result<XsubDocument>,
    onSaveDocument: suspend (XsubDocument) -> Result<XsubDocument>,
    onDeleteGame: (String) -> Unit,
    onExportToUri: (gameId: String, targetUri: Uri, asTsv: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalXboxThemeColors.current
    val scope = rememberCoroutineScope()
    var selectedTab by remember(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 1)) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var headerEditDoc by remember { mutableStateOf<XsubDocument?>(null) }
    var deleteConfirmDoc by remember { mutableStateOf<XsubDocumentSummary?>(null) }
    var pendingExport by remember { mutableStateOf<Pair<String, Boolean>?>(null) } // gameId to asTsv

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onImportUri(uri)
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/tab-separated-values")
    ) { uri ->
        val req = pendingExport
        pendingExport = null
        if (uri != null && req != null) {
            onExportToUri(req.first, uri, req.second)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Surface(
                color = palette.background,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth(0.96f)
                    .fillMaxHeight(0.92f)
                    .testTag("xsub_library_dialog")
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Header
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(palette.card)
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Subtitles,
                                contentDescription = null,
                                tint = palette.accent,
                                modifier = Modifier.size(22.dp)
                            )
                            Column {
                                Text(
                                    text = "کتابخانه آفلاین XSUB",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.textPrimary
                                )
                                Text(
                                    text = if (isXsubModeEnabled) {
                                        "حالت آفلاین روشن • مترجم کاملاً خاموش"
                                    } else {
                                        "فقط فایل‌های متنی .xsub و .tsv"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isXsubModeEnabled) palette.accent else palette.textSecondary
                                )
                            }
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("xsub_dialog_close_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "بستن",
                                tint = palette.textSecondary
                            )
                        }
                    }

                    // Strict Offline Switch Bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                if (isXsubModeEnabled) palette.accent.copy(alpha = 0.14f)
                                else palette.card.copy(alpha = 0.7f)
                            )
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "حالت آفلاین XSUB (مترجم خاموش)",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = if (isXsubModeEnabled) palette.accent else palette.textPrimary
                            )
                            Text(
                                text = "وقتی روشن است فقط دیالوگ‌های موجود در فایل نمایش داده می‌شوند و متن ناشناخته نشان داده نمی‌شود.",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary
                            )
                        }
                        Switch(
                            checked = isXsubModeEnabled,
                            onCheckedChange = onToggleXsubMode,
                            modifier = Modifier.testTag("xsub_dialog_strict_switch")
                        )
                    }

                    // Tabs
                    TabRow(
                        selectedTabIndex = selectedTab,
                        containerColor = palette.card,
                        contentColor = palette.accent
                    ) {
                        Tab(
                            selected = selectedTab == 0,
                            onClick = { selectedTab = 0 },
                            text = { Text("فایل‌های XSUB (${documents.size})", fontWeight = FontWeight.Bold) },
                            modifier = Modifier.testTag("xsub_tab_library")
                        )
                        Tab(
                            selected = selectedTab == 1,
                            onClick = { selectedTab = 1 },
                            text = {
                                Text(
                                    "خطوط دیالوگ (${activeDocument?.entries?.size ?: 0})",
                                    fontWeight = FontWeight.Bold
                                )
                            },
                            modifier = Modifier.testTag("xsub_tab_cues")
                        )
                    }

                    if (statusMessageFa.isNotBlank()) {
                        Surface(
                            color = palette.accent.copy(alpha = 0.12f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = statusMessageFa,
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.accent,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                            )
                        }
                    }

                    // Content
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        if (selectedTab == 0) {
                            XsubLibraryTab(
                                engineState = engineState,
                                documents = documents,
                                activeDocument = activeDocument,
                                isXsubModeEnabled = isXsubModeEnabled,
                                isImporting = isImporting,
                                onImportClick = { importLauncher.launch(arrayOf("*/*")) },
                                onCreateClick = { showCreateDialog = true },
                                onSelectGame = { gameId ->
                                    onSelectGame(gameId)
                                },
                                onEditLines = { gameId ->
                                    onSelectGame(gameId)
                                    selectedTab = 1
                                },
                                onEditHeader = { summary ->
                                    if (activeDocument?.header?.gameId == summary.gameId) {
                                        headerEditDoc = activeDocument
                                    } else {
                                        onSelectGame(summary.gameId)
                                    }
                                },
                                onExport = { summary, asTsv ->
                                    val ext = if (asTsv) "tsv" else "xsub"
                                    pendingExport = summary.gameId to asTsv
                                    exportLauncher.launch("${summary.gameId}.$ext")
                                },
                                onDelete = { summary -> deleteConfirmDoc = summary }
                            )
                        } else {
                            XsubDialogueEditorTab(
                                engineState = engineState,
                                activeDocument = activeDocument,
                                onSaveDocument = onSaveDocument,
                                onSwitchToLibrary = { selectedTab = 0 }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        var nameDraft by remember { mutableStateOf("") }
        var authorDraft by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("ساخت فایل XSUB جدید", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "یک فایل متنی دوزبانه خالی با هدر #XSUB v1 ساخته می‌شود تا دیالوگ‌های بازی را وارد کنید.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = nameDraft,
                        onValueChange = { nameDraft = it },
                        label = { Text("نام بازی (مثلاً GTA V)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("xsub_create_name_input")
                    )
                    OutlinedTextField(
                        value = authorDraft,
                        onValueChange = { authorDraft = it },
                        label = { Text("نام مترجم / سازنده (اختیاری)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val clean = nameDraft.trim()
                        if (clean.isNotEmpty()) {
                            scope.launch {
                                val res = onCreateEmptyGame(clean, authorDraft.trim())
                                if (res.isSuccess) {
                                    showCreateDialog = false
                                    selectedTab = 1
                                }
                            }
                        }
                    },
                    enabled = nameDraft.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.Black),
                    modifier = Modifier.testTag("xsub_create_confirm_btn")
                ) {
                    Text("ساخت و باز کردن", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text("لغو") }
            }
        )
    }

    headerEditDoc?.let { doc ->
        var nameDraft by remember(doc) { mutableStateOf(doc.header.gameName) }
        var versionDraft by remember(doc) { mutableStateOf(doc.header.version) }
        var authorDraft by remember(doc) { mutableStateOf(doc.header.author) }
        AlertDialog(
            onDismissRequest = { headerEditDoc = null },
            title = { Text("ویرایش مشخصات فایل XSUB", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = nameDraft,
                        onValueChange = { nameDraft = it },
                        label = { Text("نام بازی") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = versionDraft,
                        onValueChange = { versionDraft = it },
                        label = { Text("نسخه") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = authorDraft,
                        onValueChange = { authorDraft = it },
                        label = { Text("نویسنده / مترجم") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        scope.launch {
                            val updated = doc.copy(
                                header = doc.header.copy(
                                    gameName = nameDraft.trim().ifBlank { doc.header.gameName },
                                    version = versionDraft.trim().ifBlank { "1.0" },
                                    author = authorDraft.trim()
                                )
                            )
                            onSaveDocument(updated)
                            headerEditDoc = null
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.Black)
                ) {
                    Text("ذخیره مشخصات", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { headerEditDoc = null }) { Text("لغو") }
            }
        )
    }

    deleteConfirmDoc?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteConfirmDoc = null },
            title = { Text("حذف فایل «${target.gameName}»؟", fontWeight = FontWeight.Bold) },
            text = {
                Text("فایل ${target.fileName} (${target.cueCount} خط) از حافظه برنامه حذف می‌شود.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteGame(target.gameId)
                        deleteConfirmDoc = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AlertRed, contentColor = Color.White),
                    modifier = Modifier.testTag("xsub_delete_confirm_btn")
                ) {
                    Text("حذف", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmDoc = null }) { Text("انصراف") }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun XsubLibraryTab(
    engineState: XsubEngineUiState,
    documents: List<XsubDocumentSummary>,
    activeDocument: XsubDocument?,
    isXsubModeEnabled: Boolean,
    isImporting: Boolean,
    onImportClick: () -> Unit,
    onCreateClick: () -> Unit,
    onSelectGame: (String) -> Unit,
    onEditLines: (String) -> Unit,
    onEditHeader: (XsubDocumentSummary) -> Unit,
    onExport: (XsubDocumentSummary, Boolean) -> Unit,
    onDelete: (XsubDocumentSummary) -> Unit
) {
    val palette = LocalXboxThemeColors.current

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = onImportClick,
                    enabled = !isImporting,
                    colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.Black),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1.25f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("xsub_import_file_btn")
                ) {
                    if (isImporting) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.Black)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("در حال وارد کردن...", fontWeight = FontWeight.Bold)
                    } else {
                        Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("وارد کردن XSUB / TSV", fontWeight = FontWeight.ExtraBold)
                    }
                }
                OutlinedButton(
                    onClick = onCreateClick,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(0.9f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("xsub_new_game_btn")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("بازی جدید", fontWeight = FontWeight.Bold)
                }
            }
        }

        if (engineState.isLoaded) {
            item {
                Surface(
                    color = palette.card,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, palette.secondary.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Filled.Speed, contentDescription = null, tint = palette.secondary, modifier = Modifier.size(16.dp))
                            Text(
                                text = "موتور هوشمند ۱۰ قانون فعال • ${engineState.activeGameName}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = palette.secondary
                            )
                        }
                        Text(
                            text = "${engineState.totalCues} خط • تطبیق‌شده: ${engineState.matchedCount}" +
                                (if (engineState.lastMatchedRuleNumber > 0)
                                    " • آخرین قانون: ${engineState.lastMatchedRuleNumber} (${engineState.lastMatchLatencyUs}µs)"
                                else ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary
                        )
                    }
                }
            }
        }

        if (documents.isEmpty()) {
            item {
                Surface(
                    color = palette.card,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Filled.Subtitles,
                            contentDescription = null,
                            tint = palette.textSecondary,
                            modifier = Modifier.size(38.dp)
                        )
                        Text(
                            text = "هنوز هیچ فایل XSUB وارد نشده است",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = palette.textPrimary
                        )
                        Text(
                            text = "یک فایل متنی .xsub یا .tsv دو ستونه (en و fa) وارد کنید تا بدون نیاز به مترجم، دیالوگ‌های فارسی بازی با سرعت میکروثانیه‌ای نمایش داده شوند.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary
                        )
                    }
                }
            }
        } else {
            itemsIndexed(documents, key = { _, item -> item.gameId }) { _, doc ->
                val isActive = activeDocument?.header?.gameId == doc.gameId
                Surface(
                    color = if (isActive && isXsubModeEnabled) palette.accent.copy(alpha = 0.14f) else palette.card,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(
                        width = if (isActive) 1.5.dp else 1.dp,
                        color = if (isActive && isXsubModeEnabled) palette.accent else palette.border
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelectGame(doc.gameId) }
                        .testTag("xsub_doc_card_${doc.gameId}")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (isActive && isXsubModeEnabled) {
                                        Icon(
                                            Icons.Filled.Check,
                                            contentDescription = null,
                                            tint = palette.accent,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    Text(
                                        text = doc.gameName,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isActive && isXsubModeEnabled) palette.accent else palette.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = "${doc.cueCount} خط • نسخه ${doc.version}" +
                                        (if (doc.author.isNotBlank()) " • ${doc.author}" else ""),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textSecondary
                                )
                                if (doc.sectionsSummaryFa.isNotBlank()) {
                                    Text(
                                        text = doc.sectionsSummaryFa,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.accent.copy(alpha = 0.9f)
                                    )
                                }
                                if (doc.detectedSchemaSummaryFa.isNotBlank()) {
                                    Text(
                                        text = "ستون‌ها: ${doc.detectedSchemaSummaryFa}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = doc.fileName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.secondary
                                )
                            }
                            if (!isActive || !isXsubModeEnabled) {
                                Button(
                                    onClick = { onSelectGame(doc.gameId) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = palette.accent,
                                        contentColor = Color.Black
                                    ),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                ) {
                                    Text("فعال‌سازی", fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedButton(
                                onClick = { onEditLines(doc.gameId) },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) {
                                Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("خطوط")
                            }
                            if (isActive) {
                                OutlinedButton(
                                    onClick = { onEditHeader(doc) },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                ) {
                                    Text("مشخصات")
                                }
                            }
                            OutlinedButton(
                                onClick = { onExport(doc, false) },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) {
                                Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("خروجی .xsub")
                            }
                            OutlinedButton(
                                onClick = { onExport(doc, true) },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text("خروجی .tsv")
                            }
                            IconButton(
                                onClick = { onDelete(doc) },
                                modifier = Modifier.testTag("xsub_delete_btn_${doc.gameId}")
                            ) {
                                Icon(
                                    Icons.Filled.Delete,
                                    contentDescription = "حذف ${doc.gameName}",
                                    tint = AlertRed
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun XsubDialogueEditorTab(
    engineState: XsubEngineUiState,
    activeDocument: XsubDocument?,
    onSaveDocument: suspend (XsubDocument) -> Result<XsubDocument>,
    onSwitchToLibrary: () -> Unit
) {
    val palette = LocalXboxThemeColors.current
    val scope = rememberCoroutineScope()

    if (activeDocument == null) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.fillMaxSize().padding(24.dp)
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    "ابتدا یک فایل XSUB را از تب کتابخانه انتخاب یا وارد کنید.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textSecondary
                )
                Button(
                    onClick = onSwitchToLibrary,
                    colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.Black),
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("رفتن به کتابخانه XSUB", fontWeight = FontWeight.Bold)
                }
            }
        }
        return
    }

    var searchQuery by remember { mutableStateOf("") }
    var isSaving by remember { mutableStateOf(false) }
    var editingIndex by remember { mutableStateOf<Int?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }
    val draftEntries = remember(activeDocument.header.gameId, activeDocument.header.updated) {
        mutableStateListOf<XsubEntry>().apply { addAll(activeDocument.entries) }
    }
    var hasUnsavedChanges by remember(activeDocument.header.gameId, activeDocument.header.updated) {
        mutableStateOf(false)
    }

    val filtered = remember(draftEntries.size, searchQuery, hasUnsavedChanges) {
        val q = searchQuery.trim().lowercase()
        draftEntries.mapIndexedNotNull { idx, entry ->
            if (q.isEmpty() ||
                entry.en.lowercase().contains(q) ||
                entry.fa.lowercase().contains(q) ||
                entry.speaker.lowercase().contains(q) ||
                entry.sourceFile.lowercase().contains(q) ||
                entry.entryId.lowercase().contains(q)
            ) {
                idx to entry
            } else null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Active Game + Smart Rule Telemetry
        if (engineState.lastMatchedRuleNumber > 0) {
            Surface(
                color = palette.secondary.copy(alpha = 0.14f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "آخرین تطبیق هوشمند: قانون ${engineState.lastMatchedRuleNumber} (${engineState.lastMatchedRuleTitleFa}) • ${engineState.lastMatchLatencyUs}µs",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.secondary,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }

        // Search Bar
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            placeholder = { Text("جستجو در متن انگلیسی، فارسی یا گوینده...") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("xsub_cue_search_input")
        )

        // Action Bar
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedButton(
                onClick = { showAddDialog = true },
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("xsub_add_cue_btn")
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("افزودن خط", fontWeight = FontWeight.Bold)
            }
            Button(
                onClick = {
                    if (isSaving) return@Button
                    isSaving = true
                    scope.launch {
                        val updated = activeDocument.copy(entries = draftEntries.toList())
                        val res = onSaveDocument(updated)
                        if (res.isSuccess) hasUnsavedChanges = false
                        isSaving = false
                    }
                },
                enabled = !isSaving && hasUnsavedChanges,
                colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.Black),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("xsub_save_cues_btn")
            ) {
                if (isSaving) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.Black)
                } else {
                    Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(if (hasUnsavedChanges) "ذخیره تغییرات" else "ذخیره شده", fontWeight = FontWeight.Bold)
                }
            }
        }

        // List of Dialogue Cues
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            itemsIndexed(filtered, key = { _, pair -> "${pair.first}_${pair.second.en.hashCode()}" }) { _, (origIdx, entry) ->
                Surface(
                    color = palette.card,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { editingIndex = origIdx }
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = entry.zone.titleFa,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.Black,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(Color(entry.zone.defaultColorHex))
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                                if (entry.speaker.isNotBlank()) {
                                    Text(
                                        text = entry.speaker,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.secondary,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                if (entry.startMs >= 0L) {
                                    Text(
                                        text = com.example.engine.XsubSmartSchemaDetector.formatTimeMs(entry.startMs),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.accent
                                    )
                                }
                                if (entry.sourceFile.isNotBlank()) {
                                    Text(
                                        text = entry.sourceFile,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (entry.entryId.isNotBlank()) {
                                    Text(
                                        text = "#${entry.entryId}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.textSecondary
                                    )
                                }
                            }
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                Text(
                                    text = entry.en,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = entry.fa,
                                style = MaterialTheme.typography.bodyMedium,
                                color = SubtitleYellow,
                                fontWeight = FontWeight.Medium,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = {
                                if (origIdx in draftEntries.indices) {
                                    draftEntries.removeAt(origIdx)
                                    hasUnsavedChanges = true
                                }
                            }
                        ) {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = "حذف خط",
                                tint = AlertRed.copy(alpha = 0.85f)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        XsubEntryEditorDialog(
            title = "افزودن خط جدید",
            initial = XsubEntry(en = "", fa = "", zone = ZoneGroup.SUBTITLE),
            onSave = { newEntry ->
                draftEntries.add(0, newEntry)
                hasUnsavedChanges = true
                showAddDialog = false
            },
            onDismiss = { showAddDialog = false }
        )
    }

    editingIndex?.let { idx ->
        if (idx in draftEntries.indices) {
            XsubEntryEditorDialog(
                title = "ویرایش خط دیالوگ",
                initial = draftEntries[idx],
                onSave = { updated ->
                    draftEntries[idx] = updated
                    hasUnsavedChanges = true
                    editingIndex = null
                },
                onDismiss = { editingIndex = null }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun XsubEntryEditorDialog(
    title: String,
    initial: XsubEntry,
    onSave: (XsubEntry) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalXboxThemeColors.current
    var enDraft by remember(initial) { mutableStateOf(initial.en) }
    var faDraft by remember(initial) { mutableStateOf(initial.fa) }
    var speakerDraft by remember(initial) { mutableStateOf(initial.speaker) }
    var noteDraft by remember(initial) { mutableStateOf(initial.note) }
    var zoneDraft by remember(initial) { mutableStateOf(initial.zone) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    OutlinedTextField(
                        value = enDraft,
                        onValueChange = { enDraft = it },
                        label = { Text("English (OCR)") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth().testTag("xsub_entry_en_input")
                    )
                }
                OutlinedTextField(
                    value = faDraft,
                    onValueChange = { faDraft = it },
                    label = { Text("معادل فارسی") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth().testTag("xsub_entry_fa_input")
                )
                Text("بخش صفحه:", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ZoneGroup.entries.forEach { grp ->
                        FilterChip(
                            selected = zoneDraft == grp,
                            onClick = { zoneDraft = grp },
                            label = { Text(grp.titleFa) }
                        )
                    }
                }
                OutlinedTextField(
                    value = speakerDraft,
                    onValueChange = { speakerDraft = it },
                    label = { Text("گوینده (اختیاری)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = noteDraft,
                    onValueChange = { noteDraft = it },
                    label = { Text("یادداشت (اختیاری)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cleanEn = enDraft.trim()
                    val cleanFa = faDraft.trim()
                    if (cleanEn.isNotEmpty() && cleanFa.isNotEmpty()) {
                        onSave(
                            initial.copy(
                                en = cleanEn,
                                fa = cleanFa,
                                zone = zoneDraft,
                                speaker = speakerDraft.trim(),
                                note = noteDraft.trim()
                            )
                        )
                    }
                },
                enabled = enDraft.isNotBlank() && faDraft.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.Black),
                modifier = Modifier.testTag("xsub_entry_save_btn")
            ) {
                Text("تأیید", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("لغو") }
        }
    )
}
