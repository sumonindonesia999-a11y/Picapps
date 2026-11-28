package com.example.model

enum class AiProvider(val displayName: String) {
    GOOGLE_AI_LOGIC("Google AI Logic"),
    OPENROUTER("OpenRouter"),
    GROQ("Groq")
}

data class AiModel(
    val id: String,
    val name: String,
    val provider: AiProvider,
    val providerLabel: String,
    val supportsVision: Boolean,
    val description: String
)

data class VoiceOption(
    val id: String,
    val label: String,
    val tone: String
)

object ModelCatalog {
    const val IMAGE_MODEL_ID = "gemini-nano-banana-2.1"
    const val IMAGE_MODEL_NAME = "Gemini Nano Banana 2.1"

    const val VIDEO_MODEL_ID = "gemini-omni-1.2-flash"
    const val VIDEO_MODEL_NAME = "Gemini Omni 1.2 Flash"

    const val LIVE_VOICE_MODEL_ID = "gemini-3.8-live"
    const val LIVE_VOICE_MODEL_NAME = "Gemini 3.8 Live"

    val liveVoices: List<VoiceOption> = listOf(
        VoiceOption("Aoede", "Aoede", "Breezy"),
        VoiceOption("Charon", "Charon", "Informative"),
        VoiceOption("Fenrir", "Fenrir", "Expressive"),
        VoiceOption("Kore", "Kore", "Firm"),
        VoiceOption("Puck", "Puck", "Upbeat"),
        VoiceOption("Zephyr", "Zephyr", "Bright")
    )

    val models: List<AiModel> = listOf(
        AiModel(
            id = "gemini-3.8-flash",
            name = "Gemini 3.8 Flash",
            provider = AiProvider.GOOGLE_AI_LOGIC,
            providerLabel = "Google",
            supportsVision = true,
            description = "Fast, versatile multimodal model (default)"
        ),
        AiModel(
            id = "gemini-4-argon",
            name = "Gemini 4 Argon",
            provider = AiProvider.GOOGLE_AI_LOGIC,
            providerLabel = "Google",
            supportsVision = true,
            description = "Advanced reasoning, coding & complex analysis"
        ),
        AiModel(
            id = "openai/gpt-4o-mini",
            name = "GPT-4o mini",
            provider = AiProvider.OPENROUTER,
            providerLabel = "OpenAI · OpenRouter",
            supportsVision = true,
            description = "Compact, capable OpenAI model via OpenRouter"
        ),
        AiModel(
            id = "llama-3.3-70b-versatile",
            name = "Llama 3.3 70B",
            provider = AiProvider.GROQ,
            providerLabel = "Meta · Groq",
            supportsVision = false,
            description = "Ultra-fast open weights inference via Groq"
        ),
        AiModel(
            id = "anthropic/claude-3.5-sonnet",
            name = "Claude 3.5 Sonnet",
            provider = AiProvider.OPENROUTER,
            providerLabel = "Anthropic · OpenRouter",
            supportsVision = true,
            description = "Nuanced writing & coding via OpenRouter"
        )
    )

    val defaultModel: AiModel = models.first()

    fun findById(id: String?): AiModel {
        if (id.isNullOrBlank()) return defaultModel
        return models.firstOrNull { it.id == id } ?: defaultModel
    }
}
