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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material3.Switch
import com.example.engine.GameLibraryCatalog
import com.example.engine.GameSubtitlePackSummary
import com.example.engine.PackRawFileEntry
import com.example.engine.RemoteGamePackCatalogItem
import com.example.engine.SubtitleScriptCue
import com.example.engine.SubtitleScriptUiState
import com.example.model.GameZoneProfile
import com.example.model.PackTranslationPolicy
import com.example.model.ZoneGroup
import com.example.ui.theme.AlertRed
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalXboxThemeColors
import com.example.ui.theme.SubtitleYellow
import kotlinx.coroutines.launch

/**
 * Full-featured in-player & settings modal for browsing/editing raw files inside a game's
 * subtitle pack folder, editing/adding/deleting individual EN↔FA subtitle cues live,
 * switching installed game packs, and toggling the 3-way PackTranslationPolicy.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SubtitlePackFileEditorDialog(
    scriptState: SubtitleScriptUiState,
    installedPacks: List<GameSubtitlePackSummary>,
    activeCues: List<SubtitleScriptCue>,
    activeProfile: GameZoneProfile?,
    isImportingPack: Boolean,
    onListRawFiles: (packId: String) -> List<PackRawFileEntry>,
    onReadRawFile: (packId: String, relativePath: String) -> String,
    onSaveRawFile: suspend (packId: String, relativePath: String, content: String) -> Result<*>,
    onDeleteRawFile: suspend (packId: String, relativePath: String) -> Result<*>,
    onSaveEditedCues: suspend (packId: String, updatedCues: List<SubtitleScriptCue>) -> Result<*>,
    onImportUri: (Uri) -> Unit,
    onActivatePack: (packId: String) -> Unit,
    onDeletePack: (packId: String) -> Unit,
    onSelectPolicy: (profileId: String, policy: PackTranslationPolicy) -> Unit,
    onRestoreDefaultGtaV: () -> Unit,
    initialTab: Int = 0,
    autoLearnEnabled: Boolean = true,
    onToggleAutoLearn: (Boolean) -> Unit = {},
    remoteCatalogUrl: String = "",
    remoteCatalogItems: List<RemoteGamePackCatalogItem> = emptyList(),
    isStoreBusy: Boolean = false,
    storeStatusMessageFa: String = "",
    onInstallBuiltInGame: (packId: String) -> Unit = {},
    onInstallAllBuiltInGames: () -> Unit = {},
    onFetchRemoteCatalog: (String) -> Unit = {},
    onDownloadRemotePack: (url: String, preferredName: String) -> Unit = { _, _ -> },
    onDismiss: () -> Unit
) {
    val palette = LocalXboxThemeColors.current
    val scope = rememberCoroutineScope()

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onImportUri(uri)
    }

    var selectedTab by remember(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 3)) } // 0=Files, 1=Cues, 2=Packs, 3=Store
    var rawFiles by remember { mutableStateOf<List<PackRawFileEntry>>(emptyList()) }
    var editingRawPath by remember { mutableStateOf<String?>(null) }
    var rawFileDraft by remember { mutableStateOf("") }
    var feedbackMsg by remember { mutableStateOf("") }
    var isSaving by remember { mutableStateOf(false) }

    var catalogUrlDraft by remember(remoteCatalogUrl) { mutableStateOf(remoteCatalogUrl) }
    var directPackUrlDraft by remember { mutableStateOf("") }
    var directPackNameDraft by remember { mutableStateOf("") }

    var showNewFileDialog by remember { mutableStateOf(false) }
    var newFileSection by remember { mutableStateOf(ZoneGroup.SUBTITLE) }
    var newFileNameDraft by remember { mutableStateOf("custom_lines.txt") }

    var cueSearchQuery by remember { mutableStateOf("") }
    var cueSectionFilter by remember { mutableStateOf<ZoneGroup?>(null) }
    var editingCueIndex by remember { mutableStateOf<Int?>(null) } // null=closed, -1=new cue, >=0=existing
    var cueSrcDraft by remember { mutableStateOf("") }
    var cueFaDraft by remember { mutableStateOf("") }
    var cueGroupDraft by remember { mutableStateOf(ZoneGroup.SUBTITLE) }

    val activePackId = scriptState.activePackId
    LaunchedEffect(activePackId, scriptState.totalFiles, scriptState.totalCues) {
        rawFiles = if (activePackId.isNotBlank()) onListRawFiles(activePackId) else emptyList()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Surface(
                color = Color(0xF50B111E),
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.5.dp, palette.accent.copy(alpha = 0.65f)),
                modifier = Modifier
                    .fillMaxWidth(0.95f)
                    .fillMaxHeight(0.92f)
                    .testTag("subtitle_pack_file_editor_dialog")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Header bar
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (scriptState.isLoaded) {
                                    "📦 ویرایش فایل‌ها و مخزن: ${scriptState.activeGameName.ifBlank { scriptState.fileName }}"
                                } else {
                                    "📦 مدیریت فایل‌ها و مخزن زیرنویس"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = palette.accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val smartRuleTag = if (scriptState.lastMatchedRuleNumber > 0) {
                                " • قانون #${scriptState.lastMatchedRuleNumber} (${scriptState.lastMatchLatencyUs}µs)"
                            } else {
                                " • ۱۰ قانون هوشمند فعال"
                            }
                            Text(
                                text = if (scriptState.isLoaded) {
                                    "${scriptState.totalCues} خط در ${rawFiles.size.coerceAtLeast(scriptState.totalFiles)} فایل$smartRuleTag"
                                } else {
                                    "یک مخزن بازی را انتخاب یا فایل ZIP/RAR/OXT/SRT وارد کنید (۱۰ قانون هوشمند آماده)"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedButton(
                                onClick = { filePicker.launch(arrayOf("*/*")) },
                                enabled = !isImportingPack,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.defaultMinSize(minHeight = 40.dp)
                            ) {
                                if (isImportingPack) {
                                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                }
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("وارد کردن ZIP/RAR", style = MaterialTheme.typography.labelMedium)
                            }
                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier
                                    .size(40.dp)
                                    .testTag("close_pack_file_editor_btn")
                            ) {
                                Icon(Icons.Filled.Close, contentDescription = "بستن ویرایشگر", tint = Color.White)
                            }
                        }
                    }

                    // Tab Bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val tabs = listOf(
                            0 to "فایل‌های پوشه (${rawFiles.size})",
                            1 to "ویرایش خطوط (${activeCues.size})",
                            2 to "مخزن‌ها (${installedPacks.size})",
                            3 to "فروشگاه ۸ بازی"
                        )
                        tabs.forEach { (idx, title) ->
                            val selected = selectedTab == idx
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    selectedTab = idx
                                    editingRawPath = null
                                },
                                label = {
                                    Text(
                                        text = title,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    )
                                },
                                modifier = Modifier.testTag("pack_editor_tab_$idx")
                            )
                        }
                    }

                    if (feedbackMsg.isNotBlank()) {
                        Text(
                            text = feedbackMsg,
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.accent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(palette.accent.copy(alpha = 0.14f))
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }

                    HorizontalDivider(color = palette.border)

                    // Main Content Body
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        when (selectedTab) {
                            // TAB 0: RAW FOLDER FILES EDITOR
                            0 -> {
                                val currentFile = editingRawPath
                                if (currentFile != null) {
                                    Column(
                                        modifier = Modifier.fillMaxSize(),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                IconButton(
                                                    onClick = { editingRawPath = null },
                                                    modifier = Modifier.size(36.dp)
                                                ) {
                                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "بازگشت", tint = Color.White)
                                                }
                                                Text(
                                                    text = currentFile,
                                                    fontFamily = JetBrainsMonoFontFamily,
                                                    fontSize = 13.sp,
                                                    color = SubtitleYellow,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            Button(
                                                onClick = {
                                                    if (!isSaving && activePackId.isNotBlank()) {
                                                        isSaving = true
                                                        scope.launch {
                                                            val res = onSaveRawFile(activePackId, currentFile, rawFileDraft)
                                                            isSaving = false
                                                            res.fold(
                                                                onSuccess = {
                                                                    rawFiles = onListRawFiles(activePackId)
                                                                    feedbackMsg = "فایل «$currentFile» ذخیره و مخزن بازسازی شد ✓"
                                                                },
                                                                onFailure = { err ->
                                                                    feedbackMsg = err.message ?: "خطا در ذخیره فایل"
                                                                }
                                                            )
                                                        }
                                                    }
                                                },
                                                enabled = !isSaving,
                                                colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.Black),
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.testTag("save_raw_pack_file_btn")
                                            ) {
                                                Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(if (isSaving) "در حال ذخیره..." else "ذخیره و بازسازی", fontWeight = FontWeight.Bold)
                                            }
                                        }

                                        OutlinedTextField(
                                            value = rawFileDraft,
                                            onValueChange = { rawFileDraft = it },
                                            textStyle = MaterialTheme.typography.bodySmall.copy(
                                                fontFamily = JetBrainsMonoFontFamily,
                                                lineHeight = 19.sp,
                                                color = Color.White
                                            ),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .weight(1f)
                                                .testTag("raw_pack_file_editor_input")
                                        )
                                    }
                                } else {
                                    Column(
                                        modifier = Modifier.fillMaxSize(),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "فایل‌های موجود در پوشه بازی:",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = palette.textPrimary
                                            )
                                            if (activePackId.isNotBlank()) {
                                                OutlinedButton(
                                                    onClick = { showNewFileDialog = true },
                                                    shape = RoundedCornerShape(10.dp),
                                                    modifier = Modifier.testTag("create_new_pack_file_btn")
                                                ) {
                                                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Text("ساخت فایل جدید")
                                                }
                                            }
                                        }

                                        if (rawFiles.isEmpty()) {
                                            Box(
                                                modifier = Modifier.fillMaxSize(),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Column(
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Text(
                                                        text = "فایلی در پوشه فعلی وجود ندارد.",
                                                        color = palette.textSecondary
                                                    )
                                                    Button(
                                                        onClick = onRestoreDefaultGtaV,
                                                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.Black)
                                                    ) {
                                                        Text("بارگذاری مخزن پیش‌فرض GTA V", fontWeight = FontWeight.Bold)
                                                    }
                                                }
                                            }
                                        } else {
                                            LazyColumn(
                                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                                modifier = Modifier.fillMaxSize()
                                            ) {
                                                items(rawFiles, key = { it.relativePath }) { entry ->
                                                    val sectionColor = Color(entry.sectionHint.defaultColorHex)
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .clip(RoundedCornerShape(12.dp))
                                                            .background(Color(0xFF141E30))
                                                            .border(1.dp, sectionColor.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                                                            .clickable {
                                                                rawFileDraft = onReadRawFile(activePackId, entry.relativePath)
                                                                editingRawPath = entry.relativePath
                                                            }
                                                            .padding(horizontal = 12.dp, vertical = 10.dp)
                                                            .testTag("raw_file_row_${entry.relativePath}"),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.SpaceBetween
                                                    ) {
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                            modifier = Modifier.weight(1f)
                                                        ) {
                                                            Icon(
                                                                Icons.Filled.Description,
                                                                contentDescription = null,
                                                                tint = sectionColor,
                                                                modifier = Modifier.size(20.dp)
                                                            )
                                                            Column {
                                                                Text(
                                                                    text = entry.relativePath,
                                                                    fontFamily = JetBrainsMonoFontFamily,
                                                                    fontSize = 13.sp,
                                                                    fontWeight = FontWeight.SemiBold,
                                                                    color = Color.White,
                                                                    maxLines = 1,
                                                                    overflow = TextOverflow.Ellipsis
                                                                )
                                                                Text(
                                                                    text = "بخش: ${entry.sectionHint.titleFa} • ${(entry.sizeBytes / 1024f).let { if (it < 1f) "${entry.sizeBytes} بایت" else String.format("%.1f KB", it) }}",
                                                                    style = MaterialTheme.typography.labelSmall,
                                                                    color = palette.textSecondary
                                                                )
                                                            }
                                                        }
                                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                                            IconButton(
                                                                onClick = {
                                                                    rawFileDraft = onReadRawFile(activePackId, entry.relativePath)
                                                                    editingRawPath = entry.relativePath
                                                                },
                                                                modifier = Modifier.size(36.dp)
                                                            ) {
                                                                Icon(Icons.Filled.Edit, contentDescription = "ویرایش فایل", tint = palette.accent, modifier = Modifier.size(18.dp))
                                                            }
                                                            if (rawFiles.size > 1) {
                                                                IconButton(
                                                                    onClick = {
                                                                        scope.launch {
                                                                            onDeleteRawFile(activePackId, entry.relativePath).onSuccess {
                                                                                rawFiles = onListRawFiles(activePackId)
                                                                                feedbackMsg = "فایل «${entry.relativePath}» حذف شد."
                                                                            }
                                                                        }
                                                                    },
                                                                    modifier = Modifier.size(36.dp)
                                                                ) {
                                                                    Icon(Icons.Filled.Delete, contentDescription = "حذف فایل", tint = AlertRed, modifier = Modifier.size(18.dp))
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // TAB 1: LIVE CUE EDITOR (SEARCH / EDIT / ADD / DELETE)
                            1 -> {
                                val filteredCues = remember(activeCues, cueSearchQuery, cueSectionFilter) {
                                    val q = cueSearchQuery.trim().lowercase()
                                    activeCues.filter { cue ->
                                        val matchSec = cueSectionFilter == null || cue.groupHint == cueSectionFilter
                                        val matchText = q.isEmpty() ||
                                            cue.sourceText.lowercase().contains(q) ||
                                            cue.translatedText.lowercase().contains(q)
                                        matchSec && matchText
                                    }
                                }

                                Column(
                                    modifier = Modifier.fillMaxSize(),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        OutlinedTextField(
                                            value = cueSearchQuery,
                                            onValueChange = { cueSearchQuery = it },
                                            placeholder = { Text("جستجو در دیالوگ‌ها (انگلیسی یا فارسی)...") },
                                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                                            singleLine = true,
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("pack_cue_search_input")
                                        )
                                        Button(
                                            onClick = {
                                                editingCueIndex = -1
                                                cueSrcDraft = ""
                                                cueFaDraft = ""
                                                cueGroupDraft = cueSectionFilter ?: ZoneGroup.SUBTITLE
                                            },
                                            enabled = activePackId.isNotBlank(),
                                            colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.Black),
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("add_new_cue_btn")
                                        ) {
                                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("خط جدید", fontWeight = FontWeight.Bold)
                                        }
                                    }

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        FilterChip(
                                            selected = cueSectionFilter == null,
                                            onClick = { cueSectionFilter = null },
                                            label = { Text("همه (${activeCues.size})") }
                                        )
                                        ZoneGroup.entries.forEach { g ->
                                            val count = activeCues.count { it.groupHint == g }
                                            FilterChip(
                                                selected = cueSectionFilter == g,
                                                onClick = { cueSectionFilter = if (cueSectionFilter == g) null else g },
                                                label = { Text("${g.titleFa} ($count)") }
                                            )
                                        }
                                    }

                                    LazyColumn(
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.fillMaxSize()
                                    ) {
                                        items(filteredCues.take(250), key = { "${it.index}_${it.sourceText.hashCode()}" }) { cue ->
                                            val secColor = Color(cue.groupHint.defaultColorHex)
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(Color(0xFF141E30))
                                                    .border(1.dp, secColor.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                                                    .clickable {
                                                        editingCueIndex = cue.index
                                                        cueSrcDraft = cue.sourceText
                                                        cueFaDraft = cue.translatedText
                                                        cueGroupDraft = cue.groupHint
                                                    }
                                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Column(
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .padding(end = 8.dp),
                                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                                ) {
                                                    if (cue.sourceText.isNotBlank()) {
                                                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                                            Text(
                                                                text = cue.sourceText,
                                                                style = MaterialTheme.typography.labelMedium,
                                                                color = Color(0xFFCBD5E1),
                                                                maxLines = 2,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                        }
                                                    }
                                                    Text(
                                                        text = cue.translatedText.ifBlank { "(بدون ترجمه فارسی)" },
                                                        style = MaterialTheme.typography.bodySmall,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = SubtitleYellow,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = "#${cue.index + 1} • ${cue.groupHint.titleFa}",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = secColor
                                                    )
                                                }
                                                Row {
                                                    IconButton(
                                                        onClick = {
                                                            editingCueIndex = cue.index
                                                            cueSrcDraft = cue.sourceText
                                                            cueFaDraft = cue.translatedText
                                                            cueGroupDraft = cue.groupHint
                                                        },
                                                        modifier = Modifier.size(34.dp)
                                                    ) {
                                                        Icon(Icons.Filled.Edit, contentDescription = "ویرایش خط", tint = palette.accent, modifier = Modifier.size(16.dp))
                                                    }
                                                    IconButton(
                                                        onClick = {
                                                            if (activePackId.isNotBlank()) {
                                                                val next = activeCues.filterNot { it.index == cue.index }
                                                                scope.launch {
                                                                    onSaveEditedCues(activePackId, next).onSuccess {
                                                                        feedbackMsg = "خط #${cue.index + 1} حذف شد."
                                                                    }
                                                                }
                                                            }
                                                        },
                                                        modifier = Modifier.size(34.dp)
                                                    ) {
                                                        Icon(Icons.Filled.Delete, contentDescription = "حذف خط", tint = AlertRed, modifier = Modifier.size(16.dp))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // TAB 2: INSTALLED PACK FOLDERS & POLICY
                            2 -> {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    if (activeProfile != null && activeProfile.hasLinkedPack) {
                                        Text(
                                            text = "نحوه ترجمه پروفایل «${activeProfile.name}»:",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = palette.textPrimary
                                        )
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            PackTranslationPolicy.entries.forEach { policy ->
                                                val sel = activeProfile.packTranslationPolicy == policy
                                                FilterChip(
                                                    selected = sel,
                                                    onClick = { onSelectPolicy(activeProfile.id, policy) },
                                                    label = { Text(policy.shortTitleFa, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal) },
                                                    leadingIcon = if (sel) {
                                                        { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(14.dp)) }
                                                    } else null
                                                )
                                            }
                                        }
                                        Text(
                                            text = activeProfile.packTranslationPolicy.subtitleFa,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = palette.textSecondary
                                        )
                                        HorizontalDivider(color = palette.border)
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "پوشه‌های مخزن نصب‌شده (${installedPacks.size}):",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = palette.textPrimary
                                        )
                                        OutlinedButton(
                                            onClick = {
                                                onRestoreDefaultGtaV()
                                                feedbackMsg = "مخزن پیش‌فرض فارسی GTA V بازیابی و فعال شد ✓"
                                            },
                                            shape = RoundedCornerShape(10.dp)
                                        ) {
                                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("بازیابی GTA V پیش‌فرض")
                                        }
                                    }

                                    installedPacks.forEach { pack ->
                                        val isActive = scriptState.isLoaded && scriptState.activePackId == pack.packId
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(if (isActive) palette.accent.copy(alpha = 0.16f) else Color(0xFF141E30))
                                                .border(
                                                    1.dp,
                                                    if (isActive) palette.accent else palette.border,
                                                    RoundedCornerShape(12.dp)
                                                )
                                                .clickable { onActivatePack(pack.packId) }
                                                .padding(12.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = (if (isActive) "✓ " else "📦 ") + pack.gameName,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (isActive) palette.accent else Color.White
                                                )
                                                Text(
                                                    text = "${pack.totalCues} خط • ${pack.buildSectionsSummaryFa()}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = palette.secondary
                                                )
                                            }
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                if (!isActive) {
                                                    TextButton(onClick = { onActivatePack(pack.packId) }) {
                                                        Text("فعال", color = palette.accent, fontWeight = FontWeight.Bold)
                                                    }
                                                }
                                                IconButton(onClick = { onDeletePack(pack.packId) }) {
                                                    Icon(Icons.Filled.Delete, contentDescription = "حذف مخزن", tint = AlertRed)
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // TAB 3: GLOSSASUB-STYLE 8-GAME BUILT-IN LIBRARY + ONLINE PACK STORE + AUTO-LEARN
                            3 -> {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    // Auto-Learn & SyncEngine v2 Banner
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(palette.accent.copy(alpha = 0.12f))
                                            .border(1.dp, palette.accent.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                                            .padding(12.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                            Text(
                                                text = "حافظه خودیادگیر هوشمند (Auto-Learn)",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = palette.accent
                                            )
                                            Text(
                                                text = "هر خطی که زنده ترجمه شود خودکار در پوشه بازی ذخیره می‌شود تا دفعه بعد در ۰ms آفلاین نمایش داده شود (یادگرفته‌شده: ${scriptState.autoLearnedCount} خط • قفل همگام‌سازی: ${scriptState.syncConfidencePercent}٪)",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = palette.textSecondary
                                            )
                                        }
                                        Switch(
                                            checked = autoLearnEnabled,
                                            onCheckedChange = onToggleAutoLearn,
                                            modifier = Modifier.testTag("store_auto_learn_switch")
                                        )
                                    }

                                    if (storeStatusMessageFa.isNotBlank()) {
                                        Text(
                                            text = storeStatusMessageFa,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = SubtitleYellow,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(SubtitleYellow.copy(alpha = 0.12f))
                                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                        )
                                    }

                                    // 1-Tap Bulk Install all 8 games into isolated folders for stress testing
                                    Button(
                                        onClick = onInstallAllBuiltInGames,
                                        enabled = !isStoreBusy,
                                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.Black),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("install_all_8_games_btn")
                                    ) {
                                        if (isStoreBusy) {
                                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.Black)
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text("در حال نصب پوشه‌های جداگانه...", fontWeight = FontWeight.Bold)
                                        } else {
                                            Icon(Icons.Filled.Storefront, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text("نصب یکجای هر ۸ بازی داخلی در پوشه‌های جداگانه (تست کامل)", fontWeight = FontWeight.ExtraBold)
                                        }
                                    }

                                    Text(
                                        text = "کتابخانه داخلی ۸ بازی (پروفایل کادرها + رنگ گوینده + واژه‌نامه + بسته شروع سریع):",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = palette.textPrimary
                                    )

                                    val installedById = remember(installedPacks) { installedPacks.associateBy { it.packId } }
                                    GameLibraryCatalog.ALL_GAMES.forEach { entry ->
                                        val installedSummary = installedById[entry.packId]
                                        val isActive = scriptState.isLoaded && scriptState.activePackId == entry.packId
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(if (isActive) palette.accent.copy(alpha = 0.18f) else Color(0xFF141E30))
                                                .border(
                                                    1.dp,
                                                    if (isActive) palette.accent else palette.border,
                                                    RoundedCornerShape(12.dp)
                                                )
                                                .padding(12.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                                Text(
                                                    text = "${entry.title} — ${entry.seriesFa}",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (isActive) palette.accent else Color.White
                                                )
                                                Text(
                                                    text = entry.descriptionFa,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = palette.textSecondary
                                                )
                                                if (installedSummary != null) {
                                                    Text(
                                                        text = "✓ نصب‌شده (${installedSummary.totalCues} خط) • پوشه: game_subtitle_packs/${entry.packId}",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = palette.secondary
                                                    )
                                                }
                                            }
                                            Button(
                                                onClick = {
                                                    if (installedSummary != null) {
                                                        onActivatePack(entry.packId)
                                                    } else {
                                                        onInstallBuiltInGame(entry.packId)
                                                    }
                                                },
                                                enabled = !isStoreBusy,
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = if (isActive) palette.secondary else palette.accent,
                                                    contentColor = Color.Black
                                                ),
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.testTag("store_game_btn_${entry.packId}")
                                            ) {
                                                Text(
                                                    text = when {
                                                        isActive -> "فعال ✓"
                                                        installedSummary != null -> "انتخاب"
                                                        else -> "نصب"
                                                    },
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }

                                    HorizontalDivider(color = palette.border)

                                    // Online Pack Store / Remote GitHub Pack Hub & Direct ZIP/RAR URL Downloader
                                    Text(
                                        text = "فروشگاه آنلاین و مخزن گیت‌هاب بسته‌های فارسی‌ساز (ZIP / RAR / OXT / JSON):",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = palette.secondary
                                    )
                                    Text(
                                        text = "نام مخزن گیت‌هاب خود (مثلاً username/XboxSub) یا لینک مستقیم فایل ZIP/RAR/OXT فارسی‌ساز را وارد کنید تا بسته‌های کامل دانلود و در پوشه اختصاصی همان بازی نصب شوند.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.textSecondary
                                    )

                                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                        OutlinedTextField(
                                            value = directPackUrlDraft,
                                            onValueChange = { directPackUrlDraft = it },
                                            label = { Text("لینک مستقیم فایل ZIP / RAR / OXT / SRT") },
                                            singleLine = true,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("store_direct_url_input")
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        OutlinedTextField(
                                            value = directPackNameDraft,
                                            onValueChange = { directPackNameDraft = it },
                                            label = { Text("نام بازی (اختیاری)") },
                                            singleLine = true,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Button(
                                            onClick = { onDownloadRemotePack(directPackUrlDraft, directPackNameDraft) },
                                            enabled = !isStoreBusy && directPackUrlDraft.isNotBlank(),
                                            colors = ButtonDefaults.buttonColors(containerColor = palette.secondary, contentColor = Color.Black),
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("store_direct_download_btn")
                                        ) {
                                            Icon(Icons.Filled.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("دانلود و نصب", fontWeight = FontWeight.Bold)
                                        }
                                    }

                                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                        OutlinedTextField(
                                            value = catalogUrlDraft,
                                            onValueChange = { catalogUrlDraft = it },
                                            label = { Text("نام مخزن گیت‌هاب (owner/repo) یا لینک catalog.json") },
                                            placeholder = { Text("example: username/XboxSub") },
                                            singleLine = true,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("store_catalog_url_input")
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { onFetchRemoteCatalog(catalogUrlDraft) },
                                        enabled = !isStoreBusy && catalogUrlDraft.isNotBlank(),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("store_fetch_catalog_btn")
                                    ) {
                                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("اتصال به مخزن گیت‌هاب / بارگذاری لیست بازی‌ها")
                                    }

                                    remoteCatalogItems.forEach { item ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(Color(0xFF141E30))
                                                .border(1.dp, palette.secondary.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                                                .padding(10.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                                Text(
                                                    text = item.titleFa.ifBlank { item.title },
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = Color.White,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                val sizeLabel = if (item.sizeMb > 0f) {
                                                    String.format("%.1f MB", item.sizeMb)
                                                } else {
                                                    "بسته آنلاین"
                                                }
                                                Text(
                                                    text = "${item.cueCount} خط • $sizeLabel • ${item.descriptionFa}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = palette.textSecondary
                                                )
                                            }
                                            Button(
                                                onClick = { onDownloadRemotePack(item.downloadUrl, item.title) },
                                                enabled = !isStoreBusy,
                                                colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.Black),
                                                shape = RoundedCornerShape(8.dp)
                                            ) {
                                                Text("دانلود", fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Sub-dialog: Edit or Add a single EN↔FA Cue
    if (editingCueIndex != null) {
        AlertDialog(
            onDismissRequest = { editingCueIndex = null },
            title = {
                Text(
                    if (editingCueIndex == -1) "افزودن خط زیرنویس جدید" else "ویرایش خط #${editingCueIndex!! + 1}",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        OutlinedTextField(
                            value = cueSrcDraft,
                            onValueChange = { cueSrcDraft = it },
                            label = { Text("متن انگلیسی بازی (Source)") },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    OutlinedTextField(
                        value = cueFaDraft,
                        onValueChange = { cueFaDraft = it },
                        label = { Text("ترجمه فارسی روان") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ZoneGroup.entries.forEach { g ->
                            FilterChip(
                                selected = cueGroupDraft == g,
                                onClick = { cueGroupDraft = g },
                                label = { Text(g.titleFa) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val idx = editingCueIndex ?: return@Button
                        val cleanSrc = cueSrcDraft.trim()
                        val cleanFa = cueFaDraft.trim()
                        if (activePackId.isNotBlank() && (cleanSrc.isNotBlank() || cleanFa.isNotBlank())) {
                            val updatedList = if (idx == -1) {
                                activeCues + SubtitleScriptCue(
                                    index = activeCues.size,
                                    sourceText = cleanSrc,
                                    translatedText = cleanFa,
                                    groupHint = cueGroupDraft
                                )
                            } else {
                                activeCues.map {
                                    if (it.index == idx) {
                                        it.copy(
                                            sourceText = cleanSrc,
                                            translatedText = cleanFa,
                                            groupHint = cueGroupDraft
                                        )
                                    } else it
                                }
                            }
                            editingCueIndex = null
                            scope.launch {
                                onSaveEditedCues(activePackId, updatedList).onSuccess {
                                    feedbackMsg = "خط زیرنویس ذخیره و در مخزن اعمال شد ✓"
                                }
                            }
                        }
                    },
                    enabled = cueSrcDraft.isNotBlank() || cueFaDraft.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.Black)
                ) {
                    Text("ذخیره", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { editingCueIndex = null }) { Text("لغو") }
            }
        )
    }

    // Sub-dialog: Create New File inside active pack folder
    if (showNewFileDialog && activePackId.isNotBlank()) {
        AlertDialog(
            onDismissRequest = { showNewFileDialog = false },
            title = { Text("ساخت فایل جدید در پوشه بازی", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("بخش هدف را انتخاب کنید:", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ZoneGroup.entries.forEach { g ->
                            FilterChip(
                                selected = newFileSection == g,
                                onClick = { newFileSection = g },
                                label = { Text(g.titleFa) }
                            )
                        }
                    }
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        OutlinedTextField(
                            value = newFileNameDraft,
                            onValueChange = { newFileNameDraft = it },
                            label = { Text("نام فایل (مثلاً custom.txt یا extra.json)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val folderPrefix = when (newFileSection) {
                            ZoneGroup.SUBTITLE -> "dialogue"
                            ZoneGroup.GUIDE -> "guide"
                            ZoneGroup.OBJECTIVE -> "phone"
                            ZoneGroup.FREE -> "free"
                        }
                        val cleanName = newFileNameDraft.trim().ifBlank { "custom.txt" }
                        val relPath = "$folderPrefix/$cleanName"
                        val starterText = if (cleanName.endsWith(".json", true)) {
                            "{\n  \"Example English\": \"ترجمه فارسی نمونه\"\n}\n"
                        } else {
                            "Example English | ترجمه فارسی نمونه\n"
                        }
                        showNewFileDialog = false
                        scope.launch {
                            onSaveRawFile(activePackId, relPath, starterText).onSuccess {
                                rawFiles = onListRawFiles(activePackId)
                                rawFileDraft = starterText
                                editingRawPath = relPath
                                feedbackMsg = "فایل «$relPath» ساخته شد."
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.Black)
                ) {
                    Text("ایجاد و ویرایش", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewFileDialog = false }) { Text("لغو") }
            }
        )
    }
}
