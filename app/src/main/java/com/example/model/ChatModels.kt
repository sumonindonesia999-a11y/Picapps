package com.example.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

const val DEFAULT_SYSTEM_PROMPT =
    "You are a helpful, precise assistant. Answer clearly and concisely. Use markdown formatting. Never repeat the user's question. Keep responses clean and well-structured."

enum class ChatMode {
    CHAT,
    IMAGE,
    VIDEO
}

enum class VideoAspectRatio(val apiValue: String, val label: String) {
    LANDSCAPE_16_9("16:9", "16:9 Landscape"),
    PORTRAIT_9_16("9:16", "9:16 Portrait")
}

enum class ThemePreference(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark")
}

data class ChatSettings(
    val temperature: Float = 0.7f,
    val maxTokens: Int = 2048,
    val systemPrompt: String = DEFAULT_SYSTEM_PROMPT,
    val themePreference: ThemePreference = ThemePreference.SYSTEM
)

@Keep
@IgnoreExtraProperties
data class Conversation(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val modelId: String = ModelCatalog.defaultModel.id,
    val lastMessagePreview: String = "",
    val messageCount: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    @DocumentId val id: String = "",
    val userId: String = "",
    val conversationId: String = "",
    val role: String = "user",
    val content: String = "",
    val modelId: String = "",
    val modelName: String = "",
    val messageType: String = "text",
    val hasAttachment: Boolean = false,
    val imagePrompt: String? = null,
    val localImagePath: String? = null,
    val videoPrompt: String? = null,
    val localVideoPath: String? = null,
    val videoAspectRatio: String? = null,
    val errorMessage: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null
)

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}
