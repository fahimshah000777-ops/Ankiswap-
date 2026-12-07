package com.example.ui.study

import com.example.data.ankidroid.AnkiField
import com.example.data.ankidroid.AnkiReviewRating
import com.example.data.ankidroid.AnkiStudyCard

sealed interface StudyUiState {
    data object Loading : StudyUiState
    data class Ready(
        val deckId: Long,
        val deckName: String,
        val card: AnkiStudyCard,
        val orderedFields: List<AnkiField>,
        val currentFieldIndex: Int,
        val remainingDueCount: Int?,
        val cardStartedAtMs: Long,
        val isSubmittingReview: Boolean = false,
        val submittingRating: AnkiReviewRating? = null,
        val submissionError: String? = null,
        val isEditingSheetOpen: Boolean = false,
        val isSavingEdit: Boolean = false,
        val editError: String? = null
    ) : StudyUiState {
        val currentField: AnkiField?
            get() = orderedFields.getOrNull(currentFieldIndex)

        val totalFields: Int
            get() = orderedFields.size

        val canGoPrevious: Boolean
            get() = currentFieldIndex > 0

        val canGoNext: Boolean
            get() = currentFieldIndex < orderedFields.lastIndex
    }

    data class Empty(
        val deckId: Long,
        val deckName: String
    ) : StudyUiState

    data class Error(
        val message: String,
        val deckId: Long? = null,
        val deckName: String? = null
    ) : StudyUiState
}
