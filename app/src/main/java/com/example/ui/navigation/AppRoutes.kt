package com.example.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
data object WelcomeRoute

@Serializable
data object DashboardRoute

@Serializable
data object DecksRoute

@Serializable
data class StudyRoute(
    val deckId: Long,
    val deckName: String
)

@Serializable
data class FieldOrderRoute(
    val deckId: Long? = null,
    val deckName: String? = null
)

@Serializable
data object SettingsRoute
