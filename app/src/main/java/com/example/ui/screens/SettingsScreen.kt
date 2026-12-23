package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.engine.DownloadStatus
import com.example.engine.MlKitModelStatus
import com.example.engine.VoicePackState
import com.example.engine.VoicePackStatus
import com.example.model.AppFontChoice
import com.example.model.AppSettingsState
import com.example.model.SourceLanguageOption
import com.example.model.TargetLanguageOption
import com.example.model.TranslationEngineType
import com.example.model.TtsEngineMode
import com.example.model.TtsQueueMode
import com.example.model.VoiceGender
import com.example.model.XboxThemePreset
import com.example.ui.MainViewModel
import com.example.ui.components.ResumablePackRow
import com.example.ui.components.SettingsSectionCard
import com.example.ui.components.XsubControlCard
import com.example.ui.components.XsubLibraryDialog
import com.example.ui.components.XboxAccountAndPlayerCard
import com.example.ui.components.glassSurface
import com.example.ui.theme.AlertRed
import com.example.ui.theme.LocalXboxThemeColors
import com.example.ui.theme.SubtitleYellow
import com.example.ui.theme.toComposeFontFamily
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: MainViewModel,
    isExpanded: Boolean = false,
    onOpenXboxPlayer: () -> Unit = {}
) {
    val palette = LocalXboxThemeColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val offlinePack by viewModel.offlinePackInfo.collectAsStateWithLifecycle()
    val mlKitState by viewModel.mlKitModelState.collectAsStateWithLifecycle()
    val glossary by viewModel.customGlossary.collectAsStateWithLifecycle()
    val permissions by viewModel.permissionsSnapshot.collectAsStateWithLifecycle()
    val ttsDiagnostic by viewModel.ttsDiagnosticMessage.collectAsStateWithLifecycle()
    val ttsRuntime by viewModel.ttsRuntimeState.collectAsStateWithLifecycle()
    val localTtsStatus by viewModel.localTtsStatus.collectAsStateWithLifecycle()
    val malePackState by viewModel.maleVoicePackState.collectAsStateWithLifecycle()
    val femalePackState by viewModel.femaleVoicePackState.collectAsStateWithLifecycle()
    val xsubEngineState by viewModel.xsubEngineState.collectAsStateWithLifecycle()
    val xsubDocuments by viewModel.xsubDocuments.collectAsStateWithLifecycle()
    val activeXsubDocument by viewModel.activeXsubDocument.collectAsStateWithLifecycle()
    val isImportingXsub by viewModel.isImportingXsub.collectAsStateWithLifecycle()
    val xsubStatusMessageFa by viewModel.xsubStatusMessageFa.collectAsStateWithLifecycle()
    val gameProfiles by viewModel.gameProfiles.collectAsStateWithLifecycle()
    var showXsubLibrary by remember { mutableStateOf(false) }
    var xsubInitialTab by remember { mutableStateOf(0) }
    val xboxAccountState by viewModel.xboxAccountState.collectAsStateWithLifecycle()

    var showVoicePackServerSection by remember { mutableStateOf(false) }

    var serverUrlDraft by remember(settings.voiceServerBaseUrl) {
        mutableStateOf(settings.voiceServerBaseUrl)
    }

    var newTermEn by remember { mutableStateOf("") }
    var newTermFa by remember { mutableStateOf("") }
    var newTermIsName by remember { mutableStateOf(false) }

    var isSourceDropdownOpen by remember { mutableStateOf(false) }
    var isTargetDropdownOpen by remember { mutableStateOf(false) }
    var isTestingTranslation by remember { mutableStateOf(false) }
    var translationTestFeedback by remember { mutableStateOf("") }
    var showJsonUrlImporter by remember { mutableStateOf(false) }

    val jsonPackPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importOfflineTranslationPackFromUri(uri)
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Transparent),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = if (isExpanded) 860.dp else 640.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        Icons.Filled.Settings,
                        contentDescription = "تنظیمات",
                        tint = palette.accent,
                        modifier = Modifier.size(26.dp)
                    )
                    Text(
                        "تنظیمات XboxSub",
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.textPrimary
                    )
                }

                // 0. On-Device Crash Report Card (always visible at the very top of Settings)
                var crashLogText by remember {
                    mutableStateOf(com.example.engine.CrashLogManager.readCrashLog(context))
                }
                var crashCopied by remember { mutableStateOf(false) }
                SettingsSectionCard(
                    title = "گزارش آخرین خطا / کرش گوشی",
                    subtitle = if (crashLogText.isNotBlank()) {
                        "این گزارش را کپی یا ارسال کنید تا دلیل دقیق کرش بررسی و برطرف شود"
                    } else {
                        "آماده ثبت خودکار هر خطای برنامه روی این گوشی"
                    }
                ) {
                    if (crashLogText.isNotBlank()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = crashLogText.lineSequence().take(12).joinToString("\n"),
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color.Black.copy(alpha = 0.35f))
                                    .padding(10.dp)
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {
                                        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                                        cm?.setPrimaryClip(android.content.ClipData.newPlainText("XboxSub Crash Log", crashLogText))
                                        crashCopied = true
                                    },
                                    modifier = Modifier.testTag("copy_crash_log_button")
                                ) {
                                    Icon(Icons.Filled.ContentCopy, contentDescription = "کپی گزارش", modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (crashCopied) "کپی شد" else "کپی گزارش")
                                }
                                OutlinedButton(
                                    onClick = {
                                        runCatching {
                                            val share = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_SUBJECT, "XboxSub Crash Log")
                                                putExtra(Intent.EXTRA_TEXT, crashLogText)
                                            }
                                            context.startActivity(Intent.createChooser(share, "ارسال گزارش کرش"))
                                        }
                                    },
                                    modifier = Modifier.testTag("share_crash_log_button")
                                ) {
                                    Icon(Icons.Filled.Share, contentDescription = "ارسال گزارش", modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("اشتراک‌گذاری")
                                }
                                TextButton(
                                    onClick = {
                                        com.example.engine.CrashLogManager.clearCrashLog(context)
                                        crashLogText = ""
                                        crashCopied = false
                                    },
                                    modifier = Modifier.testTag("clear_crash_log_button")
                                ) {
                                    Icon(Icons.Filled.Delete, contentDescription = "پاک‌کردن گزارش", modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("پاک‌کردن")
                                }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "فعلاً کرشی در این نسخه ثبت نشده است.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = {
                                    crashLogText = com.example.engine.CrashLogManager.readCrashLog(context)
                                    crashCopied = false
                                },
                                modifier = Modifier.testTag("refresh_crash_log_button")
                            ) {
                                Text("بررسی مجدد")
                            }
                        }
                    }
                }

                // 1. Themes & Navigation Behavior
                SettingsSectionCard(
                    title = "پوسته‌های گیمینگ و پس‌زمینه شیشه‌ای",
                    subtitle = "هر تم پس‌زمینه اختصاصی همان بازی و پنل‌های شیشه‌ای را فعال و با تلویزیون همگام می‌کند"
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        XboxThemePreset.entries.forEach { preset ->
                            val selected = settings.selectedTheme == preset
                            val accentCol = Color(preset.accentHex)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .glassSurface(
                                        cornerRadius = 14.dp,
                                        accentTint = if (selected) accentCol else null,
                                        borderColor = if (selected) accentCol else null,
                                        fillAlpha = if (selected) 0.24f else 0.44f
                                    )
                                    .clickable { viewModel.updateSettings { it.copy(selectedTheme = preset) } }
                                    .padding(12.dp)
                                    .testTag("theme_preset_${preset.id}"),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(18.dp)
                                            .clip(CircleShape)
                                            .background(Color(preset.accentHex))
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(18.dp)
                                            .clip(CircleShape)
                                            .background(Color(preset.secondaryHex))
                                    )
                                    Column {
                                        Text(
                                            preset.titleFa,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = palette.textPrimary
                                        )
                                        Text(
                                            preset.subtitleFa,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = palette.textSecondary
                                        )
                                    }
                                }
                                if (selected) {
                                    Text(
                                        "فعال",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = accentCol,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "یادآوری آخرین تب بازشده هنگام اجرای مجدد",
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textPrimary,
                                modifier = Modifier.weight(1f).padding(end = 12.dp)
                            )
                            Switch(
                                checked = settings.rememberLastTab,
                                onCheckedChange = { checked ->
                                    viewModel.updateSettings { it.copy(rememberLastTab = checked) }
                                }
                            )
                        }
                    }
                }

                // 2. Translation Engine & Collapsible Vertical Language Selectors
                val activeSourceOpt = SourceLanguageOption.fromValue(settings.sourceLanguage)
                val activeTargetOpt = TargetLanguageOption.fromValue(settings.targetLanguage)
                SettingsSectionCard(
                    title = "زبان‌ها و موتور ترجمه",
                    subtitle = "مسیر فعلی: ${activeSourceOpt.titleFa}  ←  ${activeTargetOpt.titleFa}"
                ) {
                    // Collapsible vertical source language dropdown
                    SettingsDropdownSelector(
                        label = "زبان مبدأ متن بازی",
                        selectedText = "${activeSourceOpt.titleFa} (${activeSourceOpt.isoCode.uppercase()})",
                        expanded = isSourceDropdownOpen,
                        onToggle = {
                            isSourceDropdownOpen = !isSourceDropdownOpen
                            if (isSourceDropdownOpen) isTargetDropdownOpen = false
                        },
                        headerTestTag = "source_lang_dropdown"
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            SourceLanguageOption.entries.forEach { src ->
                                VerticalSelectRow(
                                    title = src.titleFa,
                                    badge = src.isoCode.uppercase(),
                                    selected = activeSourceOpt == src,
                                    modifier = Modifier.testTag("source_lang_${src.isoCode}")
                                ) {
                                    viewModel.updateSettings { it.copy(sourceLanguage = src.id) }
                                    isSourceDropdownOpen = false
                                }
                            }
                        }
                    }

                    // Collapsible vertical target language dropdown
                    SettingsDropdownSelector(
                        label = "زبان مقصد زیرنویس و صدا",
                        selectedText = "${activeTargetOpt.titleFa} (${activeTargetOpt.isoCode.uppercase()})",
                        expanded = isTargetDropdownOpen,
                        onToggle = {
                            isTargetDropdownOpen = !isTargetDropdownOpen
                            if (isTargetDropdownOpen) isSourceDropdownOpen = false
                        },
                        headerTestTag = "target_lang_dropdown"
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            TargetLanguageOption.entries.forEach { dst ->
                                VerticalSelectRow(
                                    title = dst.titleFa,
                                    badge = dst.ttsLocaleTag,
                                    selected = activeTargetOpt == dst,
                                    modifier = Modifier.testTag("target_lang_${dst.isoCode}")
                                ) {
                                    viewModel.updateSettings { it.copy(targetLanguage = dst.id) }
                                    isTargetDropdownOpen = false
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = palette.border)

                    Text(
                        "موتور ترجمه فعال:",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.textPrimary
                    )

                    TranslationEngineType.entries.forEach { eng ->
                        val selected = settings.translationEngine == eng
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .glassSurface(
                                    cornerRadius = 12.dp,
                                    accentTint = if (selected) palette.accent else null,
                                    borderColor = if (selected) palette.accent else null,
                                    fillAlpha = if (selected) 0.22f else 0.44f
                                )
                                .clickable { viewModel.updateSettings { it.copy(translationEngine = eng) } }
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(eng.titleFa, style = MaterialTheme.typography.titleSmall, color = palette.textPrimary)
                                Text(eng.descriptionFa, style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                            }
                            if (selected) {
                                Text(
                                    "فعال",
                                    color = palette.accent,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    AnimatedVisibility(
                        visible = settings.translationEngine == TranslationEngineType.USER_GEMINI_API ||
                            settings.translationEngine == TranslationEngineType.USER_OPENAI_API,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                OutlinedTextField(
                                    value = settings.userApiKey,
                                    onValueChange = { k -> viewModel.updateSettings { it.copy(userApiKey = k) } },
                                    label = { Text("User API Key") },
                                    visualTransformation = PasswordVisualTransformation(),
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth().testTag("user_api_key_input")
                                )
                                if (settings.translationEngine == TranslationEngineType.USER_OPENAI_API) {
                                    OutlinedTextField(
                                        value = settings.userApiEndpoint,
                                        onValueChange = { ep -> viewModel.updateSettings { it.copy(userApiEndpoint = ep) } },
                                        label = { Text("Endpoint URL") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                OutlinedTextField(
                                    value = settings.userApiModel,
                                    onValueChange = { m -> viewModel.updateSettings { it.copy(userApiModel = m) } },
                                    label = { Text("Model Name (e.g. gpt-4o-mini / gemini-2.0-flash)") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }

                    // Live Translation Test Button
                    OutlinedButton(
                        onClick = {
                            if (!isTestingTranslation) {
                                isTestingTranslation = true
                                translationTestFeedback = ""
                                scope.launch {
                                    translationTestFeedback = viewModel.testActiveTranslationEngine()
                                    isTestingTranslation = false
                                }
                            }
                        },
                        enabled = !isTestingTranslation,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().testTag("test_translation_engine_btn")
                    ) {
                        if (isTestingTranslation) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = palette.accent
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("در حال آزمایش موتور ترجمه...")
                        } else {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("تست زنده موتور ترجمه انتخاب‌شده")
                        }
                    }

                    if (translationTestFeedback.isNotBlank()) {
                        val isErr = translationTestFeedback.startsWith("خطا")
                        Text(
                            text = translationTestFeedback,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isErr) AlertRed else palette.accent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .glassSurface(
                                    cornerRadius = 10.dp,
                                    borderColor = (if (isErr) AlertRed else palette.accent).copy(alpha = 0.55f),
                                    fillAlpha = 0.25f
                                )
                                .padding(10.dp)
                        )
                    }

                    // Neural Offline ML Kit Translator Card
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .glassSurface(cornerRadius = 14.dp, fillAlpha = 0.48f)
                            .padding(12.dp),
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
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            ) {
                                Icon(
                                    imageVector = if (mlKitState.status == MlKitModelStatus.DOWNLOADED) {
                                        Icons.Filled.CheckCircle
                                    } else {
                                        Icons.Filled.Translate
                                    },
                                    contentDescription = null,
                                    tint = if (mlKitState.status == MlKitModelStatus.DOWNLOADED) palette.accent else palette.secondary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    "مدل ترجمه عصبی آفلاین (ML Kit: ${activeSourceOpt.titleFa} ← ${activeTargetOpt.titleFa})",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = palette.textPrimary
                                )
                            }
                            Text(
                                text = "~${mlKitState.approximateSizeMb} MB",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.secondary
                            )
                        }
                        Text(
                            text = mlKitState.messageFa.ifBlank { mlKitState.status.titleFa },
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary
                        )
                        if (mlKitState.status == MlKitModelStatus.DOWNLOADING) {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = palette.accent
                            )
                        }
                        when (mlKitState.status) {
                            MlKitModelStatus.DOWNLOADED -> {
                                OutlinedButton(
                                    onClick = { viewModel.deleteMlKitPersianModel() },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("حذف مدل آفلاین این زبان", color = AlertRed)
                                }
                            }
                            MlKitModelStatus.DOWNLOADING -> {
                                OutlinedButton(
                                    onClick = { viewModel.cancelMlKitModelDownload() },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("mlkit_cancel_download_btn")
                                ) {
                                    Icon(Icons.Filled.Stop, contentDescription = "لغو دانلود", tint = AlertRed, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("لغو دانلود مدل آفلاین", color = AlertRed)
                                }
                            }
                            else -> {
                                Button(
                                    onClick = { viewModel.downloadMlKitPersianModel() },
                                    colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.Black),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("mlkit_download_btn")
                                ) {
                                    Icon(Icons.Filled.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("دانلود مدل عصبی آفلاین (~۳۰ مگابایت)", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

                // 3. Gaming Glossary, Names Preservation & JSON Import
                SettingsSectionCard(
                    title = "فرهنگ لغات گیمینگ و نام‌های خاص",
                    subtitle = "فعال: ${offlinePack.coreDictionaryCount} اصطلاح پایه" +
                        if (offlinePack.isPackDownloaded) " + ${offlinePack.downloadedTermCount} واژه بسته JSON" else ""
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "استفاده از فرهنگ لغات و اصطلاحات گیمینگ",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textPrimary,
                            modifier = Modifier.weight(1f).padding(end = 12.dp)
                        )
                        Switch(
                            checked = settings.isGamingGlossaryEnabled,
                            onCheckedChange = { c -> viewModel.updateSettings { it.copy(isGamingGlossaryEnabled = c) } }
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "حفظ نام شخصیت‌ها و مکان‌ها بدون ترجمه لفظی",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textPrimary,
                            modifier = Modifier.weight(1f).padding(end = 12.dp)
                        )
                        Switch(
                            checked = settings.preserveCharacterAndLocationNames,
                            onCheckedChange = { c ->
                                viewModel.updateSettings { it.copy(preserveCharacterAndLocationNames = c) }
                            }
                        )
                    }

                    HorizontalDivider(color = palette.border)
                    Text(
                        "افزودن اصطلاح یا نام جدید (${glossary.size} مورد ثبت‌شده)",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.textPrimary
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = newTermEn,
                            onValueChange = { newTermEn = it },
                            label = { Text("عبارت مبدأ") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = newTermFa,
                            onValueChange = { newTermFa = it },
                            label = { Text("معادل مقصد") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = newTermIsName, onCheckedChange = { newTermIsName = it })
                            Text("نام شخصیت یا مکان است", style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                        }
                        Button(
                            onClick = {
                                viewModel.addGlossaryTerm(newTermEn, newTermFa, newTermIsName)
                                newTermEn = ""
                                newTermFa = ""
                            },
                            enabled = newTermEn.isNotBlank() && newTermFa.isNotBlank(),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("افزودن")
                        }
                    }

                    glossary.take(10).forEach { entry ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(palette.surface)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${entry.sourceEn}  ←  ${entry.targetFa}" + if (entry.isCharacterOrLocation) " (نام خاص)" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textPrimary,
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            )
                            IconButton(
                                onClick = { viewModel.deleteGlossaryTerm(entry.id) },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Filled.Delete, contentDescription = "حذف واژه", tint = AlertRed, modifier = Modifier.size(16.dp))
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = { jsonPackPicker.launch(arrayOf("application/json", "text/plain", "*/*")) },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("import_offline_json_btn")
                    ) {
                        Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("وارد کردن بسته واژگان JSON از حافظه گوشی")
                    }

                    TextButton(
                        onClick = { showJsonUrlImporter = !showJsonUrlImporter },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (showJsonUrlImporter) "بستن بخش لینک مستقیم JSON" else "دریافت بسته واژگان از لینک مستقیم JSON",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.secondary
                        )
                    }

                    AnimatedVisibility(visible = showJsonUrlImporter) {
                        ResumablePackRow(
                            title = "دریافت بسته واژگان گیمینگ با لینک مستقیم (JSON)",
                            statusLabel = when {
                                offlinePack.isPackDownloaded -> "فعال (${offlinePack.downloadedTermCount} واژه)"
                                offlinePack.downloadProgress.status == DownloadStatus.PAUSED -> "متوقف‌شده"
                                else -> "آماده دریافت"
                            },
                            statusColor = if (offlinePack.isPackDownloaded) palette.accent else SubtitleYellow,
                            detailsText = "لینک مستقیم فایل JSON واژگان شخصی خود را وارد کنید؛ در صورت قطع شبکه قابل ادامه است.",
                            defaultUrl = settings.offlinePackModelUrl,
                            progress = offlinePack.downloadProgress,
                            onConfirmDownload = { url -> viewModel.downloadOfflineTranslationPack(url) },
                            onPause = { viewModel.pauseOfflineTranslationPackDownload() },
                            onDelete = { viewModel.deleteOfflineTranslationPack() }
                        )
                    }
                }

                // 4. OCR Timing & Game Tagging
                SettingsSectionCard(
                    title = "تنظیمات OCR، پایدارسازی و بازی فعلی",
                    subtitle = "جلوگیری از لرزش زیرنویس و دسته‌بندی خودکار تاریخچه"
                ) {
                    OutlinedTextField(
                        value = settings.currentGameTitle,
                        onValueChange = { g -> viewModel.updateSettings { it.copy(currentGameTitle = g) } },
                        label = { Text("نام بازی فعلی (برای دسته‌بندی تاریخچه)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "فعال بودن پردازشگر OCR",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textPrimary,
                            modifier = Modifier.weight(1f).padding(end = 12.dp)
                        )
                        Switch(
                            checked = settings.ocrEnabled,
                            onCheckedChange = { c -> viewModel.updateSettings { it.copy(ocrEnabled = c) } }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                "تقویت تشخیص زیرنویس‌های سفید بدون حاشیه (GTA V و صحنه‌های روشن)",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.textPrimary
                            )
                            Text(
                                "بزرگ‌نمایی هوشمند ۲× و فیلتر تفکیک حروف سفید نازک روی آسمان و نور شدید برای جلوگیری از جا افتادن دیالوگ",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary
                            )
                        }
                        Switch(
                            checked = settings.whiteSubtitleBoostEnabled,
                            onCheckedChange = { c ->
                                viewModel.updateSettings { it.copy(whiteSubtitleBoostEnabled = c) }
                            },
                            modifier = Modifier.testTag("white_subtitle_boost_switch")
                        )
                    }

                    val clampedIntervalMs = settings.ocrScanIntervalMs.coerceIn(40L, 250L)
                    val currentFps = (1000f / clampedIntervalMs.toFloat()).toInt().coerceIn(4, 25)
                    val loadHint = when {
                        currentFps >= 21 -> "فشار بالا روی پردازنده (مناسب صحنه‌های بسیار سریع)"
                        currentFps in 15..20 -> "پیشنهادی • تعادل عالی سرعت و مصرف (۱۵ تا ۲۰ بار در ثانیه)"
                        currentFps >= 10 -> "متعادل و کم‌مصرف برای گوشی‌های میان‌رده"
                        else -> "بسیار کم‌مصرف (مناسب صرفه‌جویی باتری)"
                    }
                    val loadColor = when {
                        currentFps >= 21 -> Color(0xFFFFB300)
                        currentFps in 15..20 -> palette.accent
                        else -> palette.secondary
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "سرعت اسکن OCR: $currentFps بار در ثانیه",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary
                        )
                        Surface(
                            color = loadColor.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp, loadColor.copy(alpha = 0.5f))
                        ) {
                            Text(
                                text = "هر $clampedIntervalMs میلی‌ثانیه",
                                style = MaterialTheme.typography.labelSmall,
                                color = loadColor,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Text(
                        text = loadHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )

                    Slider(
                        value = currentFps.toFloat(),
                        onValueChange = { fps ->
                            val targetFps = fps.toInt().coerceIn(4, 25)
                            val intervalMs = (1000L / targetFps).coerceIn(40L, 250L)
                            viewModel.updateSettings { it.copy(ocrScanIntervalMs = intervalMs) }
                        },
                        valueRange = 4f..25f,
                        steps = 20,
                        modifier = Modifier.testTag("ocr_fps_slider")
                    )

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val presets = listOf(
                            10 to "۱۰/ثانیه (کم‌مصرف)",
                            15 to "۱۵/ثانیه",
                            20 to "۲۰/ثانیه (سریع)",
                            25 to "۲۵/ثانیه (حداکثر)"
                        )
                        presets.forEach { (fpsPreset, label) ->
                            val selected = kotlin.math.abs(currentFps - fpsPreset) <= 1 &&
                                ((fpsPreset == 15 && currentFps in 14..16) ||
                                    (fpsPreset == 20 && currentFps in 19..21) ||
                                    currentFps == fpsPreset)
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    val ms = (1000L / fpsPreset).coerceIn(40L, 250L)
                                    viewModel.updateSettings { it.copy(ocrScanIntervalMs = ms) }
                                },
                                label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.testTag("ocr_fps_preset_$fpsPreset")
                            )
                        }
                    }

                    Text("تاخیر پایدارسازی ترجمه: ${settings.translationDelayMs} میلی‌ثانیه", style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                    Slider(
                        value = settings.translationDelayMs.toFloat(),
                        onValueChange = { v -> viewModel.updateSettings { it.copy(translationDelayMs = v.toLong()) } },
                        valueRange = 0f..1000f
                    )

                    Text("نگهداری موقت هنگام پرش تصویر: ${settings.transientHoldDurationMs} میلی‌ثانیه", style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                    Slider(
                        value = settings.transientHoldDurationMs.toFloat(),
                        onValueChange = { v -> viewModel.updateSettings { it.copy(transientHoldDurationMs = v.toLong()) } },
                        valueRange = 200f..4000f
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "ذخیره متن خام مبدأ در تاریخچه",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textPrimary,
                            modifier = Modifier.weight(1f).padding(end = 12.dp)
                        )
                        Switch(
                            checked = settings.saveRawTextInHistory,
                            onCheckedChange = { c -> viewModel.updateSettings { it.copy(saveRawTextInHistory = c) } }
                        )
                    }
                }

                // 5. In-App Offline Neural Persian TTS (Sherpa-ONNX Piper VITS) + Hybrid + Cloud
                SettingsSectionCard(
                    title = "گوینده صوتی عصبی فارسی (Sherpa-ONNX آفلاین + آنلاین)",
                    subtitle = "موتور عصبی داخلی مستقل از TTS اندروید (دانلود یک‌باره داخل برنامه، بدون VPN) + حالت دوگانه و ابری"
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "فعال‌سازی خواندن صوتی زیرنویس",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary,
                            modifier = Modifier.weight(1f).padding(end = 12.dp)
                        )
                        Switch(
                            checked = settings.ttsEnabled,
                            onCheckedChange = { c -> viewModel.updateSettings { it.copy(ttsEnabled = c) } },
                            modifier = Modifier.testTag("settings_tts_switch")
                        )
                    }

                    AnimatedVisibility(
                        visible = settings.ttsEnabled,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Min)
                                .padding(top = 6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(vertical = 4.dp)
                                    .width(2.5.dp)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(palette.accent.copy(alpha = 0.55f))
                            )
                            Spacer(modifier = Modifier.width(12.dp))

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                // 1. TTS Engine Mode (Offline Local Default / Dual Hybrid / Cloud)
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        "۱. حالت موتور صوتی:",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = palette.accent
                                    )
                                    TtsEngineMode.entries.forEach { mode ->
                                        val selected = settings.ttsEngineMode == mode
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .glassSurface(
                                                    cornerRadius = 12.dp,
                                                    accentTint = if (selected) palette.accent else null,
                                                    borderColor = if (selected) palette.accent else null,
                                                    fillAlpha = if (selected) 0.22f else 0.40f
                                                )
                                                .clickable { viewModel.updateSettings { it.copy(ttsEngineMode = mode) } }
                                                .padding(horizontal = 12.dp, vertical = 9.dp)
                                                .testTag("tts_mode_${mode.id.lowercase()}"),
                                            verticalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    mode.titleFa,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                    color = if (selected) palette.accent else palette.textPrimary,
                                                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                                                )
                                                Text(
                                                    mode.badgeFa,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (selected) palette.accent else palette.secondary,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                            Text(
                                                mode.descriptionFa,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = palette.textSecondary
                                            )
                                        }
                                    }
                                }

                                // Built-in Sherpa-ONNX Offline Neural Persian Voice Packs (Downloadable inside app)
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .glassSurface(cornerRadius = 12.dp, fillAlpha = 0.36f)
                                        .padding(horizontal = 10.dp, vertical = 9.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "بسته‌های صدای عصبی آفلاین فارسی (Sherpa-ONNX):",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = palette.accent
                                    )
                                    Text(
                                        text = localTtsStatus.activeVoiceSummaryFa,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (localTtsStatus.hasPersianVoice) palette.accent else SubtitleYellow
                                    )

                                    VoicePackDownloadCard(
                                        packState = malePackState,
                                        accentColor = palette.accent,
                                        textPrimary = palette.textPrimary,
                                        textSecondary = palette.textSecondary,
                                        onDownload = { viewModel.downloadVoicePack(VoiceGender.MALE, serverUrlDraft) },
                                        onPause = { viewModel.pauseVoicePackDownload(VoiceGender.MALE) },
                                        onDelete = { viewModel.deleteVoicePack(VoiceGender.MALE) }
                                    )

                                    VoicePackDownloadCard(
                                        packState = femalePackState,
                                        accentColor = palette.accent,
                                        textPrimary = palette.textPrimary,
                                        textSecondary = palette.textSecondary,
                                        onDownload = { viewModel.downloadVoicePack(VoiceGender.FEMALE, serverUrlDraft) },
                                        onPause = { viewModel.pauseVoicePackDownload(VoiceGender.FEMALE) },
                                        onDelete = { viewModel.deleteVoicePack(VoiceGender.FEMALE) }
                                    )
                                }

                                // 2. Storyteller Voice Selector
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        "۲. انتخاب جنسیت راوی:",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = palette.accent
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        listOf(
                                            VoiceGender.MALE to malePackState,
                                            VoiceGender.FEMALE to femalePackState
                                        ).forEach { (gender, packState) ->
                                            val selected = settings.voiceGender == gender
                                            Column(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .glassSurface(
                                                        cornerRadius = 12.dp,
                                                        accentTint = if (selected) palette.accent else null,
                                                        borderColor = if (selected) palette.accent else null,
                                                        fillAlpha = if (selected) 0.24f else 0.42f
                                                    )
                                                    .clickable { viewModel.updateSettings { it.copy(voiceGender = gender) } }
                                                    .padding(horizontal = 10.dp, vertical = 9.dp)
                                                    .testTag("tts_gender_${gender.id.lowercase()}"),
                                                verticalArrangement = Arrangement.spacedBy(3.dp)
                                            ) {
                                                Text(
                                                    gender.titleFa,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                    color = if (selected) palette.accent else palette.textPrimary
                                                )
                                                Text(
                                                    gender.speakerName,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = palette.textSecondary
                                                )
                                                if (packState.status == VoicePackStatus.READY) {
                                                    Text(
                                                        "بسته آماده ✓",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = palette.accent,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    // Auto-Character Male/Female Voice Director Toggle
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .glassSurface(cornerRadius = 12.dp, fillAlpha = 0.36f)
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                                            Text(
                                                "تشخیص خودکار صدای زن/مرد برای شخصیت‌های بازی",
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.Bold,
                                                color = palette.textPrimary
                                            )
                                            Text(
                                                "وقتی لارا، سیدی یا میا حرف می‌زند خودکار صدای زن، و برای آرتور، ترور یا ایتن صدای مرد پخش می‌شود",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = palette.textSecondary
                                            )
                                        }
                                        Switch(
                                            checked = settings.autoCharacterVoiceEnabled,
                                            onCheckedChange = { c ->
                                                viewModel.updateSettings { it.copy(autoCharacterVoiceEnabled = c) }
                                            },
                                            modifier = Modifier.testTag("settings_auto_character_voice_switch")
                                        )
                                    }
                                }

                                // 3. Queue Policy
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        "۳. سیاست صف پخش زیرنویس‌ها:",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = palette.accent
                                    )
                                    TtsQueueMode.entries.forEach { qMode ->
                                        VerticalSelectRow(
                                            title = qMode.titleFa,
                                            badge = if (qMode == TtsQueueMode.QUEUE_ADD) "پیوسته" else "فوری",
                                            selected = settings.ttsQueueMode == qMode,
                                            modifier = Modifier.testTag("tts_queue_${qMode.id.lowercase()}")
                                        ) {
                                            viewModel.updateSettings { it.copy(ttsQueueMode = qMode) }
                                        }
                                    }
                                }

                                // 4. Speech Speed
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        "۴. سرعت روایت گوینده: ${String.format("%.1fx", settings.ttsSpeechSpeed)}",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = palette.accent
                                    )
                                    Slider(
                                        value = settings.ttsSpeechSpeed,
                                        onValueChange = { v -> viewModel.updateSettings { it.copy(ttsSpeechSpeed = v) } },
                                        valueRange = 0.6f..1.8f
                                    )
                                }

                                // 5. Live Status & Story Test Playback
                                val targetLangForTts = TargetLanguageOption.fromValue(settings.targetLanguage)
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .glassSurface(cornerRadius = 10.dp, fillAlpha = 0.42f)
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Text(
                                                text = "راوی فعال: ${settings.voiceGender.speakerName} • ${settings.ttsEngineMode.badgeFa}",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = palette.textPrimary
                                            )
                                            val moodSuffix = ttsRuntime.lastProsodyMoodFa
                                                .takeIf { it.isNotBlank() }
                                                ?.let { " • $it" }
                                                .orEmpty()
                                            val queueText = when {
                                                ttsRuntime.isSynthesizing -> "در حال آماده‌سازی صدا..."
                                                ttsRuntime.isSpeaking && ttsRuntime.queuedCount > 0 ->
                                                    "در حال پخش • ${ttsRuntime.queuedCount} جمله در صف$moodSuffix"
                                                ttsRuntime.isSpeaking -> "در حال پخش زنده$moodSuffix"
                                                ttsRuntime.queuedCount > 0 -> "${ttsRuntime.queuedCount} جمله در صف انتظار"
                                                else -> "آماده خوانش سریع زیرنویس (${targetLangForTts.titleFa})"
                                            }
                                            Text(
                                                text = queueText,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (ttsRuntime.isSpeaking || ttsRuntime.isSynthesizing) palette.accent else palette.textSecondary
                                            )
                                        }
                                        if (ttsRuntime.isSpeaking || ttsRuntime.isSynthesizing || ttsRuntime.queuedCount > 0) {
                                            OutlinedButton(
                                                onClick = { viewModel.stopTtsPlayback() },
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.testTag("tts_stop_queue_btn")
                                            ) {
                                                Icon(Icons.Filled.Stop, contentDescription = "توقف پخش", tint = AlertRed, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("توقف صف", color = AlertRed)
                                            }
                                        }
                                    }

                                    Button(
                                        onClick = { viewModel.testSpeakSample() },
                                        enabled = !ttsRuntime.isSynthesizing,
                                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.Black),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth().testTag("tts_test_speak_btn")
                                    ) {
                                        if (ttsRuntime.isSynthesizing) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(18.dp),
                                                strokeWidth = 2.dp,
                                                color = Color.Black
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text("در حال آماده‌سازی صدا...", fontWeight = FontWeight.Bold)
                                        } else {
                                            Icon(Icons.Filled.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("تست پخش صدا (${settings.ttsEngineMode.badgeFa})", fontWeight = FontWeight.Bold)
                                        }
                                    }

                                    // Quick Dual Dramatic Character Preview (Male vs Female)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = {
                                                viewModel.testSpeakSample("آرتور: آروم باش پسر... اگه حواسمون نباشه، کلانتر تا چند دقیقه دیگه سر می‌رسه!")
                                            },
                                            enabled = !ttsRuntime.isSynthesizing,
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.weight(1f).testTag("tts_preview_male_story_btn")
                                        ) {
                                            Text("تست داستانی مرد", style = MaterialTheme.typography.labelMedium)
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                viewModel.testSpeakSample("لارا: هیس! صداشو شنیدی؟ یه چیزی توی این معبد تاریک هنوز زنده‌ست!")
                                            },
                                            enabled = !ttsRuntime.isSynthesizing,
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.weight(1f).testTag("tts_preview_female_story_btn")
                                        ) {
                                            Text("تست داستانی زن", style = MaterialTheme.typography.labelMedium)
                                        }
                                    }

                                    val displayDiagnostic = ttsRuntime.lastErrorFa.ifBlank { ttsDiagnostic }
                                    AnimatedVisibility(
                                        visible = displayDiagnostic.isNotBlank(),
                                        enter = expandVertically() + fadeIn(),
                                        exit = shrinkVertically() + fadeOut()
                                    ) {
                                        val isFallbackNotice = ttsRuntime.lastErrorFa.isNotBlank() && ttsRuntime.lastNoticeIsFallback
                                        val isError = !isFallbackNotice && (
                                            ttsRuntime.lastErrorFa.isNotBlank() ||
                                                displayDiagnostic.contains("خطا") ||
                                                displayDiagnostic.contains("ناموفق") ||
                                                displayDiagnostic.contains("نصب نیست") ||
                                                displayDiagnostic.contains("دانلود نشده")
                                            )
                                        val isSuccessInfo = !isError && !isFallbackNotice && displayDiagnostic.contains("فعال شد")
                                        val bannerColor = when {
                                            isError -> AlertRed
                                            isFallbackNotice -> SubtitleYellow
                                            isSuccessInfo -> palette.accent
                                            else -> SubtitleYellow
                                        }
                                        val bannerTitle = when {
                                            isError -> "اعلان خطای موتور صوتی"
                                            isFallbackNotice -> "اعلان حالت پشتیبان صوتی"
                                            isSuccessInfo -> "وضعیت پخش صوتی"
                                            else -> "وضعیت موتور صوتی"
                                        }
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(bannerColor.copy(alpha = 0.14f))
                                                .border(1.dp, bannerColor.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
                                                .padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)
                                                .testTag("settings_tts_alert_banner"),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(
                                                imageVector = when {
                                                    isError -> Icons.Filled.ErrorOutline
                                                    isSuccessInfo -> Icons.Filled.CheckCircle
                                                    else -> Icons.Filled.Warning
                                                },
                                                contentDescription = bannerTitle,
                                                tint = bannerColor,
                                                modifier = Modifier.size(20.dp)
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = bannerTitle,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = bannerColor
                                                )
                                                Text(
                                                    text = displayDiagnostic,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = palette.textPrimary
                                                )
                                            }
                                            IconButton(
                                                onClick = { viewModel.dismissTtsError() },
                                                modifier = Modifier
                                                    .size(48.dp)
                                                    .testTag("dismiss_settings_tts_alert_btn")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.Close,
                                                    contentDescription = "بستن اعلان وضعیت صدا",
                                                    tint = bannerColor,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }
                                }

                                // Optional custom mirror server URL override
                                TextButton(
                                    onClick = { showVoicePackServerSection = !showVoicePackServerSection },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        if (showVoicePackServerSection) {
                                            "بستن تنظیم آدرس سرور دانلود دلخواه"
                                        } else {
                                            "تنظیم آدرس سرور دانلود دلخواه / آینه (اختیاری)"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = palette.secondary
                                    )
                                }

                                AnimatedVisibility(visible = showVoicePackServerSection) {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                "آدرس سرور بسته‌های Sherpa-ONNX (.tar.bz2):",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = palette.accent,
                                                modifier = Modifier.weight(1f)
                                            )
                                            if (serverUrlDraft.trim() != AppSettingsState.DEFAULT_VOICE_SERVER_URL) {
                                                TextButton(
                                                    onClick = {
                                                        serverUrlDraft = AppSettingsState.DEFAULT_VOICE_SERVER_URL
                                                        viewModel.resetVoiceServerUrl()
                                                    }
                                                ) {
                                                    Text("پیش‌فرض", style = MaterialTheme.typography.labelSmall)
                                                }
                                            }
                                        }

                                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                            OutlinedTextField(
                                                value = serverUrlDraft,
                                                onValueChange = { serverUrlDraft = it },
                                                label = { Text("Sherpa-ONNX Releases Base URL") },
                                                singleLine = true,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .testTag("tts_single_server_input")
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 6. Phone Subtitle Box Appearance
                SettingsSectionCard(title = "نمایش زیرنویس روی گوشی و استایل کادر") {
                    val phoneTextSwatches = listOf(
                        0xFFFFD600L, 0xFFFFFFFFL, 0xFF00E5FFL, 0xFF00FF66L,
                        0xFFFF9100L, 0xFFF472B6L, 0xFFFF2E93L, 0xFFEF4444L,
                        0xFF38BDF8L, 0xFFA3E635L, 0xFFC084FCL, 0xFF2DD4BFL,
                        0xFFFDE047L, 0xFFCBD5E1L
                    )
                    val phoneBgSwatches = listOf(
                        0xFF000000L, 0xFF060A10L, 0xFF0F172AL, 0xFF1A1F2CL,
                        0xFF1F2937L, 0xFF064E3BL, 0xFF0C4A6EL, 0xFF1E1B4BL,
                        0xFF311042L, 0xFF450A0AL, 0xFF422006L, 0xFF1E293BL,
                        0xFF334155L, 0xFFFFFFFFL
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "نمایش کادر زیرنویس روی گوشی",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textPrimary,
                            modifier = Modifier.weight(1f).padding(end = 12.dp)
                        )
                        Switch(
                            checked = settings.showTranslationOnPhone,
                            onCheckedChange = { c -> viewModel.updateSettings { it.copy(showTranslationOnPhone = c) } }
                        )
                    }

                    Text("فونت کادر زیرنویس گوشی:", style = MaterialTheme.typography.labelMedium, color = palette.textPrimary)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppFontChoice.entries.chunked(2).forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                pair.forEach { font ->
                                    val selected = settings.phoneBoxFont == font
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .glassSurface(
                                                cornerRadius = 10.dp,
                                                accentTint = if (selected) palette.accent else null,
                                                borderColor = if (selected) palette.accent else null,
                                                fillAlpha = if (selected) 0.24f else 0.42f
                                            )
                                            .clickable { viewModel.updateSettings { it.copy(phoneBoxFont = font) } }
                                            .padding(horizontal = 10.dp, vertical = 9.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = font.titleFa,
                                            fontFamily = font.toComposeFontFamily(),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                            color = if (selected) palette.accent else palette.textPrimary
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Text("رنگ متن کادر گوشی (${phoneTextSwatches.size} رنگ):", style = MaterialTheme.typography.labelMedium, color = palette.textPrimary)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        phoneTextSwatches.forEach { hex ->
                            val selected = settings.phoneBoxTextColorHex == hex
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(Color(hex))
                                    .border(
                                        width = if (selected) 3.dp else 1.dp,
                                        color = if (selected) palette.accent else Color.Gray,
                                        shape = CircleShape
                                    )
                                    .clickable { viewModel.updateSettings { it.copy(phoneBoxTextColorHex = hex) } }
                            )
                        }
                    }

                    Text("رنگ پس‌زمینه کادر گوشی (${phoneBgSwatches.size} رنگ):", style = MaterialTheme.typography.labelMedium, color = palette.textPrimary)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        phoneBgSwatches.forEach { hex ->
                            val selected = settings.phoneBoxBgColorHex == hex
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(Color(hex))
                                    .border(
                                        width = if (selected) 3.dp else 1.dp,
                                        color = if (selected) palette.accent else Color.Gray,
                                        shape = CircleShape
                                    )
                                    .clickable { viewModel.updateSettings { it.copy(phoneBoxBgColorHex = hex) } }
                            )
                        }
                    }

                    Text("اندازه فونت کادر گوشی: ${settings.phoneBoxFontSizeSp.toInt()} sp", style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                    Slider(
                        value = settings.phoneBoxFontSizeSp,
                        onValueChange = { v -> viewModel.updateSettings { it.copy(phoneBoxFontSizeSp = v) } },
                        valueRange = 12f..32f
                    )

                    Text("شفافیت پس‌زمینه کادر گوشی: ${(settings.phoneBoxBgOpacity * 100).toInt()}%", style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                    Slider(
                        value = settings.phoneBoxBgOpacity,
                        onValueChange = { v -> viewModel.updateSettings { it.copy(phoneBoxBgOpacity = v) } },
                        valueRange = 0f..1f
                    )

                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(settings.phoneBoxBgColorHex).copy(alpha = settings.phoneBoxBgOpacity))
                            .border(1.dp, palette.accent.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = "پیش‌نمایش زنده زیرنویس: آماده شروع مأموریت هستی؟",
                            fontFamily = settings.phoneBoxFont.toComposeFontFamily(),
                            fontSize = settings.phoneBoxFontSizeSp.sp,
                            color = Color(settings.phoneBoxTextColorHex)
                        )
                    }

                    OutlinedButton(
                        onClick = { viewModel.resetZones() },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("بازنشانی موقعیت و اندازه ۴ کادر ترجمه")
                    }
                }

                // 6.5 Pure Offline XSUB Library (.xsub / .tsv)
                XsubControlCard(
                    state = xsubEngineState,
                    documents = xsubDocuments,
                    isXsubModeEnabled = settings.isXsubModeEnabled,
                    activeGameId = settings.activeXsubGameId,
                    isImporting = isImportingXsub,
                    onToggleXsubMode = { viewModel.setXsubModeEnabled(it) },
                    onSelectGame = { viewModel.selectXsubGame(it, enableMode = true) },
                    onImportUri = { viewModel.importXsubFromUri(it) },
                    onOpenLibrary = { tab ->
                        xsubInitialTab = tab
                        showXsubLibrary = true
                    }
                )

                if (showXsubLibrary) {
                    XsubLibraryDialog(
                        engineState = xsubEngineState,
                        documents = xsubDocuments,
                        activeDocument = activeXsubDocument,
                        isXsubModeEnabled = settings.isXsubModeEnabled,
                        isImporting = isImportingXsub,
                        statusMessageFa = xsubStatusMessageFa,
                        initialTab = xsubInitialTab,
                        onToggleXsubMode = { viewModel.setXsubModeEnabled(it) },
                        onSelectGame = { viewModel.selectXsubGame(it, enableMode = true) },
                        onImportUri = { viewModel.importXsubFromUri(it) },
                        onCreateEmptyGame = { name, author -> viewModel.createEmptyXsubGame(name, author) },
                        onSaveDocument = { doc -> viewModel.saveXsubDocument(doc) },
                        onDeleteGame = { viewModel.deleteXsubDocument(it) },
                        onExportToUri = { gameId, uri, asTsv -> viewModel.exportXsubToUri(gameId, uri, asTsv) },
                        onDismiss = { showXsubLibrary = false }
                    )
                }

                // 6.6 Experimental Lab: Microsoft Device Code Auth & Built-in Fullscreen Xbox Player
                XboxAccountAndPlayerCard(
                    accountState = xboxAccountState,
                    onUpdateClientId = { viewModel.updateXboxClientId(it) },
                    onRequestDeviceCode = { viewModel.startMicrosoftDeviceCodeLogin() },
                    onCancelDeviceCode = { viewModel.cancelMicrosoftDeviceCodeLogin() },
                    onSignOut = { viewModel.signOutMicrosoftAccount() },
                    onLaunchFullscreenPlayer = onOpenXboxPlayer
                )

                // 7. Permissions Status Dashboard
                SettingsSectionCard(
                    title = "وضعیت دسترسی‌ها (Permissions)",
                    subtitle = "تمام مجوزهای حیاتی برنامه با امکان باز کردن مستقیم تنظیمات سیستم"
                ) {
                    PermissionRow("دوربین (برای خواندن متن بازی از TV)", permissions.hasCamera) {
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                    }
                    PermissionRow("نمایش روی برنامه‌های دیگر (برای دکمه شناور)", permissions.hasOverlay) {
                        context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
                    }
                    PermissionRow("اعلان‌ها (پایداری سرویس زنده)", permissions.hasNotification) {
                        context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                    }
                    PermissionRow("اتصال Wi-Fi (ارتباط با تلویزیون)", permissions.hasWifiState) {
                        context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
                    }
                }

                // 8. About & Developer Info
                SettingsSectionCard(
                    title = "درباره XboxSub",
                    subtitle = "طراحی و توسعه اختصاصی توسط مهدی کمالی"
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_developer_about_card"),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "توسعه‌دهنده: مهدی کمالی (Mahdi Kamali)",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = palette.accent
                        )
                        Text(
                            text = "XboxSub • مترجم زنده، زیرنویس تلویزیون و گوینده فارسی ایرانی بازی‌ها",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsDropdownSelector(
    label: String,
    selectedText: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    headerTestTag: String,
    content: @Composable () -> Unit
) {
    val palette = LocalXboxThemeColors.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = palette.textPrimary)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .glassSurface(
                    cornerRadius = 12.dp,
                    accentTint = if (expanded) palette.accent else null,
                    borderColor = if (expanded) palette.accent else null,
                    fillAlpha = if (expanded) 0.22f else 0.45f
                )
                .clickable(onClick = onToggle)
                .padding(horizontal = 12.dp, vertical = 11.dp)
                .testTag(headerTestTag),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = selectedText,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = palette.textPrimary
            )
            Icon(
                imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = if (expanded) "بستن فهرست" else "باز کردن فهرست",
                tint = palette.accent
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            content()
        }
    }
}

@Composable
private fun VerticalSelectRow(
    title: String,
    badge: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val palette = LocalXboxThemeColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .glassSurface(
                cornerRadius = 11.dp,
                accentTint = if (selected) palette.accent else null,
                borderColor = if (selected) palette.accent else null,
                fillAlpha = if (selected) 0.22f else 0.40f
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) palette.accent else palette.textPrimary,
            modifier = Modifier.weight(1f).padding(end = 8.dp)
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = badge,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) palette.accent else palette.textSecondary,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background((if (selected) palette.accent else palette.textSecondary).copy(alpha = 0.14f))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
            if (selected) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = "انتخاب‌شده",
                    tint = palette.accent,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun PermissionRow(label: String, granted: Boolean, onOpenSettings: () -> Unit) {
    val palette = LocalXboxThemeColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(palette.surface)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = palette.textPrimary)
            Text(
                text = if (granted) "تأیید شده" else "نیازمند تأیید کاربر",
                style = MaterialTheme.typography.labelSmall,
                color = if (granted) palette.accent else SubtitleYellow
            )
        }
        if (!granted) {
            OutlinedButton(onClick = onOpenSettings, shape = RoundedCornerShape(10.dp)) {
                Text("تنظیم")
            }
        }
    }
}

@Composable
private fun VoicePackDownloadCard(
    packState: VoicePackState,
    accentColor: Color,
    textPrimary: Color,
    textSecondary: Color,
    onDownload: () -> Unit,
    onPause: () -> Unit,
    onDelete: () -> Unit
) {
    val isReady = packState.status == VoicePackStatus.READY
    val isDownloading = packState.status == VoicePackStatus.DOWNLOADING
    val isPaused = packState.status == VoicePackStatus.PAUSED
    val statusColor = when (packState.status) {
        VoicePackStatus.READY -> accentColor
        VoicePackStatus.DOWNLOADING -> accentColor
        VoicePackStatus.PAUSED -> SubtitleYellow
        VoicePackStatus.CORRUPT -> AlertRed
        VoicePackStatus.MISSING -> textSecondary
    }
    val progress = packState.downloadProgress
    val downloadedMb = progress.downloadedBytes / (1024f * 1024f)
    val totalMb = progress.totalBytes / (1024f * 1024f)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassSurface(
                cornerRadius = 12.dp,
                accentTint = if (isReady) accentColor else null,
                borderColor = if (isReady) accentColor else null,
                fillAlpha = 0.36f
            )
            .padding(11.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = "بسته ${packState.gender.titleFa} — ${packState.gender.speakerName}",
                    style = MaterialTheme.typography.titleSmall,
                    color = textPrimary
                )
                Text(
                    text = packState.status.titleFa,
                    style = MaterialTheme.typography.labelSmall,
                    color = statusColor,
                    fontWeight = FontWeight.SemiBold
                )
            }
            if (isReady && packState.modelBytes > 0L) {
                val mb = (packState.modelBytes + packState.configBytes) / (1024f * 1024f)
                Text(
                    text = String.format("%.1f MB", mb),
                    style = MaterialTheme.typography.labelSmall,
                    color = accentColor
                )
            }
        }

        if (packState.messageFa.isNotBlank() && !isReady) {
            Text(
                text = packState.messageFa,
                style = MaterialTheme.typography.labelSmall,
                color = textSecondary
            )
        }

        if (isDownloading || isPaused) {
            if (progress.totalBytes > 0L) {
                LinearProgressIndicator(
                    progress = { (progress.progressPercent / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = accentColor
                )
                Text(
                    text = String.format("%.1f / %.1f MB (%d%%)", downloadedMb, totalMb, progress.progressPercent),
                    style = MaterialTheme.typography.labelSmall,
                    color = textSecondary
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = accentColor
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            when {
                isDownloading -> {
                    OutlinedButton(
                        onClick = onPause,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pause_voice_${packState.gender.id.lowercase()}")
                    ) {
                        Text("توقف دانلود")
                    }
                }
                isReady -> {
                    OutlinedButton(
                        onClick = onDelete,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("delete_voice_${packState.gender.id.lowercase()}")
                    ) {
                        Icon(Icons.Filled.Delete, contentDescription = null, tint = AlertRed, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("حذف بسته صوتی", color = AlertRed)
                    }
                }
                else -> {
                    Button(
                        onClick = onDownload,
                        colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = Color.Black),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("download_voice_${packState.gender.id.lowercase()}")
                    ) {
                        Icon(Icons.Filled.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isPaused) "ادامه دانلود" else "دانلود و فعال‌سازی",
                            fontWeight = FontWeight.Bold
                        )
                    }
                    if (isPaused || packState.status == VoicePackStatus.CORRUPT) {
                        OutlinedButton(
                            onClick = onDelete,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.testTag("clear_voice_${packState.gender.id.lowercase()}")
                        ) {
                            Text("پاک‌سازی", color = AlertRed)
                        }
                    }
                }
            }
        }
    }
}

