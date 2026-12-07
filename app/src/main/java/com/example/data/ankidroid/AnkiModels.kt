package com.example.data.ankidroid

sealed interface AnkiConnectionStatus {
    data object Checking : AnkiConnectionStatus
    data object NotInstalled : AnkiConnectionStatus
    data object PermissionRequired : AnkiConnectionStatus
    data class ApiUnavailable(val reason: String) : AnkiConnectionStatus
    data class Connected(val packageName: String, val specVersion: Int) : AnkiConnectionStatus
}

data class AnkiDeck(
    val id: Long,
    val name: String,
    val newCount: Int = 0,
    val learnCount: Int = 0,
    val reviewCount: Int = 0
) {
    val totalDue: Int
        get() = newCount + learnCount + reviewCount
}

data class AnkiField(
    val index: Int,
    val name: String,
    val rawValue: String,
    val displayText: String
)

data class AnkiStudyCard(
    val noteId: Long,
    val cardOrd: Int,
    val deckId: Long,
    val modelId: Long,
    val modelName: String,
    val fields: List<AnkiField>,
    val tags: Set<String> = emptySet(),
    val buttonCount: Int = 4,
    val againInterval: String? = null,
    val goodInterval: String? = null
) {
    fun orderedFields(customOrder: List<String>): List<AnkiField> {
        if (customOrder.isEmpty()) return fields
        val byName = fields.associateBy { it.name }
        val ordered = mutableListOf<AnkiField>()
        val usedNames = mutableSetOf<String>()

        for (fieldName in customOrder) {
            val match = byName[fieldName]
            if (match != null && usedNames.add(fieldName)) {
                ordered.add(match)
            }
        }
        // Append any fields from this note type that weren't in the saved order
        for (field in fields) {
            if (usedNames.add(field.name)) {
                ordered.add(field)
            }
        }
        return ordered
    }
}

enum class AnkiReviewRating {
    AGAIN,
    GOOD;

    fun toAnkiEase(buttonCount: Int): Int = when (this) {
        AGAIN -> 1
        GOOD -> when (buttonCount) {
            4 -> 3
            3 -> 2
            2 -> 2
            else -> 3
        }
    }
}

sealed interface ReviewSubmissionResult {
    data object Success : ReviewSubmissionResult
    data class Failure(val message: String) : ReviewSubmissionResult
}

sealed interface NoteUpdateResult {
    data object Success : NoteUpdateResult
    data class Failure(val message: String) : NoteUpdateResult
}
