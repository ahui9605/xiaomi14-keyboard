package com.kingzcheung.xime.ui.settings

import com.kingzcheung.xime.R

import com.kingzcheung.xime.i18n.tr

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import com.kingzcheung.xime.settings.GramPreferences
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument

@Composable
fun SettingsScreen(
    initialRoute: String? = null,
    initialPluginId: String? = null,
    onThemeChanged: () -> Unit = {},
    onWizardBack: () -> Unit = {}
) {
    val navController = rememberNavController()
    val startDestination = if (initialRoute == "manage_dict") SettingsRoutes.Dictionary
    else if (initialRoute == "schema") SettingsRoutes.Schema
    else if (initialRoute == "plugins") SettingsRoutes.Plugins
    else SettingsRoutes.Main

    LaunchedEffect(initialPluginId) {
        if (initialPluginId != null) {
            navController.navigate("plugin_market_detail/$initialPluginId")
        }
    }
    
    // 二级页用"整页平移推动"（Android 原生设置的手感），不做淡入淡出：
    // 新页从右侧推入、旧页向左让位一小段；返回时反向。220ms 起步，够利索又不突兀。
    val pushSpec = androidx.compose.animation.core.tween<androidx.compose.ui.unit.IntOffset>(
        durationMillis = 220,
        easing = androidx.compose.animation.core.FastOutSlowInEasing,
    )
    NavHost(
        navController = navController,
        startDestination = startDestination,
        enterTransition = {
            androidx.compose.animation.slideInHorizontally(
                initialOffsetX = { it },
                animationSpec = pushSpec,
            )
        },
        exitTransition = {
            androidx.compose.animation.slideOutHorizontally(
                targetOffsetX = { -it / 4 },
                animationSpec = pushSpec,
            )
        },
        popEnterTransition = {
            androidx.compose.animation.slideInHorizontally(
                initialOffsetX = { -it / 4 },
                animationSpec = pushSpec,
            )
        },
        popExitTransition = {
            androidx.compose.animation.slideOutHorizontally(
                targetOffsetX = { it },
                animationSpec = pushSpec,
            )
        },
    ) {
        composable(SettingsRoutes.Main) {
            SettingsMainContent(
                onNavigateToSchema = { navController.navigate(SettingsRoutes.Schema) },
                onNavigateToMarket = { navController.navigate(SettingsRoutes.Market) },
                onNavigateToTheme = { navController.navigate(SettingsRoutes.Theme) },
                onNavigateToFont = { navController.navigate(SettingsRoutes.Font) },
                onNavigateToKeyEffect = { navController.navigate(SettingsRoutes.KeyEffect) },
                onNavigateToLayoutDisplay = { navController.navigate(SettingsRoutes.LayoutDisplay) },
                onNavigateToLanguageSwitchTable = { navController.navigate(SettingsRoutes.LanguageSwitchTable) },
                onNavigateToDictionary = { navController.navigate(SettingsRoutes.Dictionary) },
                onNavigateToPlugins = { navController.navigate(SettingsRoutes.Plugins) },
                onNavigateToModelLocal = { navController.navigate(SettingsRoutes.ModelLocal) },
                onNavigateToSmartPrediction = { navController.navigate(SettingsRoutes.SmartPrediction) },
                onNavigateToCorrection = { navController.navigate(SettingsRoutes.Correction) },
                onNavigateToFuzzyPinyin = { navController.navigate(SettingsRoutes.FuzzyPinyin) },
        onNavigateToGrammarModel = { navController.navigate(SettingsRoutes.GrammarModel) },
                onNavigateToSpeechToText = { navController.navigate(SettingsRoutes.SpeechToText) },
                onNavigateToAbout = { navController.navigate(SettingsRoutes.About) },
                onNavigateToClipboard = { navController.navigate(SettingsRoutes.Clipboard) },
                onNavigateToDeviceLink = { navController.navigate(SettingsRoutes.DeviceLink) },
                onNavigateToBackup = { navController.navigate(SettingsRoutes.Backup) }
            )
        }
        composable(SettingsRoutes.Schema) {
            SchemaSettingsContent(
                onBack = {
                    if (initialRoute == "schema") {
                        navController.navigate(SettingsRoutes.Main) {
                            popUpTo(SettingsRoutes.Main) { inclusive = true }
                        }
                    } else {
                        navController.popBackStack()
                    }
                    onWizardBack()
                },
                onNavigateToMarket = { navController.navigate(SettingsRoutes.Market) },
                onNavigateToRimeFileBrowser = { navController.navigate(SettingsRoutes.RimeFileBrowser) },
                onNavigateToSchemaDictBrowser = { navController.navigate(SettingsRoutes.SchemaDictBrowser) },
                onNavigateToImported = { navController.navigate(SettingsRoutes.SchemaImported) },
            )
        }
        composable(SettingsRoutes.Market) {
            MarketHubContent(
                onBack = { navController.popBackStack() },
                onNavigateToDetail = { schemeId ->
                    navController.navigate("schema_market_detail/$schemeId")
                },
                onNavigateToModelDetail = { modelId ->
                    navController.navigate("model_market_detail/$modelId")
                },
                onNavigateToPluginDetail = { pluginId ->
                    navController.navigate("plugin_market_detail/$pluginId")
                },
                onNavigateToLayoutDetail = { layoutId ->
                    navController.navigate("layout_market_detail/$layoutId")
                },
                onNavigateToLocal = { navController.navigate(SettingsRoutes.SchemaLocal) },
                onNavigateToModelLocal = { navController.navigate(SettingsRoutes.ModelLocal) },
            )
        }
        composable(SettingsRoutes.SchemaLocal) {
            SchemaLocalContent(
                onBack = { navController.popBackStack() },
            )
        }
        composable(SettingsRoutes.SchemaImported) {
            SchemaLocalContent(
                onBack = { navController.popBackStack() },
                title = tr(R.string.s_yidaoru),
                showRestoreDeployment = true,
            )
        }
        composable(SettingsRoutes.ModelLocal) {
            ModelLocalContent(
                onBack = { navController.popBackStack() },
            )
        }
        composable(
            route = SettingsRoutes.SchemaMarketDetail,
            arguments = listOf(navArgument("schemeId") { type = NavType.StringType }),
        ) { backStackEntry ->
            val schemeId = backStackEntry.arguments?.getString("schemeId") ?: return@composable
            MarketSchemeDetailContent(
                schemeId = schemeId,
                onBack = { navController.popBackStack() },
            )
        }
        composable(
            route = SettingsRoutes.ModelMarketDetail,
            arguments = listOf(navArgument("modelId") { type = NavType.StringType }),
        ) { backStackEntry ->
            val modelId = backStackEntry.arguments?.getString("modelId") ?: return@composable
            MarketModelDetailContent(
                modelId = modelId,
                onBack = { navController.popBackStack() },
            )
        }
        composable(
            route = SettingsRoutes.PluginMarketDetail,
            arguments = listOf(navArgument("pluginId") { type = NavType.StringType }),
        ) { backStackEntry ->
            val pluginId = backStackEntry.arguments?.getString("pluginId") ?: return@composable
            PluginMarketDetailContent(
                pluginId = pluginId,
                onBack = { navController.popBackStack() },
            )
        }
        composable(
            route = SettingsRoutes.LayoutMarketDetail,
            arguments = listOf(navArgument("layoutId") { type = NavType.StringType }),
        ) { backStackEntry ->
            val layoutId = backStackEntry.arguments?.getString("layoutId") ?: return@composable
            LayoutMarketDetailContent(
                layoutId = layoutId,
                onBack = { navController.popBackStack() },
            )
        }
        composable(SettingsRoutes.Theme) {
            ThemeSettingsContent(
                onBack = { navController.popBackStack() },
                onNavigateToEditor = { navController.navigate(SettingsRoutes.ThemeEditor) },
                onThemeChanged = onThemeChanged
            )
        }
        composable(SettingsRoutes.ThemeEditor) {
            ThemeEditorContent(
                onBack = { navController.popBackStack() },
                onThemeChanged = onThemeChanged
            )
        }
        composable(SettingsRoutes.Plugins) {
            PluginsSettingsContent(
                onBack = { navController.popBackStack() },
                onNavigateToPluginSettings = { pluginId ->
                    navController.navigate("${SettingsRoutes.PluginSettings}/$pluginId")
                },
                onNavigateToPluginMarketDetail = { pluginId ->
                    navController.navigate("plugin_market_detail/$pluginId")
                },
                onNavigateToSpeechToText = { navController.navigate(SettingsRoutes.SpeechToText) },
                onNavigateToClipboardSync = { navController.navigate(SettingsRoutes.ClipboardSync) },
                onNavigateToBackup = { navController.navigate(SettingsRoutes.Backup) }
            )
        }
        composable(
            route = "${SettingsRoutes.PluginSettings}/{pluginId}",
            arguments = listOf(navArgument("pluginId") { type = NavType.StringType })
        ) { backStackEntry ->
            val pluginId = backStackEntry.arguments?.getString("pluginId")
            PluginSettingsContent(
                pluginId = pluginId ?: "",
                onBack = { navController.popBackStack() }
            )
        }
        composable(SettingsRoutes.Font) {
            FontSettingsContent(
                onBack = {
                    navController.popBackStack()
                    onThemeChanged()
                }
            )
        }
        composable(SettingsRoutes.KeyEffect) {
            KeyEffectSettingsContent(
                onBack = { navController.popBackStack() }
            )
        }
        composable(SettingsRoutes.LayoutDisplay) {
            LayoutDisplaySettingsContent(
                onBack = { navController.popBackStack() },
            )
        }
        composable(SettingsRoutes.LanguageSwitchTable) {
            LanguageSwitchTableScreen(onBack = { navController.popBackStack() })
        }
        composable(SettingsRoutes.SmartPrediction) {
            SmartPredictionSettingsContent(
                onBack = { navController.popBackStack() },
                onNavigateToModelManagement = { navController.navigate(SettingsRoutes.ModelLocal) },
                onNavigateToModelDetail = { modelId ->
                    navController.navigate("model_market_detail/$modelId")
                },
                onNavigateToLearningData = { navController.navigate(SettingsRoutes.UserLearningData) },
                onNavigateToUserDict = { navController.navigate(SettingsRoutes.DictionaryUserDict) }
            )
        }
        composable(SettingsRoutes.UserLearningData) {
            UserLearningDataContent(onBack = { navController.popBackStack() })
        }
        composable(SettingsRoutes.Correction) {
            CorrectionSettingsContent(
                onBack = { navController.popBackStack() }
            )
        }
        composable(SettingsRoutes.FuzzyPinyin) {
            FuzzyPinyinSettingsContent(
                onBack = { navController.popBackStack() }
            )
        }
        composable(SettingsRoutes.GrammarModel) {
            GrammarModelSettingsContent(
                onBack = { navController.popBackStack() },
                onEditParams = { language ->
                    navController.navigate(SettingsRoutes.grammarParams(language))
                },
            )
        }
        composable(SettingsRoutes.GrammarParams) { entry ->
            val language = entry.arguments?.getString("language").orEmpty()
            GrammarParamsScreen(
                language = language,
                isActive = language == GramPreferences.activeLanguage(LocalContext.current),
                onBack = { navController.popBackStack() },
            )
        }
        composable(SettingsRoutes.SpeechToText) {
            SpeechToTextSettingsContent(
                onBack = { navController.popBackStack() },
                onNavigateToPluginSettings = { pluginId ->
                    navController.navigate("${SettingsRoutes.PluginSettings}/$pluginId")
                },
                onNavigateToPlugins = { navController.navigate(SettingsRoutes.Plugins) },
                onNavigateToModelMarket = { navController.navigate(SettingsRoutes.MarketModel) }
            )
        }
        composable(SettingsRoutes.Dictionary) {
            DictionaryHubContent(
                onNavigateToUserDict = { navController.navigate(SettingsRoutes.DictionaryUserDict) },
                onNavigateToCustomPhrase = { navController.navigate(SettingsRoutes.DictionaryCustomPhrase) },
                onNavigateToImported = { navController.navigate(SettingsRoutes.DictionaryImported) },
                onBack = { navController.popBackStack() }
            )
        }
        composable(SettingsRoutes.DictionaryUserDict) {
            UserDictContent(onBack = { navController.popBackStack() })
        }
        composable(SettingsRoutes.DictionaryCustomPhrase) {
            CustomPhraseSettingsContent(onBack = { navController.popBackStack() })
        }
        composable(SettingsRoutes.DictionaryImported) {
            ImportedDictContent(onBack = { navController.popBackStack() })
        }
        composable(SettingsRoutes.SchemaDictBrowser) {
            SchemaDictBrowserContent(
                onBack = { navController.popBackStack() }
            )
        }
        composable(SettingsRoutes.RimeFileBrowser) {
            RimeFileBrowserContent(
                onBack = { navController.popBackStack() }
            )
        }
        composable(SettingsRoutes.Clipboard) {
            ClipboardSettingsContent(
                onBack = { navController.popBackStack() },
                onNavigateToClipboardSync = { navController.navigate(SettingsRoutes.ClipboardSync) }
            )
        }
        composable(SettingsRoutes.ClipboardSync) {
            ClipboardSyncSettingsContent(
                onBack = { navController.popBackStack() },
                onNavigateToMarket = { navController.navigate(SettingsRoutes.MarketPlugins) },
                onNavigateToDeviceLink = { navController.navigate(SettingsRoutes.DeviceLink) }
            )
        }
        composable(SettingsRoutes.DeviceLink) {
            DeviceLinkSettingsContent(
                onBack = { navController.popBackStack() }
            )
        }
        composable(SettingsRoutes.Backup) {
            StorageOverviewContent(
                onBack = { navController.popBackStack() },
                onConfig = { navController.navigate(SettingsRoutes.ObjectStorage) },
                onClipboardSync = { navController.navigate(SettingsRoutes.ObjectStorageClipboard) },
                onRecords = { navController.navigate(SettingsRoutes.ObjectStorageRecords) },
                onLocal = { navController.navigate(SettingsRoutes.LocalBackup) },
                onPluginBackup = { navController.navigate(SettingsRoutes.PluginBackup) },
            )
        }
        composable(SettingsRoutes.ObjectStorage) {
            ObjectStorageSettingsContent(onBack = { navController.popBackStack() })
        }
        composable(SettingsRoutes.ObjectStorageClipboard) {
            ObjectStorageClipboardContent(
                onBack = { navController.popBackStack() },
                onConfig = { navController.navigate(SettingsRoutes.ObjectStorage) },
                onPluginSync = { navController.navigate(SettingsRoutes.ClipboardSync) },
            )
        }
        composable(SettingsRoutes.ObjectStorageRecords) {
            ObjectStorageBackupRecordsContent(onBack = { navController.popBackStack() })
        }
        composable(SettingsRoutes.LocalBackup) {
            BackupSettingsContent(
                onBack = { navController.popBackStack() },
                onNavigateToPlugins = { navController.navigate(SettingsRoutes.Plugins) },
                onNavigateToMarket = { navController.navigate(SettingsRoutes.MarketPlugins) },
                onNavigateToPluginSettings = { navController.navigate("${SettingsRoutes.PluginSettings}/$it") },
                localOnly = true,
            )
        }
        composable(SettingsRoutes.PluginBackup) {
            BackupSettingsContent(
                onBack = { navController.popBackStack() },
                onNavigateToPlugins = { navController.navigate(SettingsRoutes.Plugins) },
                onNavigateToMarket = { navController.navigate(SettingsRoutes.MarketPlugins) },
                onNavigateToPluginSettings = { navController.navigate("${SettingsRoutes.PluginSettings}/$it") },
            )
        }
        composable(SettingsRoutes.LegacySync) {
            ClipboardSyncSettingsContent(
                onBack = { navController.popBackStack() },
                onNavigateToMarket = { navController.navigate(SettingsRoutes.MarketPlugins) },
            )
        }
        composable(SettingsRoutes.About) {
            AboutContent(
                onBack = { navController.popBackStack() },
                onNavigateToPrivacy = { navController.navigate(SettingsRoutes.Privacy) },
                onNavigateToLicenses = { navController.navigate(SettingsRoutes.Licenses) },
                onNavigateToLogViewer = { navController.navigate(SettingsRoutes.LogViewer) },
                onNavigateToDeveloper = { navController.navigate(SettingsRoutes.Developer) },
                onNavigateToStorageSpace = { navController.navigate(SettingsRoutes.StorageSpace) },
            )
        }
        composable(SettingsRoutes.Developer) {
            DeveloperContent(
                onBack = { navController.popBackStack() },
                onNavigateToHandwritingCapture = { navController.navigate(SettingsRoutes.HandwritingCapture) },
            )
        }
        composable(SettingsRoutes.StorageSpace) {
            StorageSpaceScreen(
                onBack = { navController.popBackStack() },
                onNavigateToPlugins = { navController.navigate(SettingsRoutes.Plugins) }
            )
        }
        composable(SettingsRoutes.MarketModel) {
            MarketHubContent(
                onBack = { navController.popBackStack() },
                onNavigateToDetail = { schemeId ->
                    navController.navigate("schema_market_detail/$schemeId")
                },
                onNavigateToModelDetail = { modelId ->
                    navController.navigate("model_market_detail/$modelId")
                },
                onNavigateToPluginDetail = { pluginId ->
                    navController.navigate("plugin_market_detail/$pluginId")
                },
                onNavigateToLayoutDetail = { layoutId ->
                    navController.navigate("layout_market_detail/$layoutId")
                },
                onNavigateToLocal = { navController.navigate(SettingsRoutes.SchemaLocal) },
                onNavigateToModelLocal = { navController.navigate(SettingsRoutes.ModelLocal) },
                initialTab = 1,
            )
        }
        composable(SettingsRoutes.MarketPlugins) {
            MarketHubContent(
                onBack = { navController.popBackStack() },
                onNavigateToDetail = { schemeId ->
                    navController.navigate("schema_market_detail/$schemeId")
                },
                onNavigateToModelDetail = { modelId ->
                    navController.navigate("model_market_detail/$modelId")
                },
                onNavigateToPluginDetail = { pluginId ->
                    navController.navigate("plugin_market_detail/$pluginId")
                },
                onNavigateToLayoutDetail = { layoutId ->
                    navController.navigate("layout_market_detail/$layoutId")
                },
                onNavigateToLocal = { navController.navigate(SettingsRoutes.SchemaLocal) },
                onNavigateToModelLocal = { navController.navigate(SettingsRoutes.ModelLocal) },
                initialTab = 2,
            )
        }
        composable(SettingsRoutes.LogViewer) {
            LogViewerScreen(
                onBack = { navController.popBackStack() }
            )
        }
        composable(SettingsRoutes.HandwritingCapture) {
            HandwritingCaptureScreen(
                onBack = { navController.popBackStack() }
            )
        }
        composable(SettingsRoutes.Privacy) {
            PrivacyPolicyContent(
                onBack = { navController.popBackStack() }
            )
        }
        composable(SettingsRoutes.Licenses) {
            LicensesContent(
                onBack = { navController.popBackStack() }
            )
        }
    }
}