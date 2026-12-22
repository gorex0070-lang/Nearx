package com.example.presentation.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.model.DisplayMessage
import com.example.data.model.UiState
import com.example.data.model.UserProfile
import com.example.domain.ImageCodec
import com.example.presentation.components.AiSmartReplyBottomSheet
import com.example.presentation.components.AiSummaryBottomSheet
import com.example.presentation.components.ChatBubble
import com.example.presentation.components.ChatComposer
import com.example.presentation.components.EmptyIllustrationState
import com.example.presentation.components.ErrorStateBox
import com.example.presentation.components.LoadingStateBox
import com.example.presentation.components.OfflineBanner
import com.example.presentation.components.UserSafetyBottomSheet
import com.example.presentation.viewmodel.ChatAiHelperViewModel
import com.example.presentation.viewmodel.RoomChatViewModel
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatRoomScreen(
    roomId: String,
    fallbackRoomName: String,
    currentUserId: String,
    myProfile: UserProfile,
    blockedUserIds: Set<String>,
    mutedUserIds: Set<String>,
    isOnline: Boolean,
    viewModel: RoomChatViewModel,
    aiHelperViewModel: ChatAiHelperViewModel,
    onBack: () -> Unit,
    onToggleMute: (targetUid: String, displayName: String, currentlyMuted: Boolean) -> Unit,
    onBlock: (targetUid: String, displayName: String, emoji: String, colorHex: String) -> Unit,
    onReport: (targetUid: String, reason: String, details: String, roomId: String, messageId: String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()

    val roomMeta by viewModel.roomMeta.collectAsStateWithLifecycle()
    val messagesState by viewModel.messagesState.collectAsStateWithLifecycle()
    val replyTo by viewModel.replyTo.collectAsStateWithLifecycle()
    val summaryState by aiHelperViewModel.summaryState.collectAsStateWithLifecycle()
    val suggestionsState by aiHelperViewModel.suggestionsState.collectAsStateWithLifecycle()
    val polishState by aiHelperViewModel.polishState.collectAsStateWithLifecycle()

    var draft by remember { mutableStateOf("") }
    var pendingImage by remember { mutableStateOf("") }
    var safetyTarget by remember { mutableStateOf<DisplayMessage?>(null) }
    var showSummarySheet by remember { mutableStateOf(false) }
    var showSmartReplySheet by remember { mutableStateOf(false) }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val encoded = ImageCodec.encodeCompressedUri(context, uri, maxDimensionPx = 640)
                if (encoded != null) pendingImage = encoded
                else snackbarHostState.showSnackbar("Image too large to inline.")
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.toast.collect { snackbarHostState.showSnackbar(it) }
    }

    val visibleMessages = remember(messagesState, blockedUserIds, mutedUserIds) {
        (messagesState as? UiState.Success)?.data
            ?.filter { it.senderId !in blockedUserIds && it.senderId !in mutedUserIds }
            .orEmpty()
    }

    LaunchedEffect(visibleMessages.size) {
        if (visibleMessages.isNotEmpty()) {
            listState.animateScrollToItem(visibleMessages.lastIndex)
        }
    }

    val othersTyping = roomMeta?.typingUids?.any { it != currentUserId } == true

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = roomMeta?.name?.ifBlank { fallbackRoomName } ?: fallbackRoomName,
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = when {
                                othersTyping -> "Someone nearby is typing…"
                                roomMeta != null -> "${roomMeta!!.areaLabel} · ${roomMeta!!.radiusKm} km radius"
                                else -> "Public nearby room"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (othersTyping) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (visibleMessages.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                showSummarySheet = true
                                val title = roomMeta?.name?.ifBlank { fallbackRoomName } ?: fallbackRoomName
                                aiHelperViewModel.summarize(title, visibleMessages)
                            },
                            modifier = Modifier.testTag("room_ai_summary_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = "Summarize conversation with Gemini",
                                tint = MaterialTheme.colorScheme.secondary
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(innerPadding)
                .imePadding()
                .navigationBarsPadding()
        ) {
            OfflineBanner(isOnline = isOnline)

            when (messagesState) {
                is UiState.Loading -> LoadingStateBox("Loading messages…")
                is UiState.Error -> ErrorStateBox((messagesState as UiState.Error).message)
                is UiState.Success -> {
                    if (visibleMessages.isEmpty()) {
                        Column(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            verticalArrangement = Arrangement.Center
                        ) {
                            EmptyIllustrationState(
                                title = "Start the conversation",
                                subtitle = "Say hello to neighbors inside this zone. Exact locations are never shared."
                            )
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(vertical = 8.dp)
                        ) {
                            itemsIndexed(visibleMessages, key = { _, m -> m.id }) { index, message ->
                                val prev = visibleMessages.getOrNull(index - 1)
                                val showHeader = prev == null || prev.senderId != message.senderId
                                ChatBubble(
                                    message = message,
                                    isMine = message.senderId == currentUserId,
                                    myUserId = currentUserId,
                                    showSenderHeader = showHeader,
                                    onReply = { viewModel.setReplyTo(message) },
                                    onReact = { emoji -> viewModel.toggleReaction(message, emoji) },
                                    onOpenUserActions = if (message.senderId != currentUserId) {
                                        { safetyTarget = message }
                                    } else null,
                                    onDelete = if (message.senderId == currentUserId) {
                                        { viewModel.deleteMessage(message.id) }
                                    } else null
                                )
                            }
                        }
                    }
                }
            }

            ChatComposer(
                text = draft,
                onTextChange = {
                    draft = it
                    viewModel.onDraftChanged(it)
                },
                replyTo = replyTo,
                onCancelReply = { viewModel.setReplyTo(null) },
                pendingImageDataUrl = pendingImage,
                onClearImage = { pendingImage = "" },
                onPickImage = {
                    imagePicker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onSend = {
                    val body = draft
                    val img = pendingImage
                    draft = ""
                    pendingImage = ""
                    viewModel.sendMessage(myProfile, body, img, isOnline)
                },
                onOpenAiAssist = {
                    showSmartReplySheet = true
                    val title = roomMeta?.name?.ifBlank { fallbackRoomName } ?: fallbackRoomName
                    aiHelperViewModel.resetPolish()
                    aiHelperViewModel.generateSuggestions(title, visibleMessages, draft)
                }
            )
        }
    }

    if (showSummarySheet) {
        val title = roomMeta?.name?.ifBlank { fallbackRoomName } ?: fallbackRoomName
        AiSummaryBottomSheet(
            title = title,
            summaryState = summaryState,
            onRetry = { aiHelperViewModel.summarize(title, visibleMessages) },
            onDismiss = {
                showSummarySheet = false
                aiHelperViewModel.resetSummary()
            }
        )
    }

    if (showSmartReplySheet) {
        val title = roomMeta?.name?.ifBlank { fallbackRoomName } ?: fallbackRoomName
        AiSmartReplyBottomSheet(
            hasDraft = draft.isNotBlank(),
            suggestionsState = suggestionsState,
            polishState = polishState,
            onSelectSuggestion = { suggestion ->
                draft = suggestion
                viewModel.onDraftChanged(suggestion)
                showSmartReplySheet = false
                aiHelperViewModel.resetSuggestions()
                aiHelperViewModel.resetPolish()
            },
            onRefreshSuggestions = {
                aiHelperViewModel.generateSuggestions(title, visibleMessages, draft)
            },
            onPolishDraft = { aiHelperViewModel.polishDraft(draft) },
            onApplyPolish = { rewritten ->
                draft = rewritten
                viewModel.onDraftChanged(rewritten)
                showSmartReplySheet = false
                aiHelperViewModel.resetSuggestions()
                aiHelperViewModel.resetPolish()
            },
            onDismiss = {
                showSmartReplySheet = false
                aiHelperViewModel.resetSuggestions()
                aiHelperViewModel.resetPolish()
            }
        )
    }

    safetyTarget?.let { target ->
        val isMuted = target.senderId in mutedUserIds
        UserSafetyBottomSheet(
            targetName = target.senderName,
            isMuted = isMuted,
            onDismiss = { safetyTarget = null },
            onToggleMute = { onToggleMute(target.senderId, target.senderName, isMuted) },
            onBlock = {
                onBlock(
                    target.senderId,
                    target.senderName,
                    target.senderAvatarEmoji,
                    target.senderAvatarColorHex
                )
            },
            onReport = { reason, details ->
                onReport(target.senderId, reason, details, roomId, target.id)
            }
        )
    }
}
