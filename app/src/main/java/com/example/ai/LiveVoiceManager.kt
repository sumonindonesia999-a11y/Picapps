package com.example.ai

import android.annotation.SuppressLint
import android.util.Log
import com.example.model.ModelCatalog
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.AudioTranscriptionConfig
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.LiveSession
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.Voice
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.liveAudioConversationConfig
import com.google.firebase.ai.type.liveGenerationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class LiveVoiceStatus {
    IDLE,
    CONNECTING,
    ACTIVE,
    ERROR
}

data class VoiceTranscriptTurn(
    val id: Long,
    val speaker: String,
    val text: String
)

data class LiveVoiceState(
    val status: LiveVoiceStatus = LiveVoiceStatus.IDLE,
    val selectedVoiceName: String = ModelCatalog.liveVoices.first().id,
    val liveUserDraft: String = "",
    val liveModelDraft: String = "",
    val turns: List<VoiceTranscriptTurn> = emptyList(),
    val errorMessage: String? = null
)

@OptIn(PublicPreviewAPI::class)
class LiveVoiceManager(
    private val scope: CoroutineScope
) {
    private val _state = MutableStateFlow(LiveVoiceState())
    val state: StateFlow<LiveVoiceState> = _state.asStateFlow()

    private var activeSession: LiveSession? = null
    private var sessionJob: Job? = null
    private var nextTurnId = 1L

    fun selectVoice(voiceName: String) {
        if (_state.value.status == LiveVoiceStatus.IDLE || _state.value.status == LiveVoiceStatus.ERROR) {
            _state.update { it.copy(selectedVoiceName = voiceName, errorMessage = null) }
        }
    }

    @SuppressLint("MissingPermission")
    fun startConversation(systemPrompt: String) {
        if (_state.value.status == LiveVoiceStatus.CONNECTING || _state.value.status == LiveVoiceStatus.ACTIVE) {
            return
        }

        val voiceName = _state.value.selectedVoiceName
        sessionJob?.cancel()
        sessionJob = scope.launch(Dispatchers.IO) {
            _state.update {
                it.copy(
                    status = LiveVoiceStatus.CONNECTING,
                    liveUserDraft = "",
                    liveModelDraft = "",
                    errorMessage = null
                )
            }

            try {
                val liveModel = Firebase.ai(backend = GenerativeBackend.googleAI()).liveModel(
                    modelName = ModelCatalog.LIVE_VOICE_MODEL_ID,
                    generationConfig = liveGenerationConfig {
                        responseModality = ResponseModality.AUDIO
                        speechConfig = SpeechConfig(voice = Voice(voiceName))
                        inputAudioTranscription = AudioTranscriptionConfig()
                        outputAudioTranscription = AudioTranscriptionConfig()
                    },
                    systemInstruction = content {
                        text(systemPrompt.ifBlank { "You are a helpful, concise voice assistant." })
                    }
                )

                val session = liveModel.connect()
                activeSession = session
                _state.update { it.copy(status = LiveVoiceStatus.ACTIVE) }

                val audioConfig = liveAudioConversationConfig {
                    enableInterruptions = true
                    transcriptHandler = { inputTranscript, outputTranscript ->
                        val userText = inputTranscript?.text.orEmpty()
                        val modelText = outputTranscript?.text.orEmpty()
                        _state.update { current ->
                            var updatedTurns = current.turns
                            var nextUserDraft = current.liveUserDraft
                            var nextModelDraft = current.liveModelDraft

                            if (userText.isNotBlank()) {
                                if (current.liveModelDraft.isNotBlank()) {
                                    updatedTurns = updatedTurns + VoiceTranscriptTurn(
                                        id = nextTurnId++,
                                        speaker = ModelCatalog.LIVE_VOICE_MODEL_NAME,
                                        text = current.liveModelDraft.trim()
                                    )
                                    nextModelDraft = ""
                                }
                                nextUserDraft = (nextUserDraft + userText).trimStart()
                            }

                            if (modelText.isNotBlank()) {
                                if (nextUserDraft.isNotBlank()) {
                                    updatedTurns = updatedTurns + VoiceTranscriptTurn(
                                        id = nextTurnId++,
                                        speaker = "You",
                                        text = nextUserDraft.trim()
                                    )
                                    nextUserDraft = ""
                                }
                                nextModelDraft = (nextModelDraft + modelText).trimStart()
                            }

                            current.copy(
                                liveUserDraft = nextUserDraft,
                                liveModelDraft = nextModelDraft,
                                turns = updatedTurns.takeLast(40)
                            )
                        }
                    }
                    goAwayHandler = {
                        _state.update {
                            it.copy(errorMessage = "Voice session reached server time limit and ended.")
                        }
                        stopConversation()
                    }
                }

                session.startAudioConversation(audioConfig)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Live voice conversation failed", e)
                cleanupSessionLocked()
                _state.update {
                    it.copy(
                        status = LiveVoiceStatus.ERROR,
                        errorMessage = e.localizedMessage ?: "Failed to connect live voice session."
                    )
                }
            }
        }
    }

    fun stopConversation() {
        sessionJob?.cancel()
        sessionJob = null
        scope.launch(Dispatchers.IO) {
            cleanupSessionLocked()
            _state.update { current ->
                var updatedTurns = current.turns
                if (current.liveUserDraft.isNotBlank()) {
                    updatedTurns = updatedTurns + VoiceTranscriptTurn(
                        id = nextTurnId++,
                        speaker = "You",
                        text = current.liveUserDraft.trim()
                    )
                }
                if (current.liveModelDraft.isNotBlank()) {
                    updatedTurns = updatedTurns + VoiceTranscriptTurn(
                        id = nextTurnId++,
                        speaker = ModelCatalog.LIVE_VOICE_MODEL_NAME,
                        text = current.liveModelDraft.trim()
                    )
                }
                current.copy(
                    status = LiveVoiceStatus.IDLE,
                    liveUserDraft = "",
                    liveModelDraft = "",
                    turns = updatedTurns.takeLast(40)
                )
            }
        }
    }

    fun clearTranscripts() {
        _state.update {
            it.copy(
                liveUserDraft = "",
                liveModelDraft = "",
                turns = emptyList(),
                errorMessage = null
            )
        }
    }

    private suspend fun cleanupSessionLocked() {
        val session = activeSession ?: return
        activeSession = null
        runCatching {
            if (session.isAudioConversationActive()) {
                session.stopAudioConversation()
            }
        }
        runCatching {
            if (!session.isClosed()) {
                session.close()
            }
        }
    }

    companion object {
        private const val TAG = "LiveVoiceManager"
    }
}
