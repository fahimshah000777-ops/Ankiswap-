package com.example.ui.home

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.ankidroid.AnkiConnectionStatus
import com.example.data.ankidroid.AnkiDeck
import com.example.data.ankidroid.AnkiDroidRepository
import com.example.data.preferences.AppPreferencesRepository
import com.example.data.preferences.ThemeMode
import com.example.widget.AnkiSwipeWidgetSynchronizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class MainDashboardUiState(
    val connectionStatus: AnkiConnectionStatus = AnkiConnectionStatus.Checking,
    val decks: List<AnkiDeck> = emptyList(),
    val isLoadingDecks: Boolean = false,
    val decksError: String? = null,
    val selectedDeckId: Long? = null,
    val selectedDeckName: String? = null,
    val searchQuery: String = "",
    val widgetSyncMessage: String? = null
) {
    val selectedDeck: AnkiDeck?
        get() = decks.firstOrNull { it.id == selectedDeckId }
            ?: decks.firstOrNull()

    val totalDueCount: Int
        get() = decks.sumOf { it.totalDue }

    val filteredDecks: List<AnkiDeck>
        get() = if (searchQuery.isBlank()) {
            decks
        } else {
            decks.filter { it.name.contains(searchQuery.trim(), ignoreCase = true) }
        }
}

class MainViewModel(
    private val appContext: Context,
    private val ankiRepository: AnkiDroidRepository,
    private val preferencesRepository: AppPreferencesRepository
) : ViewModel() {

    private val _connectionStatus = MutableStateFlow<AnkiConnectionStatus>(AnkiConnectionStatus.Checking)
    private val _decks = MutableStateFlow<List<AnkiDeck>>(emptyList())
    private val _isLoadingDecks = MutableStateFlow(false)
    private val _decksError = MutableStateFlow<String?>(null)
    private val _searchQuery = MutableStateFlow("")
    private val _widgetSyncMessage = MutableStateFlow<String?>(null)
    private val refreshMutex = Mutex()

    val themeMode: StateFlow<ThemeMode> = preferencesRepository.themeMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ThemeMode.SYSTEM)

    val hapticsEnabled: StateFlow<Boolean> = preferencesRepository.hapticsEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val showFieldProgressBar: StateFlow<Boolean> = preferencesRepository.showFieldProgressBar
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val fullScreenStudyEnabled: StateFlow<Boolean> = preferencesRepository.fullScreenStudyEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val mediaFolderTreeUri: StateFlow<String?> = preferencesRepository.mediaFolderTreeUri
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val hasSeenWelcome: StateFlow<Boolean?> = preferencesRepository.hasSeenWelcome
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val uiState: StateFlow<MainDashboardUiState> = combine(
        _connectionStatus,
        _decks,
        _isLoadingDecks,
        _decksError,
        preferencesRepository.selectedDeckId,
        preferencesRepository.selectedDeckName,
        _searchQuery,
        _widgetSyncMessage
    ) { values ->
        val conn = values[0] as AnkiConnectionStatus
        @Suppress("UNCHECKED_CAST")
        val decks = values[1] as List<AnkiDeck>
        val loading = values[2] as Boolean
        val error = values[3] as String?
        val deckId = values[4] as Long?
        val deckName = values[5] as String?
        val query = values[6] as String
        val widgetMsg = values[7] as String?

        MainDashboardUiState(
            connectionStatus = conn,
            decks = decks,
            isLoadingDecks = loading,
            decksError = error,
            selectedDeckId = deckId,
            selectedDeckName = deckName,
            searchQuery = query,
            widgetSyncMessage = widgetMsg
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MainDashboardUiState()
    )

    init {
        refreshConnectionAndDecks()
    }

    fun refreshConnectionAndDecks() {
        viewModelScope.launch {
            if (refreshMutex.isLocked) return@launch
            refreshMutex.withLock {
                _connectionStatus.value = AnkiConnectionStatus.Checking
                val status = ankiRepository.checkConnection()
                _connectionStatus.value = status
                if (status is AnkiConnectionStatus.Connected) {
                    loadDecksInternal()
                } else {
                    _decks.value = emptyList()
                    _isLoadingDecks.value = false
                }
            }
        }
    }

    private suspend fun loadDecksInternal() {
        _isLoadingDecks.value = true
        _decksError.value = null
        ankiRepository.getDecks().fold(
            onSuccess = { loaded ->
                _decks.value = loaded
                _isLoadingDecks.value = false
                val savedId = preferencesRepository.getSelectedDeckIdOnce()
                val validSelected = loaded.firstOrNull { it.id == savedId } ?: loaded.firstOrNull()
                if (validSelected != null && savedId != validSelected.id) {
                    preferencesRepository.saveSelectedDeck(validSelected.id, validSelected.name)
                }
            },
            onFailure = { throwable ->
                _isLoadingDecks.value = false
                _decksError.value = throwable.localizedMessage ?: "Failed to load decks from AnkiDroid."
            }
        )
    }

    fun selectDeck(deck: AnkiDeck) {
        viewModelScope.launch {
            preferencesRepository.saveSelectedDeck(deck.id, deck.name)
            AnkiSwipeWidgetSynchronizer.refreshFromAnkiDroid(appContext)
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun markWelcomeSeen() {
        viewModelScope.launch {
            preferencesRepository.setHasSeenWelcome(true)
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            preferencesRepository.setThemeMode(mode)
        }
    }

    fun setHapticsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setHapticsEnabled(enabled)
        }
    }

    fun setShowFieldProgressBar(show: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setShowFieldProgressBar(show)
        }
    }

    fun setFullScreenStudyEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setFullScreenStudyEnabled(enabled)
        }
    }

    fun setMediaFolderTreeUri(uriString: String?) {
        viewModelScope.launch {
            preferencesRepository.setMediaFolderTreeUri(uriString)
        }
    }

    fun syncWidgetNow() {
        viewModelScope.launch {
            _widgetSyncMessage.value = "Syncing widget with AnkiDroid..."
            AnkiSwipeWidgetSynchronizer.refreshFromAnkiDroid(appContext)
            _widgetSyncMessage.value = "Home screen widget synchronized."
        }
    }

    fun clearWidgetMessage() {
        _widgetSyncMessage.value = null
    }

    class Factory(
        private val context: Context,
        private val ankiRepository: AnkiDroidRepository,
        private val preferencesRepository: AppPreferencesRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MainViewModel(context.applicationContext, ankiRepository, preferencesRepository) as T
        }
    }
}
