package com.example.ui

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.ai.AiChatClient
import com.example.ai.LiveVoiceManager
import com.example.ai.LiveVoiceState
import com.example.data.ChatRepository
import com.example.data.SettingsRepository
import com.example.model.AiModel
import com.example.model.ChatMessage
import com.example.model.ChatMode
import com.example.model.ChatSettings
import com.example.model.Conversation
import com.example.model.ModelCatalog
import com.example.model.UiState
import com.example.model.VideoAspectRatio
import com.example.util.ImageHelper
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class StreamingBubble(
    val conversationId: String,
    val modelId: String,
    val modelName: String,
    val text: String,
    val isImageGeneration: Boolean = false,
    val imagePrompt: String? = null,
    val isVideoGeneration: Boolean = false,
    val videoPrompt: String? = null,
    val videoAspectRatio: String? = null,
    val progressMessage: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModel(
    private val appContext: Context,
    private val chatRepository: ChatRepository,
    private val settingsRepository: SettingsRepository,
    private val aiChatClient: AiChatClient,
    private val currentUserId: String
) : ViewModel() {

    private val liveVoiceManager = LiveVoiceManager(viewModelScope)
    val liveVoiceState: StateFlow<LiveVoiceState> = liveVoiceManager.state

    val settings: StateFlow<ChatSettings> = settingsRepository.settingsFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = ChatSettings()
        )

    val conversationsState: StateFlow<UiState<List<Conversation>>> =
        chatRepository.observeConversations(currentUserId)
            .map<List<Conversation>, UiState<List<Conversation>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing conversations", rootError)
                emit(UiState.Error(rootError.message ?: "Failed to load chat history"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading
            )

    private val _activeConversationId = MutableStateFlow<String?>(null)
    val activeConversationId: StateFlow<String?> = _activeConversationId.asStateFlow()

    val messagesState: StateFlow<UiState<List<ChatMessage>>> = _activeConversationId
        .flatMapLatest { convId ->
            if (convId == null) {
                flowOf(UiState.Success(emptyList()))
            } else {
                chatRepository.observeMessages(currentUserId, convId)
                    .map<List<ChatMessage>, UiState<List<ChatMessage>>> { UiState.Success(it) }
                    .catch { error ->
                        val firestoreError = generateSequence(error) { it.cause }
                            .filterIsInstance<FirebaseFirestoreException>()
                            .firstOrNull()
                        if (firestoreError == null && error is CancellationException) throw error
                        val rootError = firestoreError ?: error
                        Log.w(TAG, "Error observing messages", rootError)
                        emit(UiState.Error(rootError.message ?: "Failed to load messages"))
                    }
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Success(emptyList())
        )

    private val _selectedModel = MutableStateFlow(ModelCatalog.defaultModel)
    val selectedModel: StateFlow<AiModel> = _selectedModel.asStateFlow()

    private val _chatMode = MutableStateFlow(ChatMode.CHAT)
    val chatMode: StateFlow<ChatMode> = _chatMode.asStateFlow()

    private val _videoAspectRatio = MutableStateFlow(VideoAspectRatio.LANDSCAPE_16_9)
    val videoAspectRatio: StateFlow<VideoAspectRatio> = _videoAspectRatio.asStateFlow()

    private val _pendingAttachmentPath = MutableStateFlow<String?>(null)
    val pendingAttachmentPath: StateFlow<String?> = _pendingAttachmentPath.asStateFlow()

    private val _streamingBubble = MutableStateFlow<StreamingBubble?>(null)
    val streamingBubble: StateFlow<StreamingBubble?> = _streamingBubble.asStateFlow()

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private var activeGenerationJob: Job? = null

    fun selectModel(model: AiModel) {
        _selectedModel.value = model
        val convId = _activeConversationId.value
        if (convId != null) {
            viewModelScope.launch {
                chatRepository.updateConversationModel(convId, model.id)
            }
        }
    }

    fun setChatMode(mode: ChatMode) {
        _chatMode.value = mode
    }

    fun setVideoAspectRatio(ratio: VideoAspectRatio) {
        _videoAspectRatio.value = ratio
    }

    fun selectLiveVoice(voiceName: String) {
        liveVoiceManager.selectVoice(voiceName)
    }

    fun startVoiceConversation() {
        liveVoiceManager.startConversation(settings.value.systemPrompt)
    }

    fun stopVoiceConversation() {
        liveVoiceManager.stopConversation()
    }

    fun clearLiveVoiceTranscripts() {
        liveVoiceManager.clearTranscripts()
    }

    fun selectConversation(conversation: Conversation) {
        if (conversation.id == _activeConversationId.value) return
        stopGeneration()
        _activeConversationId.value = conversation.id
        _selectedModel.value = ModelCatalog.findById(conversation.modelId)
        _pendingAttachmentPath.value = null
    }

    fun startNewChat() {
        stopGeneration()
        _activeConversationId.value = null
        _pendingAttachmentPath.value = null
    }

    fun deleteConversation(conversationId: String) {
        viewModelScope.launch {
            if (_activeConversationId.value == conversationId) {
                stopGeneration()
                _activeConversationId.value = null
            }
            val result = chatRepository.deleteConversation(conversationId)
            result.onFailure { err ->
                _statusMessage.value = err.localizedMessage ?: "Failed to delete conversation."
            }
        }
    }

    fun attachImageFromPicker(uri: Uri) {
        viewModelScope.launch {
            val savedPath = ImageHelper.copyAndDownscaleAttachment(appContext, uri)
            if (savedPath != null) {
                _pendingAttachmentPath.value = savedPath
            } else {
                _statusMessage.value = "Could not load selected image."
            }
        }
    }

    fun editExistingImage(localPath: String) {
        _pendingAttachmentPath.value = localPath
        _chatMode.value = ChatMode.IMAGE
        _statusMessage.value = "Image attached for editing. Describe the changes you want."
    }

    fun clearPendingAttachment() {
        _pendingAttachmentPath.value = null
    }

    fun saveGeneratedImageToGallery(localPath: String) {
        viewModelScope.launch {
            val result = ImageHelper.saveImageToGallery(appContext, localPath)
            result.fold(
                onSuccess = { fileName ->
                    _statusMessage.value = "Saved to Pictures/PrismChat/$fileName"
                },
                onFailure = { err ->
                    _statusMessage.value = err.localizedMessage ?: "Failed to save image."
                }
            )
        }
    }

    fun saveGeneratedVideoToGallery(localPath: String) {
        viewModelScope.launch {
            val result = ImageHelper.saveVideoToGallery(appContext, localPath)
            result.fold(
                onSuccess = { fileName ->
                    _statusMessage.value = "Saved to Movies/PrismChat/$fileName"
                },
                onFailure = { err ->
                    _statusMessage.value = err.localizedMessage ?: "Failed to save video."
                }
            )
        }
    }

    fun updateSettings(newSettings: ChatSettings) {
        viewModelScope.launch {
            settingsRepository.updateSettings(newSettings)
        }
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun sendMessage(rawPrompt: String) {
        val prompt = rawPrompt.trim()
        val attachmentPath = _pendingAttachmentPath.value
        if (prompt.isEmpty() && attachmentPath == null) return
        if (_isGenerating.value) return

        val currentMode = _chatMode.value
        val activeModel = _selectedModel.value
        val selectedRatio = _videoAspectRatio.value
        val currentSettings = settings.value
        val historySnapshot = (messagesState.value as? UiState.Success)?.data ?: emptyList()

        _pendingAttachmentPath.value = null

        activeGenerationJob = viewModelScope.launch {
            _isGenerating.value = true
            try {
                val convId = ensureConversation(
                    titleHint = prompt.ifBlank {
                        when (currentMode) {
                            ChatMode.IMAGE -> "Image edit"
                            ChatMode.VIDEO -> "Video prompt"
                            ChatMode.CHAT -> "Image prompt"
                        }
                    },
                    modelId = activeModel.id
                ) ?: return@launch

                val userContent = prompt.ifBlank { "Analyze this image." }
                chatRepository.addMessage(
                    conversationId = convId,
                    role = "user",
                    content = userContent,
                    modelId = activeModel.id,
                    modelName = activeModel.name,
                    messageType = "text",
                    hasAttachment = attachmentPath != null && currentMode != ChatMode.VIDEO,
                    localImagePath = if (currentMode != ChatMode.VIDEO) attachmentPath else null
                ).onFailure { err ->
                    _statusMessage.value = err.localizedMessage ?: "Failed to save message."
                    return@launch
                }

                val attachedBitmap = if (currentMode != ChatMode.VIDEO) {
                    ImageHelper.loadBitmapFromPath(attachmentPath)
                } else {
                    null
                }

                when (currentMode) {
                    ChatMode.IMAGE -> runImageGeneration(
                        convId = convId,
                        prompt = userContent,
                        referenceBitmap = attachedBitmap
                    )

                    ChatMode.VIDEO -> runVideoGeneration(
                        convId = convId,
                        prompt = userContent,
                        aspectRatio = selectedRatio
                    )

                    ChatMode.CHAT -> runStreamingChat(
                        convId = convId,
                        model = activeModel,
                        history = historySnapshot,
                        userPrompt = userContent,
                        attachedBitmap = attachedBitmap,
                        chatSettings = currentSettings
                    )
                }
            } finally {
                _streamingBubble.value = null
                _isGenerating.value = false
            }
        }
    }

    fun stopGeneration() {
        val job = activeGenerationJob ?: return
        if (!job.isActive) return
        val partial = _streamingBubble.value
        job.cancel()
        activeGenerationJob = null
        _streamingBubble.value = null
        _isGenerating.value = false

        if (partial != null && !partial.isImageGeneration && !partial.isVideoGeneration && partial.text.isNotBlank()) {
            viewModelScope.launch {
                chatRepository.addMessage(
                    conversationId = partial.conversationId,
                    role = "assistant",
                    content = partial.text,
                    modelId = partial.modelId,
                    modelName = partial.modelName,
                    messageType = "text",
                    hasAttachment = false
                )
            }
        }
    }

    override fun onCleared() {
        liveVoiceManager.stopConversation()
        super.onCleared()
    }

    private suspend fun ensureConversation(titleHint: String, modelId: String): String? {
        val existing = _activeConversationId.value
        if (existing != null) return existing

        val title = titleHint.replace("\n", " ").trim().take(48).ifBlank { "New Chat" }
        val result = chatRepository.createConversation(
            title = title,
            modelId = modelId,
            lastMessagePreview = titleHint.take(120)
        )
        return result.fold(
            onSuccess = { newId ->
                _activeConversationId.value = newId
                newId
            },
            onFailure = { err ->
                _statusMessage.value = err.localizedMessage ?: "Failed to create conversation."
                null
            }
        )
    }

    private suspend fun runStreamingChat(
        convId: String,
        model: AiModel,
        history: List<ChatMessage>,
        userPrompt: String,
        attachedBitmap: android.graphics.Bitmap?,
        chatSettings: ChatSettings
    ) {
        val buffer = StringBuilder()
        _streamingBubble.value = StreamingBubble(
            conversationId = convId,
            modelId = model.id,
            modelName = model.name,
            text = ""
        )

        try {
            aiChatClient.streamChatResponse(
                model = model,
                history = history,
                userPrompt = userPrompt,
                attachedBitmap = attachedBitmap,
                settings = chatSettings
            ).collect { chunk ->
                buffer.append(chunk)
                _streamingBubble.value = StreamingBubble(
                    conversationId = convId,
                    modelId = model.id,
                    modelName = model.name,
                    text = buffer.toString()
                )
            }

            val finalText = buffer.toString().trimEnd()
            if (finalText.isNotBlank()) {
                chatRepository.addMessage(
                    conversationId = convId,
                    role = "assistant",
                    content = finalText,
                    modelId = model.id,
                    modelName = model.name,
                    messageType = "text",
                    hasAttachment = false
                )
            } else {
                chatRepository.addMessage(
                    conversationId = convId,
                    role = "assistant",
                    content = "No response was returned by ${model.name}.",
                    modelId = model.id,
                    modelName = model.name,
                    messageType = "text",
                    hasAttachment = false,
                    errorMessage = "Empty response from model."
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Chat streaming failed for ${model.id}", e)
            val errMsg = e.localizedMessage ?: "Failed to generate response."
            val partial = buffer.toString().trimEnd()
            chatRepository.addMessage(
                conversationId = convId,
                role = "assistant",
                content = partial,
                modelId = model.id,
                modelName = model.name,
                messageType = "text",
                hasAttachment = false,
                errorMessage = errMsg
            )
        }
    }

    private suspend fun runImageGeneration(
        convId: String,
        prompt: String,
        referenceBitmap: android.graphics.Bitmap?
    ) {
        _streamingBubble.value = StreamingBubble(
            conversationId = convId,
            modelId = ModelCatalog.IMAGE_MODEL_ID,
            modelName = ModelCatalog.IMAGE_MODEL_NAME,
            text = "",
            isImageGeneration = true,
            imagePrompt = prompt,
            progressMessage = if (referenceBitmap != null) {
                "Editing image with ${ModelCatalog.IMAGE_MODEL_NAME}..."
            } else {
                "Creating image with ${ModelCatalog.IMAGE_MODEL_NAME}..."
            }
        )

        val result = aiChatClient.generateImage(prompt = prompt, referenceBitmap = referenceBitmap)
        result.fold(
            onSuccess = { savedPath ->
                chatRepository.addMessage(
                    conversationId = convId,
                    role = "assistant",
                    content = if (referenceBitmap != null) "Edited image" else "Generated image",
                    modelId = ModelCatalog.IMAGE_MODEL_ID,
                    modelName = ModelCatalog.IMAGE_MODEL_NAME,
                    messageType = "image",
                    hasAttachment = true,
                    imagePrompt = prompt,
                    localImagePath = savedPath
                )
            },
            onFailure = { err ->
                chatRepository.addMessage(
                    conversationId = convId,
                    role = "assistant",
                    content = "",
                    modelId = ModelCatalog.IMAGE_MODEL_ID,
                    modelName = ModelCatalog.IMAGE_MODEL_NAME,
                    messageType = "image",
                    hasAttachment = false,
                    imagePrompt = prompt,
                    errorMessage = err.localizedMessage ?: "Image generation failed."
                )
            }
        )
    }

    private suspend fun runVideoGeneration(
        convId: String,
        prompt: String,
        aspectRatio: VideoAspectRatio
    ) {
        _streamingBubble.value = StreamingBubble(
            conversationId = convId,
            modelId = ModelCatalog.VIDEO_MODEL_ID,
            modelName = ModelCatalog.VIDEO_MODEL_NAME,
            text = "",
            isVideoGeneration = true,
            videoPrompt = prompt,
            videoAspectRatio = aspectRatio.apiValue,
            progressMessage = "Starting ${aspectRatio.apiValue} video generation..."
        )

        val result = aiChatClient.generateVideo(
            prompt = prompt,
            aspectRatio = aspectRatio.apiValue,
            onProgress = { statusText ->
                _streamingBubble.value = _streamingBubble.value?.copy(progressMessage = statusText)
            }
        )
        result.fold(
            onSuccess = { savedPath ->
                chatRepository.addMessage(
                    conversationId = convId,
                    role = "assistant",
                    content = "Generated ${aspectRatio.apiValue} video",
                    modelId = ModelCatalog.VIDEO_MODEL_ID,
                    modelName = ModelCatalog.VIDEO_MODEL_NAME,
                    messageType = "video",
                    hasAttachment = true,
                    videoPrompt = prompt,
                    localVideoPath = savedPath,
                    videoAspectRatio = aspectRatio.apiValue
                )
            },
            onFailure = { err ->
                chatRepository.addMessage(
                    conversationId = convId,
                    role = "assistant",
                    content = "",
                    modelId = ModelCatalog.VIDEO_MODEL_ID,
                    modelName = ModelCatalog.VIDEO_MODEL_NAME,
                    messageType = "video",
                    hasAttachment = false,
                    videoPrompt = prompt,
                    videoAspectRatio = aspectRatio.apiValue,
                    errorMessage = err.localizedMessage ?: "Video generation failed."
                )
            }
        )
    }

    companion object {
        private const val TAG = "ChatViewModel"
        private const val STOP_TIMEOUT_MILLIS = 5000L

        fun provideFactory(
            appContext: Context,
            databaseId: String,
            currentUserId: String
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val db = FirebaseFirestore.getInstance(databaseId)
                ChatViewModel(
                    appContext = appContext.applicationContext,
                    chatRepository = ChatRepository(db),
                    settingsRepository = SettingsRepository(appContext.applicationContext),
                    aiChatClient = AiChatClient(appContext.applicationContext),
                    currentUserId = currentUserId
                )
            }
        }
    }
}
