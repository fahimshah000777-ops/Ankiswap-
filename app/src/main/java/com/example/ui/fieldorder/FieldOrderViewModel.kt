package com.example.ui.fieldorder

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.ankidroid.AnkiConnectionStatus
import com.example.data.ankidroid.AnkiDeck
import com.example.data.ankidroid.AnkiDroidRepository
import com.example.data.ankidroid.AnkiField
import com.example.data.ankidroid.AnkiFieldMediaParser
import com.example.data.ankidroid.AnkiStudyCard
import com.example.data.preferences.AppPreferencesRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class FieldOrderUiState(
    val isLoading: Boolean = true,
    val decks: List<AnkiDeck> = emptyList(),
    val selectedDeckId: Long? = null,
    val selectedDeckName: String = "",
    val discoveredFields: List<String> = emptyList(),
    val workingOrder: List<String> = emptyList(),
    val hasSavedCustomOrder: Boolean = false,
    val hasUnsavedChanges: Boolean = false,
    val isPreviewMode: Boolean = false,
    val previewCard: AnkiStudyCard? = null,
    val previewFieldIndex: Int = 0,
    val statusBanner: String? = null,
    val errorMessage: String? = null
) {
    val previewFields: List<AnkiField>
        get() {
            val card = previewCard
            return if (card != null) {
                val synthetic = card.orderedFields(workingOrder)
                synthetic.filter { AnkiFieldMediaParser.hasRenderableContent(it.rawValue) }.ifEmpty { synthetic }
            } else {
                workingOrder.mapIndexed { index, name ->
                    AnkiField(
                        index = index,
                        name = name,
                        rawValue = "Sample $name content",
                        displayText = "Sample $name"
                    )
                }
            }
        }
}

class FieldOrderViewModel(
    private val ankiRepository: AnkiDroidRepository,
    private val preferencesRepository: AppPreferencesRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(FieldOrderUiState())
    val uiState: StateFlow<FieldOrderUiState> = _uiState.asStateFlow()

    fun initialize(initialDeckId: Long?, initialDeckName: String?) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, errorMessage = null)
            when (val status = ankiRepository.checkConnection()) {
                is AnkiConnectionStatus.Connected -> Unit
                is AnkiConnectionStatus.NotInstalled -> {
                    _uiState.value = FieldOrderUiState(
                        isLoading = false,
                        errorMessage = "AnkiDroid is not installed on this device. Install AnkiDroid first to customize deck field order."
                    )
                    return@launch
                }
                is AnkiConnectionStatus.PermissionRequired -> {
                    _uiState.value = FieldOrderUiState(
                        isLoading = false,
                        errorMessage = "Grant AnkiDroid database permission on the Home or Decks tab before customizing field order."
                    )
                    return@launch
                }
                is AnkiConnectionStatus.ApiUnavailable -> {
                    _uiState.value = FieldOrderUiState(
                        isLoading = false,
                        errorMessage = status.reason
                    )
                    return@launch
                }
                is AnkiConnectionStatus.Checking -> Unit
            }

            val decksResult = ankiRepository.getDecks()
            decksResult.fold(
                onSuccess = { decks ->
                    val targetDeck = decks.firstOrNull { it.id == initialDeckId }
                        ?: decks.firstOrNull { it.id == preferencesRepository.getSelectedDeckIdOnce() }
                        ?: decks.firstOrNull()

                    if (targetDeck == null) {
                        _uiState.value = FieldOrderUiState(
                            isLoading = false,
                            decks = emptyList(),
                            errorMessage = "No decks found in AnkiDroid."
                        )
                    } else {
                        loadDeckFields(
                            decks = decks,
                            deckId = targetDeck.id,
                            deckName = initialDeckName?.takeIf { targetDeck.id == initialDeckId && it.isNotBlank() }
                                ?: targetDeck.name
                        )
                    }
                },
                onFailure = { throwable ->
                    _uiState.value = FieldOrderUiState(
                        isLoading = false,
                        errorMessage = throwable.localizedMessage ?: "Failed to load decks from AnkiDroid."
                    )
                }
            )
        }
    }

    fun selectDeck(deck: AnkiDeck) {
        viewModelScope.launch {
            loadDeckFields(_uiState.value.decks, deck.id, deck.name)
        }
    }

    private suspend fun loadDeckFields(
        decks: List<AnkiDeck>,
        deckId: Long,
        deckName: String
    ) {
        _uiState.value = _uiState.value.copy(
            isLoading = true,
            decks = decks,
            selectedDeckId = deckId,
            selectedDeckName = deckName,
            statusBanner = null,
            errorMessage = null
        )

        val discovered = ankiRepository.getDeckFieldNames(deckId, deckName)
            .getOrElse { emptyList() }
        val savedOrder = preferencesRepository.getDeckFieldOrderOnce(deckId)
        val mergedOrder = mergeOrder(discovered = discovered, saved = savedOrder)
        val sampleCard = ankiRepository.getDueCards(deckId, limit = 1).getOrNull()?.firstOrNull()

        _uiState.value = FieldOrderUiState(
            isLoading = false,
            decks = decks,
            selectedDeckId = deckId,
            selectedDeckName = deckName,
            discoveredFields = discovered,
            workingOrder = mergedOrder,
            hasSavedCustomOrder = savedOrder.isNotEmpty(),
            hasUnsavedChanges = false,
            isPreviewMode = false,
            previewCard = sampleCard,
            previewFieldIndex = 0,
            errorMessage = if (mergedOrder.isEmpty()) {
                "No fields discovered for \"$deckName\". Add at least one note in AnkiDroid first."
            } else {
                null
            }
        )
    }

    fun moveField(fromIndex: Int, toIndex: Int) {
        val current = _uiState.value
        val list = current.workingOrder.toMutableList()
        if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) return
        val item = list.removeAt(fromIndex)
        list.add(toIndex, item)
        _uiState.value = current.copy(
            workingOrder = list,
            hasUnsavedChanges = true,
            previewFieldIndex = 0,
            statusBanner = null
        )
    }

    fun togglePreviewMode() {
        val current = _uiState.value
        _uiState.value = current.copy(
            isPreviewMode = !current.isPreviewMode,
            previewFieldIndex = 0
        )
    }

    fun nextPreviewField() {
        val current = _uiState.value
        val maxIdx = current.previewFields.lastIndex
        if (current.previewFieldIndex < maxIdx) {
            _uiState.value = current.copy(previewFieldIndex = current.previewFieldIndex + 1)
        }
    }

    fun previousPreviewField() {
        val current = _uiState.value
        if (current.previewFieldIndex > 0) {
            _uiState.value = current.copy(previewFieldIndex = current.previewFieldIndex - 1)
        }
    }

    fun saveOrder() {
        val current = _uiState.value
        val deckId = current.selectedDeckId ?: return
        if (current.workingOrder.isEmpty()) return

        viewModelScope.launch {
            preferencesRepository.saveDeckFieldOrder(deckId, current.workingOrder)
            _uiState.value = _uiState.value.copy(
                hasSavedCustomOrder = true,
                hasUnsavedChanges = false,
                statusBanner = "Saved custom field order for ${current.selectedDeckName}."
            )
        }
    }

    fun resetOrder() {
        val current = _uiState.value
        val deckId = current.selectedDeckId ?: return

        viewModelScope.launch {
            preferencesRepository.resetDeckFieldOrder(deckId)
            val defaultOrder = current.discoveredFields.ifEmpty { current.workingOrder }
            _uiState.value = _uiState.value.copy(
                workingOrder = defaultOrder,
                hasSavedCustomOrder = false,
                hasUnsavedChanges = false,
                previewFieldIndex = 0,
                statusBanner = "Reset to default note-type order for ${current.selectedDeckName}."
            )
        }
    }

    private fun mergeOrder(discovered: List<String>, saved: List<String>): List<String> {
        if (saved.isEmpty()) return discovered
        val result = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        val discoveredSet = discovered.toSet()

        // Keep saved fields that exist in discovered (or all saved if discovered is empty)
        for (field in saved) {
            if ((discoveredSet.isEmpty() || field in discoveredSet) && seen.add(field)) {
                result.add(field)
            }
        }
        // Append newly discovered fields
        for (field in discovered) {
            if (seen.add(field)) {
                result.add(field)
            }
        }
        return result
    }

    class Factory(
        private val ankiRepository: AnkiDroidRepository,
        private val preferencesRepository: AppPreferencesRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return FieldOrderViewModel(ankiRepository, preferencesRepository) as T
        }
    }
}
