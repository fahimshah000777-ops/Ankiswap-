package com.example.ui.study

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.ankidroid.AnkiDroidRepository
import com.example.data.ankidroid.AnkiFieldMediaParser
import com.example.data.ankidroid.AnkiReviewRating
import com.example.data.ankidroid.AnkiStudyCard
import com.example.data.ankidroid.NoteUpdateResult
import com.example.data.ankidroid.ReviewSubmissionResult
import com.example.data.preferences.AppPreferencesRepository
import com.example.widget.AnkiSwipeWidgetSynchronizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class StudyViewModel(
    private val ankiRepository: AnkiDroidRepository,
    private val preferencesRepository: AppPreferencesRepository,
    private val appContext: Context? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow<StudyUiState>(StudyUiState.Loading)
    val uiState: StateFlow<StudyUiState> = _uiState.asStateFlow()

    val hapticsEnabled: StateFlow<Boolean> = preferencesRepository.hapticsEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val showFieldProgressBar: StateFlow<Boolean> = preferencesRepository.showFieldProgressBar
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val mediaFolderTreeUri: StateFlow<String?> = preferencesRepository.mediaFolderTreeUri
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _isFullScreen = MutableStateFlow(false)
    val isFullScreen: StateFlow<Boolean> = _isFullScreen.asStateFlow()

    private var hasInitializedFullScreen = false
    private var activeDeckId: Long? = null
    private var activeDeckName: String = ""
    private var inFlightSubmissionCardKey: String? = null

    fun toggleFullScreen() {
        hasInitializedFullScreen = true
        _isFullScreen.value = !_isFullScreen.value
    }

    fun setFullScreen(enabled: Boolean) {
        hasInitializedFullScreen = true
        _isFullScreen.value = enabled
    }

    fun setMediaFolderTreeUri(uriString: String?) {
        viewModelScope.launch {
            preferencesRepository.setMediaFolderTreeUri(uriString)
        }
    }

    fun loadDeckStudySession(deckId: Long, deckName: String) {
        activeDeckId = deckId
        activeDeckName = deckName
        viewModelScope.launch {
            if (!hasInitializedFullScreen) {
                hasInitializedFullScreen = true
                _isFullScreen.value = preferencesRepository.fullScreenStudyEnabled.first()
            }
            _uiState.value = StudyUiState.Loading
            fetchNextCardInternal(deckId, deckName)
        }
    }

    fun reloadCurrentDeck() {
        val id = activeDeckId ?: return
        loadDeckStudySession(id, activeDeckName)
    }

    private suspend fun fetchNextCardInternal(deckId: Long, deckName: String) {
        val decksResult = ankiRepository.getDecks()
        val matchingDeck = decksResult.getOrNull()?.firstOrNull { it.id == deckId }
        val resolvedName = matchingDeck?.name ?: deckName.ifBlank { "Deck $deckId" }
        val remainingDue = matchingDeck?.totalDue

        val cardResult = ankiRepository.getNextDueCard(deckId)
        cardResult.fold(
            onSuccess = { card ->
                if (card == null) {
                    _uiState.value = StudyUiState.Empty(deckId = deckId, deckName = resolvedName)
                    syncWidget(deckId, resolvedName, null, emptyList(), 0)
                } else {
                    val customOrder = preferencesRepository.getDeckFieldOrderOnce(deckId)
                    val ordered = resolveDisplayFields(card, customOrder)
                    _uiState.value = StudyUiState.Ready(
                        deckId = deckId,
                        deckName = resolvedName,
                        card = card,
                        orderedFields = ordered,
                        currentFieldIndex = 0,
                        remainingDueCount = remainingDue,
                        cardStartedAtMs = System.currentTimeMillis()
                    )
                    syncWidget(deckId, resolvedName, card, ordered, 0)
                }
            },
            onFailure = { throwable ->
                _uiState.value = StudyUiState.Error(
                    message = throwable.localizedMessage ?: "Failed to load due cards from AnkiDroid.",
                    deckId = deckId,
                    deckName = resolvedName
                )
            }
        )
    }

    /**
     * Advances to the next field (swipe left / Next button).
     * NEVER submits an AnkiDroid review.
     */
    fun nextField() {
        val current = _uiState.value as? StudyUiState.Ready ?: return
        if (!current.canGoNext) return
        val nextIdx = current.currentFieldIndex + 1
        _uiState.value = current.copy(
            currentFieldIndex = nextIdx,
            submissionError = null
        )
        syncWidget(current.deckId, current.deckName, current.card, current.orderedFields, nextIdx)
    }

    /**
     * Returns to the previous field (swipe right / Previous button).
     * NEVER submits an AnkiDroid review.
     */
    fun previousField() {
        val current = _uiState.value as? StudyUiState.Ready ?: return
        if (!current.canGoPrevious) return
        val prevIdx = current.currentFieldIndex - 1
        _uiState.value = current.copy(
            currentFieldIndex = prevIdx,
            submissionError = null
        )
        syncWidget(current.deckId, current.deckName, current.card, current.orderedFields, prevIdx)
    }

    fun jumpToField(index: Int) {
        val current = _uiState.value as? StudyUiState.Ready ?: return
        if (index in current.orderedFields.indices) {
            _uiState.value = current.copy(currentFieldIndex = index)
        }
    }

    fun submitReview(rating: AnkiReviewRating) {
        val current = _uiState.value as? StudyUiState.Ready ?: return
        val cardKey = "${current.card.noteId}_${current.card.cardOrd}"
        if (current.isSubmittingReview || inFlightSubmissionCardKey == cardKey) return

        inFlightSubmissionCardKey = cardKey
        _uiState.value = current.copy(
            isSubmittingReview = true,
            submittingRating = rating,
            submissionError = null
        )

        val timeTakenMs = (System.currentTimeMillis() - current.cardStartedAtMs).coerceAtLeast(500L)
        viewModelScope.launch {
            try {
                when (val result = ankiRepository.submitReview(current.card, rating, timeTakenMs)) {
                    is ReviewSubmissionResult.Success -> {
                        fetchNextCardInternal(current.deckId, current.deckName)
                    }
                    is ReviewSubmissionResult.Failure -> {
                        val latest = _uiState.value as? StudyUiState.Ready
                        if (latest != null && "${latest.card.noteId}_${latest.card.cardOrd}" == cardKey) {
                            _uiState.value = latest.copy(
                                isSubmittingReview = false,
                                submittingRating = null,
                                submissionError = result.message
                            )
                        }
                    }
                }
            } finally {
                if (inFlightSubmissionCardKey == cardKey) {
                    inFlightSubmissionCardKey = null
                }
            }
        }
    }

    fun openEditSheet() {
        val current = _uiState.value as? StudyUiState.Ready ?: return
        _uiState.value = current.copy(
            isEditingSheetOpen = true,
            editError = null
        )
    }

    fun closeEditSheet() {
        val current = _uiState.value as? StudyUiState.Ready ?: return
        if (current.isSavingEdit) return
        _uiState.value = current.copy(
            isEditingSheetOpen = false,
            editError = null
        )
    }

    fun saveNoteEdits(updatedRawFields: List<String>) {
        val current = _uiState.value as? StudyUiState.Ready ?: return
        if (current.isSavingEdit) return

        _uiState.value = current.copy(
            isSavingEdit = true,
            editError = null
        )

        viewModelScope.launch {
            when (val updateResult = ankiRepository.updateNoteFields(current.card.noteId, updatedRawFields)) {
                is NoteUpdateResult.Success -> {
                    val refreshed = ankiRepository.getCardForNote(
                        noteId = current.card.noteId,
                        cardOrd = current.card.cardOrd,
                        deckId = current.deckId,
                        buttonCount = current.card.buttonCount,
                        againInterval = current.card.againInterval,
                        goodInterval = current.card.goodInterval
                    ).getOrNull() ?: current.card

                    val customOrder = preferencesRepository.getDeckFieldOrderOnce(current.deckId)
                    val ordered = resolveDisplayFields(refreshed, customOrder)
                    val safeIndex = current.currentFieldIndex.coerceIn(0, ordered.lastIndex.coerceAtLeast(0))

                    _uiState.value = current.copy(
                        card = refreshed,
                        orderedFields = ordered,
                        currentFieldIndex = safeIndex,
                        isEditingSheetOpen = false,
                        isSavingEdit = false,
                        editError = null
                    )
                    syncWidget(current.deckId, current.deckName, refreshed, ordered, safeIndex)
                }

                is NoteUpdateResult.Failure -> {
                    _uiState.value = current.copy(
                        isSavingEdit = false,
                        editError = updateResult.message
                    )
                }
            }
        }
    }

    fun refreshFieldOrder() {
        val current = _uiState.value as? StudyUiState.Ready ?: return
        viewModelScope.launch {
            val customOrder = preferencesRepository.getDeckFieldOrderOnce(current.deckId)
            val ordered = resolveDisplayFields(current.card, customOrder)
            val safeIdx = current.currentFieldIndex.coerceIn(0, ordered.lastIndex.coerceAtLeast(0))
            _uiState.value = current.copy(
                orderedFields = ordered,
                currentFieldIndex = safeIdx
            )
            syncWidget(current.deckId, current.deckName, current.card, ordered, safeIdx)
        }
    }

    private fun syncWidget(
        deckId: Long,
        deckName: String,
        card: AnkiStudyCard?,
        orderedFields: List<com.example.data.ankidroid.AnkiField>,
        fieldIndex: Int
    ) {
        val ctx = appContext ?: return
        viewModelScope.launch {
            AnkiSwipeWidgetSynchronizer.pushCardFromApp(
                context = ctx,
                deckId = deckId,
                deckName = deckName,
                card = card,
                orderedFields = orderedFields,
                fieldIndex = fieldIndex
            )
        }
    }

    private fun resolveDisplayFields(
        card: AnkiStudyCard,
        customOrder: List<String>
    ) = card.orderedFields(customOrder).let { ordered ->
        val nonEmpty = ordered.filter { AnkiFieldMediaParser.hasRenderableContent(it.rawValue) }
        nonEmpty.ifEmpty { ordered }
    }

    class Factory(
        private val ankiRepository: AnkiDroidRepository,
        private val preferencesRepository: AppPreferencesRepository,
        private val appContext: Context? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return StudyViewModel(ankiRepository, preferencesRepository, appContext) as T
        }
    }
}
