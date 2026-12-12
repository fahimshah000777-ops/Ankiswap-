package com.example

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.example.data.ankidroid.AnkiConnectionStatus
import com.example.data.ankidroid.AnkiDeck
import com.example.data.ankidroid.AnkiDroidRepository
import com.example.data.ankidroid.AnkiField
import com.example.data.ankidroid.AnkiFieldMediaParser
import com.example.data.ankidroid.AnkiReviewRating
import com.example.data.ankidroid.AnkiStudyCard
import com.example.data.ankidroid.NoteUpdateResult
import com.example.data.ankidroid.ReviewSubmissionResult
import com.example.data.preferences.AppPreferencesRepository
import com.example.ui.fieldorder.FieldOrderViewModel
import com.example.ui.study.StudyUiState
import com.example.ui.study.StudyViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class AnkiSwipeUnitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createTestPrefs(scope: CoroutineScope): AppPreferencesRepository {
        val file = File(tempFolder.newFolder(), "test_ankiswipe.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { file }
        )
        return AppPreferencesRepository(dataStore)
    }

    @Test
    fun `orderedFields respects custom order and handles missing and extra fields`() {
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

        val reordered = card.orderedFields(listOf("Meaning", "NonExistent", "Japanese"))
        assertEquals(
            listOf("Meaning", "Japanese", "Reading", "Notes"),
            reordered.map { it.name }
        )
    }

    @Test
    fun `AnkiReviewRating maps to exact AnkiDroid EASE values for 2, 3, and 4 button cards`() {
        assertEquals(1, AnkiReviewRating.AGAIN.toAnkiEase(4))
        assertEquals(1, AnkiReviewRating.AGAIN.toAnkiEase(3))
        assertEquals(1, AnkiReviewRating.AGAIN.toAnkiEase(2))

        assertEquals(3, AnkiReviewRating.GOOD.toAnkiEase(4))
        assertEquals(2, AnkiReviewRating.GOOD.toAnkiEase(3))
        assertEquals(2, AnkiReviewRating.GOOD.toAnkiEase(2))
    }

    @Test
    fun `FieldOrderViewModel persists independent field order per deck`() = runTest(testDispatcher) {
        val prefs = createTestPrefs(backgroundScope)
        val repo = FakeJvmAnkiRepository()
        val vm = FieldOrderViewModel(repo, prefs)

        vm.initialize(1L, "Japanese")
        vm.uiState.first { !it.isLoading && it.workingOrder.isNotEmpty() }
        assertEquals(listOf("Japanese", "Reading", "Meaning"), vm.uiState.value.workingOrder)

        vm.moveField(0, 2)
        vm.saveOrder()
        vm.uiState.first { it.hasSavedCustomOrder && !it.hasUnsavedChanges }

        assertEquals(listOf("Reading", "Meaning", "Japanese"), prefs.getDeckFieldOrder(1L).first())
        assertEquals(emptyList<String>(), prefs.getDeckFieldOrder(2L).first())

        vm.selectDeck(AnkiDeck(2L, "Spanish"))
        vm.uiState.first { !it.isLoading && it.selectedDeckId == 2L }
        assertEquals(listOf("Front", "Back"), vm.uiState.value.workingOrder)

        // Resetting deck 2 must not alter deck 1
        vm.resetOrder()
        vm.uiState.first { !it.hasSavedCustomOrder }
        assertEquals(listOf("Reading", "Meaning", "Japanese"), prefs.getDeckFieldOrder(1L).first())
    }

    @Test
    fun `StudyViewModel field swiping never submits reviews and explicit rating guards duplicates`() =
        runTest(testDispatcher) {
            val prefs = createTestPrefs(backgroundScope)
            val repo = FakeJvmAnkiRepository()
            val vm = StudyViewModel(repo, prefs)

            vm.loadDeckStudySession(1L, "Japanese")
            val ready = vm.uiState.filterIsInstance<StudyUiState.Ready>().first()
            assertEquals("Japanese", ready.currentField?.name)
            assertEquals(0, repo.submittedReviews.size)

            vm.nextField()
            vm.nextField()
            vm.previousField()
            advanceUntilIdle()

            val afterSwipe = vm.uiState.value as StudyUiState.Ready
            assertEquals(1, afterSwipe.currentFieldIndex)
            assertEquals("Reading", afterSwipe.currentField?.name)
            assertEquals(0, repo.submittedReviews.size)

            vm.submitReview(AnkiReviewRating.GOOD)
            vm.submitReview(AnkiReviewRating.GOOD)
            val nextCardState = vm.uiState
                .filterIsInstance<StudyUiState.Ready>()
                .first { it.card.noteId == 200L }

            assertEquals(1, repo.submittedReviews.size)
            assertEquals(100L to AnkiReviewRating.GOOD, repo.submittedReviews.first())
            assertEquals(200L, nextCardState.card.noteId)
        }

    @Test
    fun `StudyViewModel saveNoteEdits updates existing note and refreshes fields`() =
        runTest(testDispatcher) {
            val prefs = createTestPrefs(backgroundScope)
            val repo = FakeJvmAnkiRepository()
            val vm = StudyViewModel(repo, prefs)

            vm.loadDeckStudySession(1L, "Japanese")
            vm.uiState.filterIsInstance<StudyUiState.Ready>().first()

            vm.openEditSheet()
            assertTrue((vm.uiState.value as StudyUiState.Ready).isEditingSheetOpen)

            vm.saveNoteEdits(listOf("飲む", "のむ", "to drink"))
            val updated = vm.uiState
                .filterIsInstance<StudyUiState.Ready>()
                .first { !it.isEditingSheetOpen && it.orderedFields[0].rawValue == "飲む" }

            assertFalse(updated.isEditingSheetOpen)
            assertEquals(listOf("飲む", "のむ", "to drink"), repo.lastUpdatedFields)
            assertEquals("飲む", updated.orderedFields[0].rawValue)
        }

    @Test
    fun `AnkiFieldMediaParser converts Anki sound and video tags to collection media HTML5 players`() {
        val audioParsed = AnkiFieldMediaParser.parse("食べる [sound:taberu audio.mp3]")
        assertTrue(audioParsed.requiresLocalMediaPermission)
        assertTrue(audioParsed.hasMediaOrWebContent)
        assertTrue(
            audioParsed.htmlBody.contains(
                """<audio controls autoplay src="file:///storage/emulated/0/AnkiDroid/collection.media/taberu%20audio.mp3"></audio>"""
            )
        )

        listOf("mp4", "webm", "mkv", "mov").forEach { ext ->
            val videoParsed = AnkiFieldMediaParser.parse("[sound:demo.$ext]")
            assertTrue(videoParsed.requiresLocalMediaPermission)
            assertTrue(
                videoParsed.htmlBody.contains(
                    """<video controls autoplay playsinline style="width:100%; border-radius:12px;" src="file:///storage/emulated/0/AnkiDroid/collection.media/demo.$ext"></video>"""
                )
            )
        }
    }

    @Test
    fun `AnkiFieldMediaParser rewrites relative image src to AnkiDroid collection media and keeps remote URLs`() {
        val localImg = AnkiFieldMediaParser.parse("""<img src="kanji_01.jpg">""")
        assertTrue(localImg.requiresLocalMediaPermission)
        assertTrue(
            localImg.htmlBody.contains(
                """src="file:///storage/emulated/0/AnkiDroid/collection.media/kanji_01.jpg""""
            )
        )
        assertTrue(localImg.htmlBody.contains("max-width:100%; height:auto;"))

        val remoteImg = AnkiFieldMediaParser.parse("""<img src="https://cdn.example.com/pic.png">""")
        assertFalse(remoteImg.requiresLocalMediaPermission)
        assertTrue(remoteImg.htmlBody.contains("""src="https://cdn.example.com/pic.png""""))
        assertTrue(remoteImg.htmlBody.contains("max-width:100%; height:auto;"))
    }

    @Test
    fun `AnkiFieldMediaParser converts direct media URLs to HTML5 audio and video players`() {
        val standaloneAudio = AnkiFieldMediaParser.parse("https://example.com/track.m4a?v=2")
        assertFalse(standaloneAudio.requiresLocalMediaPermission)
        assertEquals(null, standaloneAudio.directLoadUrl)
        assertTrue(standaloneAudio.htmlBody.contains("""<audio controls"""))
        assertTrue(standaloneAudio.htmlBody.contains("""src="https://example.com/track.m4a?v=2""""))

        val inlineMedia = AnkiFieldMediaParser.parse(
            "Listen: https://example.com/voice.ogg\nWatch: https://example.com/clip.webm"
        )
        assertTrue(inlineMedia.htmlBody.contains("""<audio controls"""))
        assertTrue(inlineMedia.htmlBody.contains("""src="https://example.com/voice.ogg""""))
        assertTrue(inlineMedia.htmlBody.contains("""<video controls autoplay playsinline"""))
        assertTrue(inlineMedia.htmlBody.contains("""src="https://example.com/clip.webm""""))
    }

    @Test
    fun `AnkiFieldMediaParser embeds YouTube links and resolves standalone webpage URLs`() {
        listOf(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            "https://youtu.be/dQw4w9WgXcQ",
            "https://www.youtube.com/shorts/dQw4w9WgXcQ"
        ).forEach { ytUrl ->
            val ytParsed = AnkiFieldMediaParser.parse(ytUrl)
            assertEquals(null, ytParsed.directLoadUrl)
            assertTrue(ytParsed.htmlBody.contains("<iframe"))
            assertTrue(ytParsed.htmlBody.contains("https://www.youtube.com/embed/dQw4w9WgXcQ"))
        }

        val webpageOnly = AnkiFieldMediaParser.parse("https://bunpro.jp/grammar_points/1")
        assertEquals("https://bunpro.jp/grammar_points/1", webpageOnly.directLoadUrl)
        assertTrue(webpageOnly.htmlBody.contains("<iframe"))

        val mixedWebpage = AnkiFieldMediaParser.parse("Reference: https://jisho.org/word/taberu")
        assertEquals(null, mixedWebpage.directLoadUrl)
        assertTrue(mixedWebpage.htmlBody.contains("<iframe"))
        assertTrue(mixedWebpage.htmlBody.contains("""src="https://jisho.org/word/taberu""""))
        assertTrue(mixedWebpage.htmlBody.contains("""class="web-link-card""""))
    }

    @Test
    fun `AnkiFieldMediaParser unwraps HTML containers around URLs and rewrites audio video HTML tags`() {
        val wrappedUrl = AnkiFieldMediaParser.parse("""<div>https://bunpro.jp/grammar?a=1&amp;b=2</div><br>""")
        assertEquals("https://bunpro.jp/grammar?a=1&b=2", wrappedUrl.directLoadUrl)

        val wrappedAnchor = AnkiFieldMediaParser.parse("""<p><a href=https://example.com/page>Open</a></p>""")
        assertEquals("https://example.com/page", wrappedAnchor.directLoadUrl)

        val wwwUrl = AnkiFieldMediaParser.parse("See www.youtube.com/watch?v=dQw4w9WgXcQ")
        assertTrue(wwwUrl.htmlBody.contains("https://www.youtube.com/embed/dQw4w9WgXcQ"))

        val htmlMedia = AnkiFieldMediaParser.parse("""<audio src="voice.mp3"></audio><video src="clip.mp4"></video>""")
        assertTrue(htmlMedia.requiresLocalMediaPermission)
        assertTrue(htmlMedia.htmlBody.contains("file:///storage/emulated/0/AnkiDroid/collection.media/voice.mp3"))
        assertTrue(htmlMedia.htmlBody.contains("file:///storage/emulated/0/AnkiDroid/collection.media/clip.mp4"))
    }

    @Test
    fun `StudyViewModel retains audio-only, video-only, and image-only fields with blank displayText`() =
        runTest(testDispatcher) {
            val prefs = createTestPrefs(backgroundScope)
            val mediaCard = AnkiStudyCard(
                noteId = 300L,
                cardOrd = 0,
                deckId = 9L,
                modelId = 20L,
                modelName = "Media Vocab",
                fields = listOf(
                    AnkiField(0, "Word", "食べる", "食べる"),
                    AnkiField(1, "Audio", "[sound:taberu.mp3]", ""),
                    AnkiField(2, "Video", "[sound:taberu.mp4]", ""),
                    AnkiField(3, "Image", """<img src="taberu.jpg">""", ""),
                    AnkiField(4, "Link", "<div>https://jisho.org/word/taberu</div>", "https://jisho.org/word/taberu")
                )
            )
            val repo = object : FakeJvmAnkiRepository() {
                override suspend fun getNextDueCard(deckId: Long): Result<AnkiStudyCard?> =
                    Result.success(mediaCard)
            }
            val vm = StudyViewModel(repo, prefs)
            vm.loadDeckStudySession(9L, "Media Deck")
            val ready = vm.uiState.filterIsInstance<StudyUiState.Ready>().first()

            assertEquals(
                listOf("Word", "Audio", "Video", "Image", "Link"),
                ready.orderedFields.map { it.name }
            )
        }

    @Test
    fun `AnkiFieldMediaParser detects local and remote ogg and opus sources and injects autoplay JS`() {
        val localOgg = AnkiFieldMediaParser.parse("[sound:pronunciation.ogg]")
        assertEquals(1, localOgg.oggAudioSources.size)
        assertEquals("pronunciation.ogg", localOgg.oggAudioSources[0].displayName)
        assertEquals(
            "/storage/emulated/0/AnkiDroid/collection.media/pronunciation.ogg",
            localOgg.oggAudioSources[0].uriOrPath
        )
        assertTrue(localOgg.oggAudioSources[0].isLocalFile)
        assertTrue(localOgg.fullHtmlDocument.contains("el.play()"))

        val remoteOpus = AnkiFieldMediaParser.parse("https://cdn.example.com/clip.opus?token=abc")
        assertEquals(1, remoteOpus.oggAudioSources.size)
        assertEquals("clip.opus", remoteOpus.oggAudioSources[0].displayName)
        assertEquals("https://cdn.example.com/clip.opus?token=abc", remoteOpus.oggAudioSources[0].uriOrPath)
        assertFalse(remoteOpus.oggAudioSources[0].isLocalFile)

        val mixed = AnkiFieldMediaParser.parse(
            """[sound:one.ogg] <audio src="two.opus"></audio> [sound:three.mp3]"""
        )
        assertEquals(2, mixed.oggAudioSources.size)
        assertEquals(
            setOf(
                "/storage/emulated/0/AnkiDroid/collection.media/one.ogg",
                "/storage/emulated/0/AnkiDroid/collection.media/two.opus"
            ),
            mixed.oggAudioSources.map { it.uriOrPath }.toSet()
        )
        assertTrue(mixed.htmlBody.contains("""<audio controls autoplay src="file:///storage/emulated/0/AnkiDroid/collection.media/three.mp3"></audio>"""))
    }

    @Test
    fun `StudyViewModel initializes full-screen state from preference and supports live toggling`() =
        runTest(testDispatcher) {
            val prefs = createTestPrefs(backgroundScope)
            prefs.setFullScreenStudyEnabled(true)

            val repo = FakeJvmAnkiRepository()
            val vm = StudyViewModel(repo, prefs)
            vm.loadDeckStudySession(1L, "Japanese")
            vm.uiState.filterIsInstance<StudyUiState.Ready>().first()

            assertTrue(vm.isFullScreen.value)
            vm.setFullScreen(false)
            assertFalse(vm.isFullScreen.value)
            vm.toggleFullScreen()
            assertTrue(vm.isFullScreen.value)
        }

    @Test
    fun `AnkiFieldMediaParser collects all audio formats with URL decoding and excludes video from audioSources`() {
        val mixed = AnkiFieldMediaParser.parse(
            """[sound:taberu%20audio.mp3] <audio src="voice.m4a"></audio> <video src="clip.mp4"></video> https://cdn.example.com/sound.wav"""
        )
        assertEquals(
            setOf(
                "/storage/emulated/0/AnkiDroid/collection.media/taberu audio.mp3",
                "/storage/emulated/0/AnkiDroid/collection.media/voice.m4a",
                "https://cdn.example.com/sound.wav"
            ),
            mixed.audioSources.map { it.uriOrPath }.toSet()
        )
        assertTrue(mixed.audioSources.none { it.uriOrPath.endsWith(".mp4") })
        assertTrue(AnkiFieldMediaParser.PAUSE_HTML_AUDIO_JS_SNIPPET.contains(".pause()"))
    }

    @Test
    fun `AnkiMediaResolver guesses MIME types accurately for ogg, opus, audio, video, and image files`() {
        assertEquals("audio/ogg", com.example.data.ankidroid.AnkiMediaResolver.guessMimeType("clip.ogg"))
        assertEquals("audio/opus", com.example.data.ankidroid.AnkiMediaResolver.guessMimeType("voice.opus?v=1"))
        assertEquals("audio/mpeg", com.example.data.ankidroid.AnkiMediaResolver.guessMimeType("word.mp3"))
        assertEquals("audio/mp4", com.example.data.ankidroid.AnkiMediaResolver.guessMimeType("sound.m4a"))
        assertEquals("video/mp4", com.example.data.ankidroid.AnkiMediaResolver.guessMimeType("video.mp4"))
        assertEquals("image/webp", com.example.data.ankidroid.AnkiMediaResolver.guessMimeType("photo.webp"))
    }

    @Test
    fun `MediaLookupDiagnostics formats All Files Access, SAF status, and checked paths clearly`() {
        val diag = com.example.data.ankidroid.MediaLookupDiagnostics(
            resolved = null,
            existsButUnreadable = false,
            allFilesAccessGranted = false,
            checkedPaths = listOf(
                "/storage/emulated/0/AnkiDroid/collection.media/voice.ogg (not found)",
                "/storage/emulated/0/Android/data/com.ichi2.anki/files/AnkiDroid/collection.media/voice.ogg (not found)",
                "/storage/emulated/0/Android/data/com.ichi2.anki.debug/files/AnkiDroid/collection.media/voice.ogg (not found)"
            ),
            safStatus = "Checked SAF 'AnkiDroid' (collection.media subfolder found, 'voice.ogg' not found)"
        )
        val summary = diag.formatDebugSummary()
        assertTrue(summary.contains("All Files Access: Denied"))
        assertTrue(summary.contains("SAF: Checked SAF 'AnkiDroid'"))
        assertTrue(summary.contains("/storage/emulated/0/Android/data/com.ichi2.anki/files/AnkiDroid/collection.media/voice.ogg"))
        assertTrue(summary.contains("/storage/emulated/0/Android/data/com.ichi2.anki.debug/files/AnkiDroid/collection.media/voice.ogg"))
    }

    @Test
    fun `MediaLruCache preserves most recently accessed entries and evicts oldest`() {
        val cache = com.example.data.ankidroid.MediaLruCache<String, String>(2)
        cache.put("a", "uri_a")
        cache.put("b", "uri_b")
        // Touch "a" so "b" becomes least-recently-used
        assertEquals("uri_a", cache["a"])
        cache.put("c", "uri_c")

        assertEquals(2, cache.size())
        assertEquals("uri_a", cache["a"])
        assertEquals(null, cache["b"])
        assertEquals("uri_c", cache["c"])
    }

    @Test
    fun `AnkiFieldMediaParser schedules WebView autoplay with 350ms wake-up delay`() {
        val parsed = AnkiFieldMediaParser.parse("[sound:clip.mp4]")
        assertTrue(parsed.fullHtmlDocument.contains("setTimeout"))
        assertTrue(parsed.fullHtmlDocument.contains("350"))
        assertTrue(parsed.fullHtmlDocument.contains("el.play()"))
    }

    private open class FakeJvmAnkiRepository : AnkiDroidRepository {
        val submittedReviews = mutableListOf<Pair<Long, AnkiReviewRating>>()
        var lastUpdatedFields: List<String>? = null

        private val cards = mutableListOf(
            AnkiStudyCard(
                noteId = 100L,
                cardOrd = 0,
                deckId = 1L,
                modelId = 10L,
                modelName = "Vocab",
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
                modelName = "Vocab",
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
            Result.success(
                listOf(
                    AnkiDeck(1L, "Japanese", 1, 0, 1),
                    AnkiDeck(2L, "Spanish", 2, 0, 0)
                )
            )

        open override suspend fun getNextDueCard(deckId: Long): Result<AnkiStudyCard?> =
            Result.success(cards.firstOrNull { it.deckId == deckId })

        override suspend fun getDueCards(deckId: Long, limit: Int): Result<List<AnkiStudyCard>> =
            Result.success(cards.filter { it.deckId == deckId }.take(limit))

        override suspend fun getCardForNote(
            noteId: Long,
            cardOrd: Int,
            deckId: Long,
            buttonCount: Int,
            againInterval: String?,
            goodInterval: String?
        ): Result<AnkiStudyCard?> = Result.success(cards.firstOrNull { it.noteId == noteId })

        override suspend fun getDeckFieldNames(deckId: Long, deckName: String): Result<List<String>> =
            Result.success(
                if (deckId == 1L) listOf("Japanese", "Reading", "Meaning")
                else listOf("Front", "Back")
            )

        override suspend fun submitReview(
            card: AnkiStudyCard,
            rating: AnkiReviewRating,
            timeTakenMs: Long
        ): ReviewSubmissionResult {
            delay(40)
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
                    fields = old.fields.mapIndexed { i, f ->
                        val v = updatedRawFields.getOrElse(i) { f.rawValue }
                        f.copy(rawValue = v, displayText = v)
                    }
                )
            }
            return NoteUpdateResult.Success
        }
    }
}
