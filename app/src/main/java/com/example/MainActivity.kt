package com.example

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.engine.CrashLogManager
import com.example.engine.configureAppCheck
import com.example.ui.MainViewModel
import com.example.ui.components.GameThemeBackground
import com.example.ui.components.SplashIntroScreen
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SupportScreen
import com.example.ui.screens.TranslationScreen
import com.example.ui.screens.TvHubScreen
import com.example.ui.screens.XboxStreamPlayerScreen
import com.example.ui.theme.LocalXboxThemeColors
import com.example.ui.theme.XboxSubTheme

private enum class XboxSubTab(
    val index: Int,
    val labelFa: String,
    val icon: ImageVector,
    val tag: String
) {
    TRANSLATE(0, "ترجمه", Icons.Filled.Translate, "nav_tab_translate"),
    TV(1, "تلویزیون", Icons.Filled.Tv, "nav_tab_tv"),
    SETTINGS(2, "تنظیمات", Icons.Filled.Settings, "nav_tab_settings"),
    HISTORY(3, "تاریخچه", Icons.Filled.History, "nav_tab_history"),
    SUPPORT(4, "حمایت", Icons.Filled.Favorite, "nav_tab_support")
}

class MainActivity : ComponentActivity() {
    private val pendingCaptureShortcut = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLogManager.install(this)
        configureAppCheck(this, intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        if (intent?.getBooleanExtra("xboxsub_request_screen_capture", false) == true) {
            pendingCaptureShortcut.value = true
        }
        setContent {
            val mainViewModel: MainViewModel = viewModel()
            val settings by mainViewModel.settings.collectAsStateWithLifecycle()

            LaunchedEffect(pendingCaptureShortcut.value) {
                if (pendingCaptureShortcut.value) {
                    mainViewModel.setCaptureMode(com.example.model.CaptureMode.FREE_SCREEN_CAPTURE)
                    pendingCaptureShortcut.value = false
                }
            }

            XboxSubTheme(preset = settings.selectedTheme) {
                XboxSubMobileRoot(mainViewModel)
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra("xboxsub_request_screen_capture", false)) {
            pendingCaptureShortcut.value = true
        }
    }
}

@Composable
private fun XboxSubMobileRoot(viewModel: MainViewModel) {
    val palette = LocalXboxThemeColors.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val captureMode by viewModel.captureMode.collectAsStateWithLifecycle()

    var showSplash by rememberSaveable { mutableStateOf(true) }
    var currentTab by rememberSaveable { mutableIntStateOf(0) }
    var initializedTab by rememberSaveable { mutableStateOf(false) }
    var isXboxPlayerOpen by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(captureMode) {
        if (captureMode == com.example.model.CaptureMode.FREE_SCREEN_CAPTURE && showSplash) {
            showSplash = false
            currentTab = XboxSubTab.TRANSLATE.index
        }
    }

    LaunchedEffect(settings.rememberLastTab, settings.lastSelectedTab) {
        if (!initializedTab) {
            if (settings.rememberLastTab) {
                currentTab = settings.lastSelectedTab.coerceIn(0, XboxSubTab.entries.lastIndex)
            }
            initializedTab = true
        }
    }

    if (showSplash) {
        SplashIntroScreen(onFinished = { showSplash = false })
        return
    }

    if (isXboxPlayerOpen) {
        XboxStreamPlayerScreen(
            viewModel = viewModel,
            onExitPlayer = { isXboxPlayerOpen = false }
        )
        return
    }

    val topSafeInsets = WindowInsets.statusBars.union(WindowInsets.displayCutout)

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.background)
        ) {
            GameThemeBackground(preset = settings.selectedTheme)

            val useNavigationRail = maxWidth >= 600.dp
            val isExpanded = maxWidth >= 840.dp

            val activeTabContent: @Composable (Modifier) -> Unit = { contentModifier ->
                Box(modifier = contentModifier) {
                    when (currentTab) {
                        XboxSubTab.TRANSLATE.index -> TranslationScreen(
                            viewModel = viewModel,
                            isExpanded = isExpanded,
                            onOpenXboxPlayer = { isXboxPlayerOpen = true }
                        )
                        XboxSubTab.TV.index -> TvHubScreen(viewModel, isExpanded = isExpanded)
                        XboxSubTab.SETTINGS.index -> SettingsScreen(
                            viewModel = viewModel,
                            isExpanded = isExpanded,
                            onOpenXboxPlayer = { isXboxPlayerOpen = true }
                        )
                        XboxSubTab.HISTORY.index -> HistoryScreen(viewModel)
                        XboxSubTab.SUPPORT.index -> SupportScreen()
                        else -> TranslationScreen(
                            viewModel = viewModel,
                            isExpanded = isExpanded,
                            onOpenXboxPlayer = { isXboxPlayerOpen = true }
                        )
                    }
                }
            }

            if (useNavigationRail) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(topSafeInsets.union(WindowInsets.navigationBars))
                ) {
                    NavigationRail(
                        containerColor = palette.surface.copy(alpha = 0.72f),
                        contentColor = palette.textPrimary,
                        modifier = Modifier.border(
                            width = 1.dp,
                            color = Color.White.copy(alpha = 0.12f)
                        )
                    ) {
                        XboxSubTab.entries.forEach { tab ->
                            val selected = currentTab == tab.index
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    currentTab = tab.index
                                    viewModel.saveLastTab(tab.index)
                                },
                                icon = { Icon(tab.icon, contentDescription = tab.labelFa) },
                                label = { Text(tab.labelFa) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = palette.accent,
                                    selectedTextColor = palette.accent,
                                    unselectedIconColor = palette.textSecondary,
                                    unselectedTextColor = palette.textSecondary,
                                    indicatorColor = palette.accent.copy(alpha = 0.22f)
                                ),
                                modifier = Modifier.testTag(tab.tag)
                            )
                        }
                    }
                    activeTabContent(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }
            } else {
                Scaffold(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(topSafeInsets),
                    containerColor = Color.Transparent,
                    contentWindowInsets = WindowInsets.navigationBars,
                    bottomBar = {
                        Box(
                            modifier = Modifier.background(palette.surface.copy(alpha = 0.74f))
                        ) {
                            HorizontalDivider(color = Color.White.copy(alpha = 0.14f))
                            NavigationBar(
                                containerColor = Color.Transparent,
                                contentColor = palette.textPrimary
                            ) {
                                XboxSubTab.entries.forEach { tab ->
                                    val selected = currentTab == tab.index
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = {
                                            currentTab = tab.index
                                            viewModel.saveLastTab(tab.index)
                                        },
                                        icon = { Icon(tab.icon, contentDescription = tab.labelFa) },
                                        label = { Text(tab.labelFa) },
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = palette.accent,
                                            selectedTextColor = palette.accent,
                                            unselectedIconColor = palette.textSecondary,
                                            unselectedTextColor = palette.textSecondary,
                                            indicatorColor = palette.accent.copy(alpha = 0.22f)
                                        ),
                                        modifier = Modifier.testTag(tab.tag)
                                    )
                                }
                            }
                        }
                    }
                ) { innerPadding ->
                    activeTabContent(
                        Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    )
                }
            }
        }
    }
}
