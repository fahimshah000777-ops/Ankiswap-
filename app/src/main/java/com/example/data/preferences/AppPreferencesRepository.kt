package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

val Context.ankiSwipeDataStore: DataStore<Preferences> by preferencesDataStore(name = "ankiswipe_prefs")

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}

@Serializable
data class WidgetStudySnapshot(
    val deckId: Long = -1L,
    val deckName: String = "",
    val noteId: Long = -1L,
    val cardOrd: Int = -1,
    val fieldIndex: Int = 0,
    val totalFields: Int = 0,
    val fieldName: String = "",
    val fieldValue: String = "",
    val buttonCount: Int = 4,
    val againInterval: String? = null,
    val goodInterval: String? = null,
    val statusMessage: String? = null,
    val isCompleted: Boolean = false
)

class AppPreferencesRepository(
    private val dataStore: DataStore<Preferences>
) {
    constructor(context: Context) : this(context.applicationContext.ankiSwipeDataStore)

    private val json = Json { ignoreUnknownKeys = true }

    companion object {
        private val KEY_SELECTED_DECK_ID = longPreferencesKey("selected_deck_id")
        private val KEY_SELECTED_DECK_NAME = stringPreferencesKey("selected_deck_name")
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_HAPTICS_ENABLED = booleanPreferencesKey("haptics_enabled")
        private val KEY_SHOW_PROGRESS_BAR = booleanPreferencesKey("show_progress_bar")
        private val KEY_FULL_SCREEN_STUDY = booleanPreferencesKey("full_screen_study")
        private val KEY_MEDIA_FOLDER_URI = stringPreferencesKey("media_folder_tree_uri")
        private val KEY_HAS_SEEN_WELCOME = booleanPreferencesKey("has_seen_welcome")
        private val KEY_WIDGET_SNAPSHOT = stringPreferencesKey("widget_snapshot_json")
        private val KEY_WIDGET_FIELD_INDEX = intPreferencesKey("widget_field_index")

        private fun deckOrderKey(deckId: Long) = stringPreferencesKey("deck_field_order_$deckId")
    }

    val selectedDeckId: Flow<Long?> = dataStore.data.map { prefs ->
        prefs[KEY_SELECTED_DECK_ID]
    }

    val selectedDeckName: Flow<String?> = dataStore.data.map { prefs ->
        prefs[KEY_SELECTED_DECK_NAME]
    }

    val themeMode: Flow<ThemeMode> = dataStore.data.map { prefs ->
        runCatching { ThemeMode.valueOf(prefs[KEY_THEME_MODE] ?: ThemeMode.SYSTEM.name) }
            .getOrDefault(ThemeMode.SYSTEM)
    }

    val hapticsEnabled: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_HAPTICS_ENABLED] ?: true
    }

    val showFieldProgressBar: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_SHOW_PROGRESS_BAR] ?: true
    }

    val fullScreenStudyEnabled: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_FULL_SCREEN_STUDY] ?: false
    }

    val mediaFolderTreeUri: Flow<String?> = dataStore.data.map { prefs ->
        prefs[KEY_MEDIA_FOLDER_URI]
    }

    val hasSeenWelcome: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_HAS_SEEN_WELCOME] ?: false
    }

    val widgetSnapshot: Flow<WidgetStudySnapshot> = dataStore.data.map { prefs ->
        val raw = prefs[KEY_WIDGET_SNAPSHOT] ?: return@map WidgetStudySnapshot()
        runCatching { json.decodeFromString<WidgetStudySnapshot>(raw) }
            .getOrDefault(WidgetStudySnapshot())
    }

    fun getDeckFieldOrder(deckId: Long): Flow<List<String>> = dataStore.data.map { prefs ->
        val raw = prefs[deckOrderKey(deckId)] ?: return@map emptyList()
        runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
    }

    suspend fun getDeckFieldOrderOnce(deckId: Long): List<String> {
        return getDeckFieldOrder(deckId).first()
    }

    suspend fun saveSelectedDeck(deckId: Long, deckName: String) {
        dataStore.edit { prefs ->
            prefs[KEY_SELECTED_DECK_ID] = deckId
            prefs[KEY_SELECTED_DECK_NAME] = deckName
        }
    }

    suspend fun saveDeckFieldOrder(deckId: Long, orderedFieldNames: List<String>) {
        dataStore.edit { prefs ->
            prefs[deckOrderKey(deckId)] = json.encodeToString(orderedFieldNames)
        }
    }

    suspend fun resetDeckFieldOrder(deckId: Long) {
        dataStore.edit { prefs ->
            prefs.remove(deckOrderKey(deckId))
        }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        dataStore.edit { prefs ->
            prefs[KEY_THEME_MODE] = mode.name
        }
    }

    suspend fun setHapticsEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_HAPTICS_ENABLED] = enabled
        }
    }

    suspend fun setShowFieldProgressBar(show: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_SHOW_PROGRESS_BAR] = show
        }
    }

    suspend fun setFullScreenStudyEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_FULL_SCREEN_STUDY] = enabled
        }
    }

    suspend fun setMediaFolderTreeUri(uriString: String?) {
        dataStore.edit { prefs ->
            if (uriString.isNullOrBlank()) {
                prefs.remove(KEY_MEDIA_FOLDER_URI)
            } else {
                prefs[KEY_MEDIA_FOLDER_URI] = uriString
            }
        }
    }

    suspend fun setHasSeenWelcome(seen: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_HAS_SEEN_WELCOME] = seen
        }
    }

    suspend fun saveWidgetSnapshot(snapshot: WidgetStudySnapshot) {
        dataStore.edit { prefs ->
            prefs[KEY_WIDGET_SNAPSHOT] = json.encodeToString(snapshot)
            prefs[KEY_WIDGET_FIELD_INDEX] = snapshot.fieldIndex
        }
    }

    suspend fun getSelectedDeckIdOnce(): Long? = selectedDeckId.first()
    suspend fun getSelectedDeckNameOnce(): String? = selectedDeckName.first()
    suspend fun getWidgetSnapshotOnce(): WidgetStudySnapshot = widgetSnapshot.first()
}
