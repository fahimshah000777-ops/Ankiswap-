package com.example.data.ankidroid

import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import com.ichi2.anki.FlashCardsContract
import com.ichi2.anki.api.AddContentApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

interface AnkiDroidRepository {
    suspend fun checkConnection(): AnkiConnectionStatus
    suspend fun getDecks(): Result<List<AnkiDeck>>
    suspend fun getNextDueCard(deckId: Long): Result<AnkiStudyCard?>
    suspend fun getDueCards(deckId: Long, limit: Int = 10): Result<List<AnkiStudyCard>>
    suspend fun getCardForNote(
        noteId: Long,
        cardOrd: Int,
        deckId: Long,
        buttonCount: Int = 4,
        againInterval: String? = null,
        goodInterval: String? = null
    ): Result<AnkiStudyCard?>
    suspend fun getDeckFieldNames(deckId: Long, deckName: String): Result<List<String>>
    suspend fun submitReview(
        card: AnkiStudyCard,
        rating: AnkiReviewRating,
        timeTakenMs: Long
    ): ReviewSubmissionResult
    suspend fun updateNoteFields(
        noteId: Long,
        updatedRawFields: List<String>
    ): NoteUpdateResult
}

class RealAnkiDroidRepository(
    private val context: Context
) : AnkiDroidRepository {

    private val appContext = context.applicationContext
    private val addContentApi: AddContentApi by lazy { AddContentApi(appContext) }

    override suspend fun checkConnection(): AnkiConnectionStatus = withContext(Dispatchers.IO) {
        val packageName = AddContentApi.getAnkiDroidPackageName(appContext)
        if (packageName == null) {
            return@withContext if (isAnyAnkiDroidPackageInstalled()) {
                AnkiConnectionStatus.ApiUnavailable(
                    "AnkiDroid is installed, but its API provider is not active. Open AnkiDroid and enable 'AnkiDroid API' in Settings > Advanced."
                )
            } else {
                AnkiConnectionStatus.NotInstalled
            }
        }

        val hasPermission = ContextCompat.checkSelfPermission(
            appContext,
            FlashCardsContract.READ_WRITE_PERMISSION
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasPermission) {
            return@withContext AnkiConnectionStatus.PermissionRequired
        }

        return@withContext try {
            val specVersion = addContentApi.apiHostSpecVersion
            if (specVersion < 1) {
                AnkiConnectionStatus.ApiUnavailable(
                    "AnkiDroid API is disabled or unsupported (spec v$specVersion). Enable AnkiDroid API in AnkiDroid Settings > Advanced."
                )
            } else {
                // Probe deck provider to verify actual read access
                val probeCursor = appContext.contentResolver.query(
                    FlashCardsContract.Deck.CONTENT_ALL_URI,
                    arrayOf(FlashCardsContract.Deck.DECK_ID),
                    null,
                    null,
                    null
                )
                if (probeCursor == null) {
                    AnkiConnectionStatus.ApiUnavailable(
                        "AnkiDroid ContentProvider returned null. Please open AnkiDroid once to initialize your collection."
                    )
                } else {
                    probeCursor.close()
                    AnkiConnectionStatus.Connected(
                        packageName = packageName,
                        specVersion = specVersion
                    )
                }
            }
        } catch (se: SecurityException) {
            AnkiConnectionStatus.PermissionRequired
        } catch (t: Throwable) {
            AnkiConnectionStatus.ApiUnavailable(
                t.localizedMessage ?: "Unable to connect to AnkiDroid database provider."
            )
        }
    }

    override suspend fun getDecks(): Result<List<AnkiDeck>> = withContext(Dispatchers.IO) {
        runCatching {
            requireProviderAvailable()
            val decks = mutableListOf<AnkiDeck>()
            val cursor = appContext.contentResolver.query(
                FlashCardsContract.Deck.CONTENT_ALL_URI,
                arrayOf(
                    FlashCardsContract.Deck.DECK_ID,
                    FlashCardsContract.Deck.DECK_NAME,
                    FlashCardsContract.Deck.DECK_COUNTS
                ),
                null,
                null,
                null
            ) ?: throw IllegalStateException("Could not query decks from AnkiDroid.")

            cursor.use { c ->
                val idIdx = c.getColumnIndex(FlashCardsContract.Deck.DECK_ID)
                val nameIdx = c.getColumnIndex(FlashCardsContract.Deck.DECK_NAME)
                val countsIdx = c.getColumnIndex(FlashCardsContract.Deck.DECK_COUNTS)
                while (c.moveToNext()) {
                    val id = if (idIdx >= 0) c.getLong(idIdx) else continue
                    val name = if (nameIdx >= 0) c.getString(nameIdx) ?: "Deck $id" else "Deck $id"
                    val countsJson = if (countsIdx >= 0) c.getString(countsIdx) else null
                    val (newCnt, lrnCnt, revCnt) = parseDeckCounts(countsJson)
                    decks.add(
                        AnkiDeck(
                            id = id,
                            name = name,
                            newCount = newCnt,
                            learnCount = lrnCnt,
                            reviewCount = revCnt
                        )
                    )
                }
            }

            decks.sortedBy { it.name.lowercase() }
        }
    }

    override suspend fun getNextDueCard(deckId: Long): Result<AnkiStudyCard?> = withContext(Dispatchers.IO) {
        getDueCards(deckId = deckId, limit = 1).map { it.firstOrNull() }
    }

    override suspend fun getDueCards(deckId: Long, limit: Int): Result<List<AnkiStudyCard>> =
        withContext(Dispatchers.IO) {
            runCatching {
                requireProviderAvailable()
                val selection = "limit=?, deckID=?"
                val selectionArgs = arrayOf(limit.toString(), deckId.toString())
                val cards = mutableListOf<AnkiStudyCard>()
                val modelFieldNamesCache = mutableMapOf<Long, List<String>>()
                val modelNameCache = mutableMapOf<Long, String>()

                val cursor = appContext.contentResolver.query(
                    FlashCardsContract.ReviewInfo.CONTENT_URI,
                    null,
                    selection,
                    selectionArgs,
                    null
                ) ?: throw IllegalStateException("AnkiDroid review queue query returned null.")

                cursor.use { c ->
                    val noteIdIdx = c.getColumnIndex(FlashCardsContract.ReviewInfo.NOTE_ID)
                    val cardOrdIdx = c.getColumnIndex(FlashCardsContract.ReviewInfo.CARD_ORD)
                    val buttonCountIdx = c.getColumnIndex(FlashCardsContract.ReviewInfo.BUTTON_COUNT)
                    val nextReviewIdx = c.getColumnIndex(FlashCardsContract.ReviewInfo.NEXT_REVIEW_TIMES)

                    while (c.moveToNext()) {
                        if (noteIdIdx < 0 || cardOrdIdx < 0) continue
                        val noteId = c.getLong(noteIdIdx)
                        val cardOrd = c.getInt(cardOrdIdx)
                        val buttonCount = if (buttonCountIdx >= 0) c.getInt(buttonCountIdx).coerceIn(2, 4) else 4
                        val nextTimesJson = if (nextReviewIdx >= 0) c.getString(nextReviewIdx) else null
                        val (againInterval, goodInterval) = parseIntervals(nextTimesJson, buttonCount)

                        val loadedCard = buildStudyCardFromNote(
                            noteId = noteId,
                            cardOrd = cardOrd,
                            deckId = deckId,
                            buttonCount = buttonCount,
                            againInterval = againInterval,
                            goodInterval = goodInterval,
                            modelFieldNamesCache = modelFieldNamesCache,
                            modelNameCache = modelNameCache
                        )
                        if (loadedCard != null) {
                            cards.add(loadedCard)
                        }
                    }
                }
                cards
            }
        }

    override suspend fun getCardForNote(
        noteId: Long,
        cardOrd: Int,
        deckId: Long,
        buttonCount: Int,
        againInterval: String?,
        goodInterval: String?
    ): Result<AnkiStudyCard?> = withContext(Dispatchers.IO) {
        runCatching {
            requireProviderAvailable()
            buildStudyCardFromNote(
                noteId = noteId,
                cardOrd = cardOrd,
                deckId = deckId,
                buttonCount = buttonCount,
                againInterval = againInterval,
                goodInterval = goodInterval,
                modelFieldNamesCache = mutableMapOf(),
                modelNameCache = mutableMapOf()
            )
        }
    }

    override suspend fun getDeckFieldNames(deckId: Long, deckName: String): Result<List<String>> =
        withContext(Dispatchers.IO) {
            runCatching {
                requireProviderAvailable()
                val discoveredFields = LinkedHashSet<String>()
                val modelIds = LinkedHashSet<Long>()

                // 1. Inspect notes belonging to this deck using Anki browser syntax
                val escapedDeckName = deckName.replace("\"", "\\\"")
                val searchQuery = "deck:\"$escapedDeckName\""
                val notesCursor = appContext.contentResolver.query(
                    FlashCardsContract.Note.CONTENT_URI,
                    arrayOf(FlashCardsContract.Note.MID),
                    searchQuery,
                    null,
                    null
                )
                notesCursor?.use { c ->
                    val midIdx = c.getColumnIndex(FlashCardsContract.Note.MID)
                    var inspected = 0
                    while (c.moveToNext() && inspected < 250) {
                        if (midIdx >= 0) {
                            modelIds.add(c.getLong(midIdx))
                        }
                        inspected++
                    }
                }

                // 2. Also probe due card in case deck search syntax differs
                if (modelIds.isEmpty()) {
                    val due = getDueCards(deckId, limit = 5).getOrNull().orEmpty()
                    due.forEach { card ->
                        card.fields.forEach { discoveredFields.add(it.name) }
                    }
                }

                for (mid in modelIds) {
                    val fields = getModelFieldNames(mid)
                    discoveredFields.addAll(fields)
                }

                // 3. Fallback to all AnkiDroid models if deck currently has 0 notes
                if (discoveredFields.isEmpty()) {
                    val models = addContentApi.modelList.orEmpty()
                    models.keys.forEach { mid ->
                        discoveredFields.addAll(getModelFieldNames(mid))
                    }
                }

                discoveredFields.toList()
            }
        }

    override suspend fun submitReview(
        card: AnkiStudyCard,
        rating: AnkiReviewRating,
        timeTakenMs: Long
    ): ReviewSubmissionResult = withContext(Dispatchers.IO) {
        try {
            requireProviderAvailable()
            val ease = rating.toAnkiEase(card.buttonCount)
            val safeTimeMs = timeTakenMs.coerceIn(250L, 600_000L)
            val values = ContentValues().apply {
                put(FlashCardsContract.ReviewInfo.NOTE_ID, card.noteId)
                put(FlashCardsContract.ReviewInfo.CARD_ORD, card.cardOrd)
                put(FlashCardsContract.ReviewInfo.EASE, ease)
                put(FlashCardsContract.ReviewInfo.TIME_TAKEN, safeTimeMs)
            }
            val updatedRows = appContext.contentResolver.update(
                FlashCardsContract.ReviewInfo.CONTENT_URI,
                values,
                null,
                null
            )
            if (updatedRows > 0) {
                ReviewSubmissionResult.Success
            } else {
                ReviewSubmissionResult.Failure(
                    "AnkiDroid did not accept the review update (card may have already been reviewed)."
                )
            }
        } catch (se: SecurityException) {
            ReviewSubmissionResult.Failure("Missing AnkiDroid database permission.")
        } catch (t: Throwable) {
            ReviewSubmissionResult.Failure(
                t.localizedMessage ?: "Failed to submit review to AnkiDroid."
            )
        }
    }

    override suspend fun updateNoteFields(
        noteId: Long,
        updatedRawFields: List<String>
    ): NoteUpdateResult = withContext(Dispatchers.IO) {
        try {
            requireProviderAvailable()
            val success = addContentApi.updateNoteFields(noteId, updatedRawFields.toTypedArray())
            if (success) {
                NoteUpdateResult.Success
            } else {
                NoteUpdateResult.Failure(
                    "AnkiDroid could not update this note. Make sure the note still exists and fields are valid."
                )
            }
        } catch (se: SecurityException) {
            NoteUpdateResult.Failure("Missing AnkiDroid database write permission.")
        } catch (t: Throwable) {
            NoteUpdateResult.Failure(
                t.localizedMessage ?: "Failed to save note edits in AnkiDroid."
            )
        }
    }

    private fun requireProviderAvailable() {
        if (AddContentApi.getAnkiDroidPackageName(appContext) == null) {
            throw IllegalStateException("AnkiDroid content provider is not available on this device.")
        }
    }

    private fun isAnyAnkiDroidPackageInstalled(): Boolean {
        val pm = appContext.packageManager
        val knownPackages = listOf(
            "com.ichi2.anki",
            "com.ichi2.anki.debug",
            "com.ichi2.anki.A",
            "com.ichi2.anki.B"
        )
        return knownPackages.any { pkg ->
            try {
                pm.getPackageInfo(pkg, 0)
                true
            } catch (_: Throwable) {
                false
            }
        }
    }

    private fun buildStudyCardFromNote(
        noteId: Long,
        cardOrd: Int,
        deckId: Long,
        buttonCount: Int,
        againInterval: String?,
        goodInterval: String?,
        modelFieldNamesCache: MutableMap<Long, List<String>>,
        modelNameCache: MutableMap<Long, String>
    ): AnkiStudyCard? {
        val noteUri = Uri.withAppendedPath(FlashCardsContract.Note.CONTENT_URI, noteId.toString())
        val noteCursor = appContext.contentResolver.query(
            noteUri,
            arrayOf(
                FlashCardsContract.Note._ID,
                FlashCardsContract.Note.MID,
                FlashCardsContract.Note.FLDS,
                FlashCardsContract.Note.TAGS
            ),
            null,
            null,
            null
        ) ?: return null

        return noteCursor.use { nc ->
            if (!nc.moveToFirst()) return@use null
            val midIdx = nc.getColumnIndex(FlashCardsContract.Note.MID)
            val fldsIdx = nc.getColumnIndex(FlashCardsContract.Note.FLDS)
            val tagsIdx = nc.getColumnIndex(FlashCardsContract.Note.TAGS)

            val modelId = if (midIdx >= 0) nc.getLong(midIdx) else -1L
            val joinedFields = if (fldsIdx >= 0) nc.getString(fldsIdx) ?: "" else ""
            val rawTags = if (tagsIdx >= 0) nc.getString(tagsIdx) ?: "" else ""

            val rawValues = HtmlTextHelper.splitAnkiFields(joinedFields)
            val fieldNames = modelFieldNamesCache.getOrPut(modelId) {
                getModelFieldNames(modelId)
            }
            val modelName = modelNameCache.getOrPut(modelId) {
                if (modelId >= 0) addContentApi.getModelName(modelId) ?: "Note Type" else "Note Type"
            }

            val totalCount = maxOf(rawValues.size, fieldNames.size)
            val fields = (0 until totalCount).map { idx ->
                val raw = rawValues.getOrElse(idx) { "" }
                val name = fieldNames.getOrElse(idx) { "Field ${idx + 1}" }
                AnkiField(
                    index = idx,
                    name = name,
                    rawValue = raw,
                    displayText = HtmlTextHelper.toDisplayText(raw)
                )
            }

            val tagsSet = rawTags.trim()
                .split(Regex("\\s+"))
                .filter { it.isNotBlank() }
                .toSet()

            AnkiStudyCard(
                noteId = noteId,
                cardOrd = cardOrd,
                deckId = deckId,
                modelId = modelId,
                modelName = modelName,
                fields = fields,
                tags = tagsSet,
                buttonCount = buttonCount,
                againInterval = againInterval,
                goodInterval = goodInterval
            )
        }
    }

    private fun getModelFieldNames(modelId: Long): List<String> {
        if (modelId < 0) return emptyList()
        val fromApi = addContentApi.getFieldList(modelId)
        if (fromApi != null && fromApi.isNotEmpty()) {
            return fromApi.toList()
        }
        val modelUri = Uri.withAppendedPath(FlashCardsContract.Model.CONTENT_URI, modelId.toString())
        val cursor = appContext.contentResolver.query(
            modelUri,
            arrayOf(FlashCardsContract.Model.FIELD_NAMES),
            null,
            null,
            null
        ) ?: return emptyList()

        return cursor.use { c ->
            if (!c.moveToFirst()) return@use emptyList()
            val idx = c.getColumnIndex(FlashCardsContract.Model.FIELD_NAMES)
            val raw = if (idx >= 0) c.getString(idx) ?: "" else ""
            if (raw.isEmpty()) emptyList() else HtmlTextHelper.splitAnkiFields(raw)
        }
    }

    private fun parseDeckCounts(json: String?): Triple<Int, Int, Int> {
        if (json.isNullOrBlank()) return Triple(0, 0, 0)
        return try {
            val arr = JSONArray(json)
            val newCnt = arr.optInt(0, 0)
            val lrnCnt = arr.optInt(1, 0)
            val revCnt = arr.optInt(2, 0)
            Triple(newCnt, lrnCnt, revCnt)
        } catch (_: Throwable) {
            Triple(0, 0, 0)
        }
    }

    private fun parseIntervals(json: String?, buttonCount: Int): Pair<String?, String?> {
        if (json.isNullOrBlank()) return null to null
        return try {
            val arr = JSONArray(json)
            val again = arr.optString(0).takeIf { it.isNotBlank() }
            val goodIdx = AnkiReviewRating.GOOD.toAnkiEase(buttonCount) - 1
            val good = arr.optString(goodIdx).takeIf { it.isNotBlank() }
            again to good
        } catch (_: Throwable) {
            null to null
        }
    }
}
