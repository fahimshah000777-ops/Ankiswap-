package com.example.widget

import android.content.Context
import androidx.glance.appwidget.updateAll
import com.example.data.ankidroid.AnkiConnectionStatus
import com.example.data.ankidroid.AnkiDroidRepository
import com.example.data.ankidroid.AnkiField
import com.example.data.ankidroid.AnkiReviewRating
import com.example.data.ankidroid.AnkiStudyCard
import com.example.data.ankidroid.RealAnkiDroidRepository
import com.example.data.ankidroid.ReviewSubmissionResult
import com.example.data.preferences.AppPreferencesRepository
import com.example.data.preferences.WidgetStudySnapshot
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

object AnkiSwipeWidgetSynchronizer {
    private val mutex = Mutex()

    suspend fun refreshFromAnkiDroid(context: Context) = mutex.withLock {
        val appContext = context.applicationContext
        val ankiRepo: AnkiDroidRepository = RealAnkiDroidRepository(appContext)
        val prefsRepo = AppPreferencesRepository(appContext)

        when (val conn = ankiRepo.checkConnection()) {
            is AnkiConnectionStatus.NotInstalled -> {
                prefsRepo.saveWidgetSnapshot(
                    WidgetStudySnapshot(statusMessage = "Install AnkiDroid to study cards here.")
                )
            }
            is AnkiConnectionStatus.PermissionRequired -> {
                prefsRepo.saveWidgetSnapshot(
                    WidgetStudySnapshot(statusMessage = "Open AnkiSwipe to grant AnkiDroid permission.")
                )
            }
            is AnkiConnectionStatus.ApiUnavailable -> {
                prefsRepo.saveWidgetSnapshot(
                    WidgetStudySnapshot(statusMessage = conn.reason)
                )
            }
            is AnkiConnectionStatus.Checking -> Unit
            is AnkiConnectionStatus.Connected -> {
                val decks = ankiRepo.getDecks().getOrNull().orEmpty()
                val savedDeckId = prefsRepo.getSelectedDeckIdOnce()
                val targetDeck = decks.firstOrNull { it.id == savedDeckId } ?: decks.firstOrNull()

                if (targetDeck == null) {
                    prefsRepo.saveWidgetSnapshot(
                        WidgetStudySnapshot(statusMessage = "No AnkiDroid decks available.")
                    )
                } else {
                    if (savedDeckId != targetDeck.id) {
                        prefsRepo.saveSelectedDeck(targetDeck.id, targetDeck.name)
                    }
                    val nextCard = ankiRepo.getNextDueCard(targetDeck.id).getOrNull()
                    if (nextCard == null) {
                        prefsRepo.saveWidgetSnapshot(
                            WidgetStudySnapshot(
                                deckId = targetDeck.id,
                                deckName = targetDeck.name,
                                isCompleted = true,
                                statusMessage = "All caught up in ${targetDeck.name}!"
                            )
                        )
                    } else {
                        val customOrder = prefsRepo.getDeckFieldOrderOnce(targetDeck.id)
                        val ordered = resolveDisplayFields(nextCard, customOrder)
                        val firstField = ordered.firstOrNull()
                        prefsRepo.saveWidgetSnapshot(
                            WidgetStudySnapshot(
                                deckId = targetDeck.id,
                                deckName = targetDeck.name,
                                noteId = nextCard.noteId,
                                cardOrd = nextCard.cardOrd,
                                fieldIndex = 0,
                                totalFields = ordered.size,
                                fieldName = firstField?.name.orEmpty(),
                                fieldValue = firstField?.displayText.orEmpty().ifBlank { "(Empty field)" },
                                buttonCount = nextCard.buttonCount,
                                againInterval = nextCard.againInterval,
                                goodInterval = nextCard.goodInterval,
                                isCompleted = false,
                                statusMessage = null
                            )
                        )
                    }
                }
            }
        }
        AnkiSwipeWidget().updateAll(appContext)
    }

    suspend fun stepField(context: Context, delta: Int) = mutex.withLock {
        val appContext = context.applicationContext
        val prefsRepo = AppPreferencesRepository(appContext)
        val snapshot = prefsRepo.getWidgetSnapshotOnce()
        if (snapshot.noteId <= 0L || snapshot.deckId <= 0L || snapshot.isCompleted) return@withLock

        val ankiRepo: AnkiDroidRepository = RealAnkiDroidRepository(appContext)
        val card = ankiRepo.getCardForNote(
            noteId = snapshot.noteId,
            cardOrd = snapshot.cardOrd,
            deckId = snapshot.deckId,
            buttonCount = snapshot.buttonCount,
            againInterval = snapshot.againInterval,
            goodInterval = snapshot.goodInterval
        ).getOrNull() ?: return@withLock

        val customOrder = prefsRepo.getDeckFieldOrderOnce(snapshot.deckId)
        val ordered = resolveDisplayFields(card, customOrder)
        if (ordered.isEmpty()) return@withLock

        val newIndex = (snapshot.fieldIndex + delta).coerceIn(0, ordered.lastIndex)
        val targetField = ordered[newIndex]
        prefsRepo.saveWidgetSnapshot(
            snapshot.copy(
                fieldIndex = newIndex,
                totalFields = ordered.size,
                fieldName = targetField.name,
                fieldValue = targetField.displayText.ifBlank { "(Empty field)" },
                statusMessage = null
            )
        )
        AnkiSwipeWidget().updateAll(appContext)
    }

    suspend fun submitReview(context: Context, rating: AnkiReviewRating) {
        val appContext = context.applicationContext
        val prefsRepo = AppPreferencesRepository(appContext)
        val snapshot = mutex.withLock { prefsRepo.getWidgetSnapshotOnce() }
        if (snapshot.noteId <= 0L || snapshot.deckId <= 0L || snapshot.isCompleted) {
            refreshFromAnkiDroid(appContext)
            return
        }

        val ankiRepo: AnkiDroidRepository = RealAnkiDroidRepository(appContext)
        val card = ankiRepo.getCardForNote(
            noteId = snapshot.noteId,
            cardOrd = snapshot.cardOrd,
            deckId = snapshot.deckId,
            buttonCount = snapshot.buttonCount,
            againInterval = snapshot.againInterval,
            goodInterval = snapshot.goodInterval
        ).getOrNull()

        if (card == null) {
            refreshFromAnkiDroid(appContext)
            return
        }

        when (val result = ankiRepo.submitReview(card, rating, timeTakenMs = 3_500L)) {
            is ReviewSubmissionResult.Success -> {
                refreshFromAnkiDroid(appContext)
            }
            is ReviewSubmissionResult.Failure -> {
                mutex.withLock {
                    prefsRepo.saveWidgetSnapshot(
                        snapshot.copy(statusMessage = result.message)
                    )
                }
                AnkiSwipeWidget().updateAll(appContext)
            }
        }
    }

    suspend fun pushCardFromApp(
        context: Context,
        deckId: Long,
        deckName: String,
        card: AnkiStudyCard?,
        orderedFields: List<AnkiField>,
        fieldIndex: Int
    ) = mutex.withLock {
        val appContext = context.applicationContext
        val prefsRepo = AppPreferencesRepository(appContext)
        if (card == null) {
            prefsRepo.saveWidgetSnapshot(
                WidgetStudySnapshot(
                    deckId = deckId,
                    deckName = deckName,
                    isCompleted = true,
                    statusMessage = "All caught up in $deckName!"
                )
            )
        } else {
            val safeIdx = fieldIndex.coerceIn(0, orderedFields.lastIndex.coerceAtLeast(0))
            val field = orderedFields.getOrNull(safeIdx)
            prefsRepo.saveWidgetSnapshot(
                WidgetStudySnapshot(
                    deckId = deckId,
                    deckName = deckName,
                    noteId = card.noteId,
                    cardOrd = card.cardOrd,
                    fieldIndex = safeIdx,
                    totalFields = orderedFields.size,
                    fieldName = field?.name.orEmpty(),
                    fieldValue = field?.displayText.orEmpty().ifBlank { "(Empty field)" },
                    buttonCount = card.buttonCount,
                    againInterval = card.againInterval,
                    goodInterval = card.goodInterval,
                    isCompleted = false,
                    statusMessage = null
                )
            )
        }
        AnkiSwipeWidget().updateAll(appContext)
    }

    private fun resolveDisplayFields(
        card: AnkiStudyCard,
        customOrder: List<String>
    ): List<AnkiField> {
        val ordered = card.orderedFields(customOrder)
        return ordered.filter { it.displayText.isNotBlank() }.ifEmpty { ordered }
    }
}
