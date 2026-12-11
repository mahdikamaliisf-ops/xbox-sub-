package com.example.ui.screens

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.model.ZoneGroup
import com.example.ui.MainViewModel
import com.example.ui.components.GlassCard
import com.example.ui.theme.AlertRed
import com.example.ui.theme.LocalXboxThemeColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HistoryScreen(viewModel: MainViewModel) {
    val palette = LocalXboxThemeColors.current
    val context = LocalContext.current
    val entries by viewModel.historyEntries.collectAsStateWithLifecycle()
    val gameTitles by viewModel.gameTitles.collectAsStateWithLifecycle()
    var searchQuery by remember { mutableStateOf("") }
    var selectedGame by remember { mutableStateOf<String?>(null) }
    var confirmClearGame by remember { mutableStateOf<String?>(null) }
    var confirmClearAll by remember { mutableStateOf(false) }

    val filtered = remember(entries, searchQuery, selectedGame) {
        entries.filter { e ->
            val matchGame = selectedGame == null || e.gameTitle == selectedGame
            val q = searchQuery.trim().lowercase()
            val matchQuery = q.isEmpty() ||
                e.translatedText.lowercase().contains(q) ||
                (e.rawOriginalText?.lowercase()?.contains(q) == true) ||
                e.gameTitle.lowercase().contains(q)
            matchGame && matchQuery
        }
    }

    val dateFormatter = remember { SimpleDateFormat("HH:mm:ss  yyyy/MM/dd", Locale.getDefault()) }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Transparent)
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.History,
                        contentDescription = "تاریخچه ترجمه",
                        tint = palette.accent
                    )
                    Text(
                        text = "تاریخچه دیالوگ‌های بازی",
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.textPrimary
                    )
                }

                if (entries.isNotEmpty()) {
                    IconButton(
                        onClick = { confirmClearAll = true },
                        modifier = Modifier.testTag("clear_all_history_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DeleteSweep,
                            contentDescription = "پاک کردن کل تاریخچه",
                            tint = AlertRed
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("جستجو در ترجمه‌ها، متن اصلی یا نام بازی...") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("history_search_input")
            )

            if (gameTitles.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = selectedGame == null,
                        onClick = { selectedGame = null },
                        label = { Text("همه بازی‌ها (${entries.size})") }
                    )
                    gameTitles.forEach { game ->
                        FilterChip(
                            selected = selectedGame == game,
                            onClick = { selectedGame = if (selectedGame == game) null else game },
                            label = { Text(game) }
                        )
                    }
                }
            }

            if (selectedGame != null && filtered.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedButton(
                    onClick = { confirmClearGame = selectedGame },
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Filled.Delete, contentDescription = null, tint = AlertRed, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("حذف تاریخچه بازی «$selectedGame»", color = AlertRed)
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            if (filtered.isEmpty()) {
                GlassCard(
                    cornerRadius = 16.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (entries.isEmpty()) {
                            "هنوز دیالوگ تاییدشده‌ای ذخیره نشده است. پس از شروع ترجمه زنده، دیالوگ‌های هر بازی در اینجا دسته‌بندی می‌شوند."
                        } else {
                            "نتیجه‌ای برای جستجوی فعلی پیدا نشد."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textSecondary,
                        modifier = Modifier.padding(18.dp)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(filtered, key = { it.id }) { item ->
                        val group = ZoneGroup.fromId(item.groupId)
                        GlassCard(
                            cornerRadius = 16.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            text = item.gameTitle,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = palette.accent,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "• ${group.titleFa}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = Color(group.defaultColorHex)
                                        )
                                    }
                                    Row {
                                        IconButton(
                                            onClick = {
                                                val shareText = buildString {
                                                    append("[${item.gameTitle}] ")
                                                    append(item.translatedText)
                                                    if (!item.rawOriginalText.isNullOrBlank()) {
                                                        append("\n(${item.rawOriginalText})")
                                                    }
                                                }
                                                val intent = Intent(Intent.ACTION_SEND).apply {
                                                    type = "text/plain"
                                                    putExtra(Intent.EXTRA_TEXT, shareText)
                                                }
                                                context.startActivity(Intent.createChooser(intent, "اشتراک‌گذاری دیالوگ"))
                                            }
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Share,
                                                contentDescription = "اشتراک‌گذاری",
                                                tint = palette.secondary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        IconButton(
                                            onClick = { viewModel.deleteHistoryEntry(item.id) }
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Delete,
                                                contentDescription = "حذف دیالوگ",
                                                tint = AlertRed,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }

                                Text(
                                    text = item.translatedText,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = palette.textPrimary
                                )

                                if (!item.rawOriginalText.isNullOrBlank()) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = item.rawOriginalText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.textSecondary
                                    )
                                }

                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = dateFormatter.format(Date(item.timestampMs)),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textSecondary
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    confirmClearGame?.let { targetGame ->
        AlertDialog(
            onDismissRequest = { confirmClearGame = null },
            title = { Text("حذف تاریخچه بازی") },
            text = { Text("آیا همه دیالوگ‌های ثبت‌شده برای «$targetGame» حذف شوند؟") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteGameHistory(targetGame)
                        if (selectedGame == targetGame) selectedGame = null
                        confirmClearGame = null
                    }
                ) { Text("حذف", color = AlertRed) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearGame = null }) { Text("انصراف") }
            }
        )
    }

    if (confirmClearAll) {
        AlertDialog(
            onDismissRequest = { confirmClearAll = false },
            title = { Text("پاک کردن کل تاریخچه") },
            text = { Text("تمامی رکوردهای ذخیره شده در پایگاه داده حذف خواهند شد.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.clearAllHistory()
                        selectedGame = null
                        confirmClearAll = false
                    }
                ) { Text("پاک کردن همه", color = AlertRed) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearAll = false }) { Text("انصراف") }
            }
        )
    }
}
