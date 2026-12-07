package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.ankidroid.AnkiConnectionStatus
import com.example.data.ankidroid.AnkiDeck
import com.example.data.ankidroid.AnkiDroidRepository
import com.example.data.ankidroid.AnkiField
import com.example.data.ankidroid.AnkiReviewRating
import com.example.data.ankidroid.AnkiStudyCard
import com.example.data.ankidroid.HtmlTextHelper
import com.example.data.ankidroid.NoteUpdateResult
import com.example.data.ankidroid.ReviewSubmissionResult
import com.example.data.preferences.AppPreferencesRepository
import com.example.ui.study.StudyUiState
import com.example.ui.study.StudyViewModel
import com.example.ui.study.components.SwipeFlashcardDeck
import com.example.ui.theme.AnkiSwipeTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AnkiSwipeTests {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `orderedFields respects per-deck custom order and appends extra model fields`() {
        val card = AnkiStudyCard(
            noteId = 10L,
            cardOrd = 0,
            deckId = 1L,
            modelId = 99L,
            modelName = "Japanese Vocab",
            fields = listOf(
                AnkiField(0, "Japanese", "食べる", "食べる"),
                AnkiField(1, "Reading", "たべる", "たべる"),
                AnkiField(2, "Meaning", "to eat", "to eat"),
                AnkiField(3, "Notes", "ichidan verb", "ichidan verb")
            )
        )

        val reordered = card.orderedFields(listOf("Meaning", "NonExistentField", "Japanese"))
        assertEquals(
            listOf("Meaning", "Japanese", "Reading", "Notes"),
            reordered.map { it.name }
        )
    }

    @Test
    fun `review rating maps correctly for 2, 3, and 4 button AnkiDroid cards`() {
        assertEquals(1, AnkiReviewRating.AGAIN.toAnkiEase(4))
        assertEquals(1, AnkiReviewRating.AGAIN.toAnkiEase(3))
        assertEquals(1, AnkiReviewRating.AGAIN.toAnkiEase(2))

        assertEquals(3, AnkiReviewRating.GOOD.toAnkiEase(4))
        assertEquals(2, AnkiReviewRating.GOOD.toAnkiEase(3))
        assertEquals(2, AnkiReviewRating.GOOD.toAnkiEase(2))
    }

    @Test
    fun `html text helper preserves markup detection and formats display text`() {
        val raw = "<b>食べる</b><br>たべる[sound:taberu.mp3]"
        assertTrue(HtmlTextHelper.containsHtmlMarkup(raw))
        assertEquals("食べる\nたべる", HtmlTextHelper.toDisplayText(raw))
        assertFalse(HtmlTextHelper.containsHtmlMarkup("plain text"))
    }

    @Test
    fun `per-deck field orders remain independent in DataStore`() = runTest(testDispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = AppPreferencesRepository(context)

        prefs.saveDeckFieldOrder(101L, listOf("Meaning", "Japanese", "Reading"))
        prefs.saveDeckFieldOrder(202L, listOf("Front", "Back"))

        assertEquals(listOf("Meaning", "Japanese", "Reading"), prefs.getDeckFieldOrder(101L).first())
        assertEquals(listOf("Front", "Back"), prefs.getDeckFieldOrder(202L).first())

        prefs.resetDeckFieldOrder(101L)
        assertEquals(emptyList<String>(), prefs.getDeckFieldOrder(101L).first())
        assertEquals(listOf("Front", "Back"), prefs.getDeckFieldOrder(202L).first())
    }

    @Test
    fun `swiping fields never submits review and explicit button prevents duplicates`() = runTest(testDispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = AppPreferencesRepository(context)
        val fakeRepo = FakeStudyAnkiRepository()
        val vm = StudyViewModel(fakeRepo, prefs)

        vm.loadDeckStudySession(1L, "Japanese")
        advanceUntilIdle()

        val initial = vm.uiState.value as StudyUiState.Ready
        assertEquals(0, initial.currentFieldIndex)
        assertEquals(0, fakeRepo.submittedReviews.size)

        vm.nextField()
        vm.nextField()
        vm.previousField()
        advanceUntilIdle()

        val afterNav = vm.uiState.value as StudyUiState.Ready
        assertEquals(1, afterNav.currentFieldIndex)
        assertEquals(0, fakeRepo.submittedReviews.size)

        // Rapid double-tap on Good should only submit once for the current card
        vm.submitReview(AnkiReviewRating.GOOD)
        vm.submitReview(AnkiReviewRating.GOOD)
        advanceUntilIdle()

        assertEquals(1, fakeRepo.submittedReviews.size)
        assertEquals(100L to AnkiReviewRating.GOOD, fakeRepo.submittedReviews.first())

        // Second card is now loaded
        val nextReady = vm.uiState.value as StudyUiState.Ready
        assertEquals(200L, nextReady.card.noteId)
    }

    @Test
    fun `editing note updates existing note and refreshes displayed fields`() = runTest(testDispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = AppPreferencesRepository(context)
        val fakeRepo = FakeStudyAnkiRepository()
        val vm = StudyViewModel(fakeRepo, prefs)

        vm.loadDeckStudySession(1L, "Japanese")
        advanceUntilIdle()

        vm.openEditSheet()
        vm.saveNoteEdits(listOf("飲む", "のむ", "to drink"))
        advanceUntilIdle()

        assertEquals(listOf("飲む", "のむ", "to drink"), fakeRepo.lastUpdatedFields)
        val updatedState = vm.uiState.value as StudyUiState.Ready
        assertFalse(updatedState.isEditingSheetOpen)
        assertEquals("飲む", updatedState.orderedFields[0].displayText)
    }

    @Test
    fun `SwipeFlashcardDeck renders one field at a time and steps with accessibility controls`() {
        var currentIndex = 0
        val fields = listOf(
            AnkiField(0, "Japanese", "桜", "桜"),
            AnkiField(1, "Reading", "さくら", "さくら"),
            AnkiField(2, "Meaning", "cherry blossom", "cherry blossom")
        )

        composeTestRule.setContent {
            AnkiSwipeTheme {
                SwipeFlashcardDeck(
                    cardKey = "1_0",
                    fields = fields,
                    currentFieldIndex = currentIndex,
                    modelName = "Vocab",
                    hapticsEnabled = false,
                    showProgressBar = true,
                    onNextField = { if (currentIndex < fields.lastIndex) currentIndex++ },
                    onPreviousField = { if (currentIndex > 0) currentIndex-- }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("field_counter_text").assertTextContains("Field 1 / 3")
        composeTestRule.onNodeWithTag("active_field_content").assertTextContains("桜")
        composeTestRule.onNodeWithTag("next_field_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
    }

    private class FakeStudyAnkiRepository : AnkiDroidRepository {
        val submittedReviews = mutableListOf<Pair<Long, AnkiReviewRating>>()
        var lastUpdatedFields: List<String>? = null

        private val cards = mutableListOf(
            AnkiStudyCard(
                noteId = 100L,
                cardOrd = 0,
                deckId = 1L,
                modelId = 10L,
                modelName = "Basic",
                fields = listOf(
                    AnkiField(0, "Japanese", "食べる", "食べる"),
                    AnkiField(1, "Reading", "たべる", "たべる"),
                    AnkiField(2, "Meaning", "to eat", "to eat")
                )
            ),
            AnkiStudyCard(
                noteId = 200L,
                cardOrd = 0,
                deckId = 1L,
                modelId = 10L,
                modelName = "Basic",
                fields = listOf(
                    AnkiField(0, "Japanese", "行く", "行く"),
                    AnkiField(1, "Reading", "いく", "いく"),
                    AnkiField(2, "Meaning", "to go", "to go")
                )
            )
        )

        override suspend fun checkConnection(): AnkiConnectionStatus =
            AnkiConnectionStatus.Connected("com.ichi2.anki", 2)

        override suspend fun getDecks(): Result<List<AnkiDeck>> =
            Result.success(listOf(AnkiDeck(1L, "Japanese", 1, 0, 1)))

        override suspend fun getNextDueCard(deckId: Long): Result<AnkiStudyCard?> =
            Result.success(cards.firstOrNull())

        override suspend fun getDueCards(deckId: Long, limit: Int): Result<List<AnkiStudyCard>> =
            Result.success(cards.take(limit))

        override suspend fun getCardForNote(
            noteId: Long,
            cardOrd: Int,
            deckId: Long,
            buttonCount: Int,
            againInterval: String?,
            goodInterval: String?
        ): Result<AnkiStudyCard?> = Result.success(cards.firstOrNull { it.noteId == noteId })

        override suspend fun getDeckFieldNames(deckId: Long, deckName: String): Result<List<String>> =
            Result.success(listOf("Japanese", "Reading", "Meaning"))

        override suspend fun submitReview(
            card: AnkiStudyCard,
            rating: AnkiReviewRating,
            timeTakenMs: Long
        ): ReviewSubmissionResult {
            delay(50)
            submittedReviews.add(card.noteId to rating)
            cards.removeAll { it.noteId == card.noteId }
            return ReviewSubmissionResult.Success
        }

        override suspend fun updateNoteFields(
            noteId: Long,
            updatedRawFields: List<String>
        ): NoteUpdateResult {
            lastUpdatedFields = updatedRawFields
            val idx = cards.indexOfFirst { it.noteId == noteId }
            if (idx >= 0) {
                val old = cards[idx]
                cards[idx] = old.copy(
                    fields = old.fields.mapIndexed { i, field ->
                        val raw = updatedRawFields.getOrElse(i) { field.rawValue }
                        field.copy(rawValue = raw, displayText = HtmlTextHelper.toDisplayText(raw))
                    }
                )
            }
            return NoteUpdateResult.Success
        }
    }
}
