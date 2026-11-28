package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.ai.LiveVoiceStatus
import com.example.model.ChatMode
import com.example.model.UiState
import com.example.ui.ChatViewModel
import com.example.ui.components.ChatInputBar
import com.example.ui.components.ChatMessageItem
import com.example.ui.components.LiveVoiceSheet
import com.example.ui.components.MessageSkeletonLoader
import com.example.ui.components.ModelSelector
import com.example.ui.components.SettingsSheet
import com.example.ui.components.SidebarDrawerContent
import com.example.ui.components.StreamingAssistantBubble
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainChatScreen(
    viewModel: ChatViewModel,
    userDisplayName: String,
    userEmail: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val snackbarHostState = remember { SnackbarHostState() }
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val conversationsState by viewModel.conversationsState.collectAsStateWithLifecycle()
    val activeConversationId by viewModel.activeConversationId.collectAsStateWithLifecycle()
    val messagesState by viewModel.messagesState.collectAsStateWithLifecycle()
    val selectedModel by viewModel.selectedModel.collectAsStateWithLifecycle()
    val chatMode by viewModel.chatMode.collectAsStateWithLifecycle()
    val videoAspectRatio by viewModel.videoAspectRatio.collectAsStateWithLifecycle()
    val liveVoiceState by viewModel.liveVoiceState.collectAsStateWithLifecycle()
    val pendingAttachmentPath by viewModel.pendingAttachmentPath.collectAsStateWithLifecycle()
    val streamingBubble by viewModel.streamingBubble.collectAsStateWithLifecycle()
    val isGenerating by viewModel.isGenerating.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()

    var inputText by remember { mutableStateOf("") }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showLiveVoiceSheet by remember { mutableStateOf(false) }
    var hasMicPermission by remember(context) {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { granted ->
            hasMicPermission = granted
            if (granted) {
                viewModel.startVoiceConversation()
            } else {
                scope.launch {
                    snackbarHostState.showSnackbar("Microphone permission is needed for Live Voice conversations.")
                }
            }
        }
    )

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = { uri ->
            if (uri != null) {
                viewModel.attachImageFromPicker(uri)
            }
        }
    )

    LaunchedEffect(statusMessage) {
        val msg = statusMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    BackHandler(enabled = drawerState.isOpen) {
        scope.launch { drawerState.close() }
    }

    val isVoiceLive = liveVoiceState.status == LiveVoiceStatus.ACTIVE ||
        liveVoiceState.status == LiveVoiceStatus.CONNECTING

    ModalNavigationDrawer(
        drawerState = drawerState,
        modifier = modifier,
        drawerContent = {
            SidebarDrawerContent(
                conversationsState = conversationsState,
                activeConversationId = activeConversationId,
                userDisplayName = userDisplayName,
                userEmail = userEmail,
                onNewChat = {
                    viewModel.startNewChat()
                    scope.launch { drawerState.close() }
                },
                onSelectConversation = { conv ->
                    viewModel.selectConversation(conv)
                    scope.launch { drawerState.close() }
                },
                onDeleteConversation = { convId ->
                    viewModel.deleteConversation(convId)
                },
                onSignOut = {
                    viewModel.stopVoiceConversation()
                    scope.launch { drawerState.close() }
                    signOutUser(credentialManager, scope)
                }
            )
        }
    ) {
        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    ),
                    navigationIcon = {
                        IconButton(
                            onClick = { scope.launch { drawerState.open() } },
                            modifier = Modifier.testTag("open_sidebar_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Menu,
                                contentDescription = "Open chat history"
                            )
                        }
                    },
                    title = {
                        ModelSelector(
                            selectedModel = selectedModel,
                            onSelectModel = { model -> viewModel.selectModel(model) }
                        )
                    },
                    actions = {
                        IconButton(
                            onClick = { showLiveVoiceSheet = true },
                            modifier = Modifier.testTag("topbar_live_voice_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.GraphicEq,
                                contentDescription = "Live voice conversation",
                                tint = if (isVoiceLive) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = { showSettingsSheet = true },
                            modifier = Modifier.testTag("open_settings_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Settings,
                                contentDescription = "Settings"
                            )
                        }
                    }
                )
            },
            bottomBar = {
                ChatInputBar(
                    inputText = inputText,
                    onInputTextChange = { inputText = it },
                    selectedModelName = selectedModel.name,
                    supportsVision = selectedModel.supportsVision,
                    chatMode = chatMode,
                    onModeChange = { viewModel.setChatMode(it) },
                    videoAspectRatio = videoAspectRatio,
                    onVideoAspectRatioChange = { viewModel.setVideoAspectRatio(it) },
                    isVoiceLiveActive = isVoiceLive,
                    onOpenVoiceLiveClick = { showLiveVoiceSheet = true },
                    pendingAttachmentPath = pendingAttachmentPath,
                    onClearAttachment = { viewModel.clearPendingAttachment() },
                    onAttachImageClick = {
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    isGenerating = isGenerating,
                    onSendClick = {
                        val textToSend = inputText
                        inputText = ""
                        viewModel.sendMessage(textToSend)
                    },
                    onStopClick = { viewModel.stopGeneration() }
                )
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .background(MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.TopCenter
            ) {
                when (val state = messagesState) {
                    is UiState.Loading -> {
                        MessageSkeletonLoader(
                            modifier = Modifier.widthIn(max = 760.dp)
                        )
                    }

                    is UiState.Error -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = state.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    is UiState.Success -> {
                        val messages = state.data
                        val activeStreaming = streamingBubble?.takeIf {
                            it.conversationId == activeConversationId
                        }

                        if (messages.isEmpty() && activeStreaming == null) {
                            EmptyChatWelcomeState(
                                selectedModelName = selectedModel.name,
                                chatMode = chatMode,
                                onQuickPromptClick = { prompt ->
                                    inputText = prompt
                                },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .widthIn(max = 680.dp)
                            )
                        } else {
                            val listState = rememberLazyListState()
                            val lastContentLen = messages.lastOrNull()?.content?.length ?: 0
                            LaunchedEffect(
                                messages.size,
                                lastContentLen,
                                activeStreaming?.text?.length,
                                activeStreaming?.progressMessage
                            ) {
                                val totalItems = messages.size + if (activeStreaming != null) 1 else 0
                                if (totalItems > 0) {
                                    listState.animateScrollToItem(totalItems - 1)
                                }
                            }

                            LazyColumn(
                                state = listState,
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                                modifier = Modifier
                                    .fillMaxSize()
                                    .widthIn(max = 760.dp)
                                    .testTag("chat_message_list")
                            ) {
                                items(
                                    items = messages,
                                    key = { it.id.ifEmpty { it.hashCode() } }
                                ) { msg ->
                                    ChatMessageItem(
                                        message = msg,
                                        onDownloadImage = { path ->
                                            viewModel.saveGeneratedImageToGallery(path)
                                        },
                                        onEditImage = { path ->
                                            viewModel.editExistingImage(path)
                                        },
                                        onDownloadVideo = { path ->
                                            viewModel.saveGeneratedVideoToGallery(path)
                                        }
                                    )
                                }

                                if (activeStreaming != null) {
                                    item(key = "streaming_bubble") {
                                        StreamingAssistantBubble(streaming = activeStreaming)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showLiveVoiceSheet) {
        LiveVoiceSheet(
            state = liveVoiceState,
            hasMicPermission = hasMicPermission,
            onSelectVoice = { voiceName -> viewModel.selectLiveVoice(voiceName) },
            onStartOrGrantMic = {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                hasMicPermission = granted
                if (granted) {
                    viewModel.startVoiceConversation()
                } else {
                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            },
            onStopVoice = { viewModel.stopVoiceConversation() },
            onClearTranscripts = { viewModel.clearLiveVoiceTranscripts() },
            onDismiss = {
                viewModel.stopVoiceConversation()
                showLiveVoiceSheet = false
            }
        )
    }

    if (showSettingsSheet) {
        SettingsSheet(
            currentSettings = settings,
            onSave = { updated -> viewModel.updateSettings(updated) },
            onDismiss = { showSettingsSheet = false }
        )
    }
}

@Composable
private fun EmptyChatWelcomeState(
    selectedModelName: String,
    chatMode: ChatMode,
    onQuickPromptClick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val suggestions = when (chatMode) {
        ChatMode.IMAGE -> listOf(
            "A serene misty alpine lake at sunrise, minimalist editorial photography",
            "Isometric 3D glass prism floating over slate waves, soft studio light",
            "Warm architectural sketch of a sunlit Japanese library"
        )
        ChatMode.VIDEO -> listOf(
            "Cinematic aerial drone glide over bioluminescent ocean waves at twilight",
            "Close-up slow motion rain droplets falling onto neon-lit cobblestones",
            "Time-lapse of wildflowers blooming across a misty mountain meadow"
        )
        ChatMode.CHAT -> listOf(
            "Explain Kotlin structured concurrency with a short code example",
            "Compare REST vs GraphQL vs gRPC in a clean markdown table",
            "Write a Python function to parse and validate JSON safely"
        )
    }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Image(
            painter = painterResource(id = R.drawable.ic_launcher_art_1795870879174),
            contentDescription = "PrismChat logo",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(60.dp)
                .clip(RoundedCornerShape(16.dp))
        )

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = when (chatMode) {
                ChatMode.IMAGE -> "Image Studio"
                ChatMode.VIDEO -> "Video Studio"
                ChatMode.CHAT -> "How can I help today?"
            },
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = when (chatMode) {
                ChatMode.IMAGE -> "Create or attach an image to edit with Gemini Nano Banana 2.1"
                ChatMode.VIDEO -> "Powered by Gemini Omni 1.2 Flash · Choose 16:9 or 9:16"
                ChatMode.CHAT -> "Using $selectedModelName · Or tap Voice for live conversation"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(24.dp))

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            suggestions.forEachIndexed { index, prompt ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .border(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant,
                            RoundedCornerShape(14.dp)
                        )
                        .clickable { onQuickPromptClick(prompt) }
                        .testTag("starter_prompt_$index")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = prompt,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}
