package com.example.ui.navigation

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Style
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Style
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.data.ankidroid.RealAnkiDroidRepository
import com.example.data.preferences.AppPreferencesRepository
import com.example.ui.decks.DecksScreen
import com.example.ui.fieldorder.FieldOrderScreen
import com.example.ui.fieldorder.FieldOrderViewModel
import com.example.ui.home.HomeDashboardScreen
import com.example.ui.home.MainViewModel
import com.example.ui.settings.SettingsScreen
import com.example.ui.study.StudyScreen
import com.example.ui.study.StudyViewModel
import com.example.ui.welcome.WelcomeScreen
import com.ichi2.anki.FlashCardsContract
import com.ichi2.anki.api.AddContentApi

private data class TopTabItem(
    val route: Any,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

@Composable
fun AnkiSwipeNavGraph(
    mainViewModel: MainViewModel,
    hasSeenWelcome: Boolean
) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val uiState by mainViewModel.uiState.collectAsStateWithLifecycle()
    val themeMode by mainViewModel.themeMode.collectAsStateWithLifecycle()
    val hapticsEnabled by mainViewModel.hapticsEnabled.collectAsStateWithLifecycle()
    val showProgressBar by mainViewModel.showFieldProgressBar.collectAsStateWithLifecycle()
    val fullScreenStudyEnabled by mainViewModel.fullScreenStudyEnabled.collectAsStateWithLifecycle()
    val mediaFolderTreeUri by mainViewModel.mediaFolderTreeUri.collectAsStateWithLifecycle()

    val ankiRepository = remember(context) { RealAnkiDroidRepository(context.applicationContext) }
    val preferencesRepository = remember(context) { AppPreferencesRepository(context.applicationContext) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        mainViewModel.refreshConnectionAndDecks()
    }

    val mediaFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { pickedUri ->
        if (pickedUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    pickedUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            mainViewModel.setMediaFolderTreeUri(pickedUri.toString())
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        mainViewModel.refreshConnectionAndDecks()
    }

    val requestAnkiPermission = {
        permissionLauncher.launch(FlashCardsContract.READ_WRITE_PERMISSION)
    }

    val openAppSettings = {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        )
        context.startActivity(intent)
    }

    val installAnkiDroid = {
        val playIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://play.google.com/store/apps/details?id=com.ichi2.anki")
        )
        context.startActivity(playIntent)
    }

    val openAnkiDroid = {
        val pkg = AddContentApi.getAnkiDroidPackageName(context) ?: "com.ichi2.anki"
        val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)
        if (launchIntent != null) {
            context.startActivity(launchIntent)
        } else {
            installAnkiDroid()
        }
    }

    val startDestination: Any = if (hasSeenWelcome) DashboardRoute else WelcomeRoute
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination

    val topTabs = remember {
        listOf(
            TopTabItem(DashboardRoute, "Home", Icons.Rounded.Home, Icons.Outlined.Home),
            TopTabItem(DecksRoute, "Decks", Icons.Rounded.Style, Icons.Outlined.Style),
            TopTabItem(FieldOrderRoute(), "Order", Icons.Rounded.Tune, Icons.Outlined.Tune),
            TopTabItem(SettingsRoute, "Settings", Icons.Rounded.Settings, Icons.Outlined.Settings)
        )
    }

    val showTopLevelChrome = currentDestination?.let { dest ->
        dest.hasRoute<DashboardRoute>() ||
            dest.hasRoute<DecksRoute>() ||
            dest.hasRoute<SettingsRoute>()
    } ?: false

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                if (showTopLevelChrome && !useNavigationRail) {
                    NavigationBar(
                        windowInsets = WindowInsets.navigationBars,
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        topTabs.forEach { tab ->
                            val selected = currentDestination.hierarchy.any {
                                when (tab.route) {
                                    is DashboardRoute -> it.hasRoute<DashboardRoute>()
                                    is DecksRoute -> it.hasRoute<DecksRoute>()
                                    is FieldOrderRoute -> it.hasRoute<FieldOrderRoute>()
                                    is SettingsRoute -> it.hasRoute<SettingsRoute>()
                                    else -> false
                                }
                            } == true

                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    val targetRoute = if (tab.route is FieldOrderRoute) {
                                        FieldOrderRoute(
                                            deckId = uiState.selectedDeck?.id,
                                            deckName = uiState.selectedDeck?.name
                                        )
                                    } else {
                                        tab.route
                                    }
                                    navController.navigate(targetRoute) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) }
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (showTopLevelChrome && useNavigationRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        topTabs.forEach { tab ->
                            val selected = currentDestination.hierarchy.any {
                                when (tab.route) {
                                    is DashboardRoute -> it.hasRoute<DashboardRoute>()
                                    is DecksRoute -> it.hasRoute<DecksRoute>()
                                    is FieldOrderRoute -> it.hasRoute<FieldOrderRoute>()
                                    is SettingsRoute -> it.hasRoute<SettingsRoute>()
                                    else -> false
                                }
                            } == true

                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    val targetRoute = if (tab.route is FieldOrderRoute) {
                                        FieldOrderRoute(
                                            deckId = uiState.selectedDeck?.id,
                                            deckName = uiState.selectedDeck?.name
                                        )
                                    } else {
                                        tab.route
                                    }
                                    navController.navigate(targetRoute) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) }
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                    NavHost(
                        navController = navController,
                        startDestination = startDestination,
                        enterTransition = {
                            fadeIn(animationSpec = tween(durationMillis = 130, easing = FastOutSlowInEasing))
                        },
                        exitTransition = {
                            fadeOut(animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing))
                        },
                        popEnterTransition = {
                            fadeIn(animationSpec = tween(durationMillis = 130, easing = FastOutSlowInEasing))
                        },
                        popExitTransition = {
                            fadeOut(animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing))
                        }
                    ) {
                        composable<WelcomeRoute> {
                            WelcomeScreen(
                                onGetStarted = {
                                    mainViewModel.markWelcomeSeen()
                                    navController.navigate(DashboardRoute) {
                                        popUpTo<WelcomeRoute> { inclusive = true }
                                        launchSingleTop = true
                                    }
                                }
                            )
                        }

                        composable<DashboardRoute> {
                            HomeDashboardScreen(
                                uiState = uiState,
                                onRequestPermission = requestAnkiPermission,
                                onOpenAppSettings = openAppSettings,
                                onInstallAnkiDroid = installAnkiDroid,
                                onOpenAnkiDroid = openAnkiDroid,
                                onRefresh = mainViewModel::refreshConnectionAndDecks,
                                onStartStudy = { deck ->
                                    mainViewModel.selectDeck(deck)
                                    navController.navigate(StudyRoute(deck.id, deck.name))
                                },
                                onOpenFieldOrder = { deckId, deckName ->
                                    navController.navigate(FieldOrderRoute(deckId, deckName))
                                },
                                onOpenAllDecks = {
                                    navController.navigate(DecksRoute) {
                                        launchSingleTop = true
                                    }
                                },
                                onSyncWidget = mainViewModel::syncWidgetNow
                            )
                        }

                        composable<DecksRoute> {
                            DecksScreen(
                                uiState = uiState,
                                onSearchQueryChange = mainViewModel::updateSearchQuery,
                                onRefresh = mainViewModel::refreshConnectionAndDecks,
                                onSelectAndStudy = { deck ->
                                    mainViewModel.selectDeck(deck)
                                    navController.navigate(StudyRoute(deck.id, deck.name))
                                },
                                onSelectDeckOnly = { deck ->
                                    mainViewModel.selectDeck(deck)
                                },
                                onCustomizeFieldOrder = { deck ->
                                    mainViewModel.selectDeck(deck)
                                    navController.navigate(FieldOrderRoute(deck.id, deck.name))
                                },
                                onRequestPermission = requestAnkiPermission,
                                onOpenAppSettings = openAppSettings,
                                onInstallAnkiDroid = installAnkiDroid,
                                onOpenAnkiDroid = openAnkiDroid
                            )
                        }

                        composable<StudyRoute> { backStackEntry ->
                            val args = backStackEntry.toRoute<StudyRoute>()
                            val studyViewModel: StudyViewModel = viewModel(
                                factory = StudyViewModel.Factory(
                                    ankiRepository = ankiRepository,
                                    preferencesRepository = preferencesRepository,
                                    appContext = context.applicationContext
                                )
                            )
                            StudyScreen(
                                deckId = args.deckId,
                                deckName = args.deckName,
                                viewModel = studyViewModel,
                                onNavigateBack = { navController.popBackStack() },
                                onOpenFieldOrder = { deckId, deckName ->
                                    navController.navigate(FieldOrderRoute(deckId, deckName))
                                }
                            )
                        }

                        composable<FieldOrderRoute> { backStackEntry ->
                            val args = backStackEntry.toRoute<FieldOrderRoute>()
                            val fieldOrderViewModel: FieldOrderViewModel = viewModel(
                                factory = FieldOrderViewModel.Factory(
                                    ankiRepository = ankiRepository,
                                    preferencesRepository = preferencesRepository
                                )
                            )
                            FieldOrderScreen(
                                initialDeckId = args.deckId,
                                initialDeckName = args.deckName,
                                viewModel = fieldOrderViewModel,
                                onNavigateBack = { navController.popBackStack() }
                            )
                        }

                        composable<SettingsRoute> {
                            SettingsScreen(
                                themeMode = themeMode,
                                hapticsEnabled = hapticsEnabled,
                                showFieldProgressBar = showProgressBar,
                                fullScreenStudyEnabled = fullScreenStudyEnabled,
                                mediaFolderTreeUri = mediaFolderTreeUri,
                                connectionStatus = uiState.connectionStatus,
                                widgetSyncMessage = uiState.widgetSyncMessage,
                                onThemeModeChange = mainViewModel::setThemeMode,
                                onHapticsChange = mainViewModel::setHapticsEnabled,
                                onShowProgressBarChange = mainViewModel::setShowFieldProgressBar,
                                onFullScreenStudyChange = mainViewModel::setFullScreenStudyEnabled,
                                onPickMediaFolder = {
                                    mediaFolderLauncher.launch(
                                        com.example.ui.study.components.MediaStoragePermissions.buildAnkiMediaInitialUri()
                                    )
                                },
                                onClearMediaFolder = {
                                    mainViewModel.setMediaFolderTreeUri(null)
                                },
                                onRefreshConnection = mainViewModel::refreshConnectionAndDecks,
                                onOpenAnkiDroid = openAnkiDroid,
                                onSyncWidget = mainViewModel::syncWidgetNow,
                                onViewWelcomeGuide = {
                                    navController.navigate(WelcomeRoute)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
