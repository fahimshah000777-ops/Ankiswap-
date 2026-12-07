package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.ankidroid.RealAnkiDroidRepository
import com.example.data.preferences.AppPreferencesRepository
import com.example.data.preferences.ThemeMode
import com.example.ui.home.MainViewModel
import com.example.ui.navigation.AnkiSwipeNavGraph
import com.example.ui.theme.AnkiSwipeTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val appContext = applicationContext
            val ankiRepository = remember { RealAnkiDroidRepository(appContext) }
            val prefsRepository = remember { AppPreferencesRepository(appContext) }
            val mainViewModel: MainViewModel = viewModel(
                factory = MainViewModel.Factory(
                    context = appContext,
                    ankiRepository = ankiRepository,
                    preferencesRepository = prefsRepository
                )
            )

            val themeMode by mainViewModel.themeMode.collectAsStateWithLifecycle()
            val hasSeenWelcome by mainViewModel.hasSeenWelcome.collectAsStateWithLifecycle()

            val useDarkTheme = when (themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }

            AnkiSwipeTheme(darkTheme = useDarkTheme) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    val welcomeLoaded = hasSeenWelcome
                    if (welcomeLoaded == null) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator()
                        }
                    } else {
                        AnkiSwipeNavGraph(
                            mainViewModel = mainViewModel,
                            hasSeenWelcome = welcomeLoaded
                        )
                    }
                }
            }
        }
    }
}
