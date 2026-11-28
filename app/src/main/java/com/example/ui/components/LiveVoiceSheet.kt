package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.ai.LiveVoiceState
import com.example.ai.LiveVoiceStatus
import com.example.model.ModelCatalog

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveVoiceSheet(
    state: LiveVoiceState,
    hasMicPermission: Boolean,
    onSelectVoice: (String) -> Unit,
    onStartOrGrantMic: () -> Unit,
    onStopVoice: () -> Unit,
    onClearTranscripts: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isLiveOrConnecting = state.status == LiveVoiceStatus.ACTIVE || state.status == LiveVoiceStatus.CONNECTING

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Live Voice Conversation",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${ModelCatalog.LIVE_VOICE_MODEL_NAME} · Natural bidirectional audio",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (state.turns.isNotEmpty() && !isLiveOrConnecting) {
                    IconButton(
                        onClick = onClearTranscripts,
                        modifier = Modifier.testTag("clear_voice_transcripts_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteSweep,
                            contentDescription = "Clear voice transcript",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Voice Picker Row (selectable when idle)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ModelCatalog.liveVoices.forEach { voice ->
                    val selected = state.selectedVoiceName == voice.id
                    FilterChip(
                        selected = selected,
                        enabled = !isLiveOrConnecting,
                        onClick = { onSelectVoice(voice.id) },
                        label = {
                            Text("${voice.label} · ${voice.tone}")
                        },
                        modifier = Modifier.testTag("voice_chip_${voice.id.lowercase()}")
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Animated Voice Orb
            VoiceStatusOrb(
                status = state.status,
                onClick = {
                    if (isLiveOrConnecting) onStopVoice() else onStartOrGrantMic()
                }
            )

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = when (state.status) {
                    LiveVoiceStatus.IDLE -> if (hasMicPermission) {
                        "Tap the microphone to start speaking"
                    } else {
                        "Tap to grant microphone access & start"
                    }
                    LiveVoiceStatus.CONNECTING -> "Connecting to Gemini 3.8 Live..."
                    LiveVoiceStatus.ACTIVE -> "Listening · Speak naturally or interrupt anytime"
                    LiveVoiceStatus.ERROR -> "Voice connection stopped"
                },
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            if (!state.errorMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.errorContainer)
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = state.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }

            // Live Transcripts Box
            val hasTranscripts = state.turns.isNotEmpty() ||
                state.liveUserDraft.isNotBlank() ||
                state.liveModelDraft.isNotBlank()

            if (hasTranscripts) {
                Spacer(modifier = Modifier.height(16.dp))
                val listState = rememberLazyListState()
                LaunchedEffect(state.turns.size, state.liveUserDraft.length, state.liveModelDraft.length) {
                    val count = state.turns.size +
                        (if (state.liveUserDraft.isNotBlank()) 1 else 0) +
                        (if (state.liveModelDraft.isNotBlank()) 1 else 0)
                    if (count > 0) {
                        listState.animateScrollToItem(count - 1)
                    }
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 100.dp, max = 210.dp)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(state.turns, key = { it.id }) { turn ->
                            TranscriptLine(speaker = turn.speaker, text = turn.text, isLive = false)
                        }
                        if (state.liveUserDraft.isNotBlank()) {
                            item(key = "draft_user") {
                                TranscriptLine(speaker = "You", text = state.liveUserDraft, isLive = true)
                            }
                        }
                        if (state.liveModelDraft.isNotBlank()) {
                            item(key = "draft_model") {
                                TranscriptLine(
                                    speaker = ModelCatalog.LIVE_VOICE_MODEL_NAME,
                                    text = state.liveModelDraft,
                                    isLive = true
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            if (isLiveOrConnecting) {
                Button(
                    onClick = onStopVoice,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("end_live_voice_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.CallEnd,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("End Voice Conversation")
                }
            } else {
                Button(
                    onClick = onStartOrGrantMic,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("start_live_voice_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Mic,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(if (hasMicPermission) "Start Voice Conversation" else "Enable Microphone & Start")
                }
            }
        }
    }
}

@Composable
private fun VoiceStatusOrb(
    status: LiveVoiceStatus,
    onClick: () -> Unit
) {
    val infiniteTransition = rememberInfiniteTransition(label = "voice_pulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = if (status == LiveVoiceStatus.ACTIVE) 1.18f else 1.04f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_scale"
    )

    Box(
        modifier = Modifier.size(104.dp),
        contentAlignment = Alignment.Center
    ) {
        if (status == LiveVoiceStatus.ACTIVE) {
            Box(
                modifier = Modifier
                    .size(96.dp)
                    .scale(pulseScale)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f))
            )
        }
        Box(
            modifier = Modifier
                .size(76.dp)
                .clip(CircleShape)
                .background(
                    if (status == LiveVoiceStatus.ACTIVE) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.primaryContainer
                )
                .clickable(onClick = onClick)
                .testTag("live_voice_orb_button"),
            contentAlignment = Alignment.Center
        ) {
            when (status) {
                LiveVoiceStatus.CONNECTING -> {
                    CircularProgressIndicator(
                        modifier = Modifier.size(28.dp),
                        strokeWidth = 3.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                LiveVoiceStatus.ACTIVE -> {
                    Icon(
                        imageVector = Icons.Filled.GraphicEq,
                        contentDescription = "Live voice active",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(34.dp)
                    )
                }
                else -> {
                    Icon(
                        imageVector = Icons.Filled.Mic,
                        contentDescription = "Start voice conversation",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(32.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun TranscriptLine(
    speaker: String,
    text: String,
    isLive: Boolean
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = if (isLive) "$speaker (live)" else speaker,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = if (speaker == "You") MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
