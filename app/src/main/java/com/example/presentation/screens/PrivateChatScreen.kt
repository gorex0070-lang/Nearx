package com.example.presentation.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.model.PrivateChat
import com.example.data.model.PrivateChatStatus
import com.example.data.model.UiState
import com.example.data.model.UserProfile
import com.example.domain.ImageCodec
import com.example.presentation.components.AiSmartReplyBottomSheet
import com.example.presentation.components.AiSummaryBottomSheet
import com.example.presentation.components.AvatarBadge
import com.example.presentation.components.ChatBubble
import com.example.presentation.components.ChatComposer
import com.example.presentation.components.EmptyIllustrationState
import com.example.presentation.components.ErrorStateBox
import com.example.presentation.components.LoadingStateBox
import com.example.presentation.components.OfflineBanner
import com.example.presentation.components.UserSafetyBottomSheet
import com.example.presentation.viewmodel.ChatAiHelperViewModel
import com.example.presentation.viewmodel.PrivateChatViewModel
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivateChatScreen(
    currentUserId: String,
    myProfile: UserProfile,
    mutedUserIds: Set<String>,
    isOnline: Boolean,
    viewModel: PrivateChatViewModel,
    aiHelperViewModel: ChatAiHelperViewModel,
    onBack: () -> Unit,
    onToggleMute: (targetUid: String, displayName: String, currentlyMuted: Boolean) -> Unit,
    onBlock: (targetUid: String, displayName: String, emoji: String, colorHex: String) -> Unit,
    onReport: (targetUid: String, reason: String, details: String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()

    val chatMetaState by viewModel.chatMeta.collectAsStateWithLifecycle()
    val messagesState by viewModel.messagesState.collectAsStateWithLifecycle()
    val replyTo by viewModel.replyTo.collectAsStateWithLifecycle()
    val summaryState by aiHelperViewModel.summaryState.collectAsStateWithLifecycle()
    val suggestionsState by aiHelperViewModel.suggestionsState.collectAsStateWithLifecycle()
    val polishState by aiHelperViewModel.polishState.collectAsStateWithLifecycle()

    var draft by remember { mutableStateOf("") }
    var pendingImage by remember { mutableStateOf("") }
    var showSafetySheet by remember { mutableStateOf(false) }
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

    val chatMeta: PrivateChat? = (chatMetaState as? UiState.Success)?.data
    val messages = (messagesState as? UiState.Success)?.data.orEmpty()
    val otherUid = chatMeta?.otherUid(currentUserId).orEmpty()
    val otherName = chatMeta?.otherName(currentUserId) ?: "Private Chat"
    val otherEmoji = chatMeta?.otherEmoji(currentUserId) ?: "👋"
    val otherColor = chatMeta?.otherColorHex(currentUserId) ?: "#0B6E73"
    val otherTyping = chatMeta?.typingUids?.any { it != currentUserId } == true

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
            viewModel.markUnreadAsRead(messages)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AvatarBadge(emoji = otherEmoji, colorHex = otherColor, size = 36.dp)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                text = otherName,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = when {
                                    otherTyping -> "typing…"
                                    chatMeta?.status == PrivateChatStatus.PENDING.name -> "Request pending"
                                    chatMeta?.status == PrivateChatStatus.DECLINED.name -> "Request declined"
                                    else -> "1-to-1 private chat"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (otherTyping) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (messages.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                showSummarySheet = true
                                aiHelperViewModel.summarize("Chat with $otherName", messages)
                            },
                            modifier = Modifier.testTag("dm_ai_summary_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = "Summarize conversation with Gemini",
                                tint = MaterialTheme.colorScheme.secondary
                            )
                        }
                    }
                    if (otherUid.isNotBlank()) {
                        IconButton(onClick = { showSafetySheet = true }) {
                            Icon(Icons.Rounded.MoreVert, contentDescription = "Safety options")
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

            when (chatMetaState) {
                is UiState.Loading -> LoadingStateBox("Opening chat…")
                is UiState.Error -> ErrorStateBox((chatMetaState as UiState.Error).message)
                is UiState.Success -> {
                    if (chatMeta != null && chatMeta.status == PrivateChatStatus.PENDING.name) {
                        val isRecipient = chatMeta.recipientId == currentUserId
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp)
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Text(
                                    text = if (isRecipient) "$otherName wants to message you" else "Request sent to $otherName",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = if (isRecipient) {
                                        "Accept to enable 1-to-1 messaging. Decline to prevent further requests."
                                    } else {
                                        "You can send messages once $otherName accepts your request."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                if (isRecipient) {
                                    Spacer(Modifier.height(10.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        OutlinedButton(
                                            onClick = { viewModel.respondToRequest(false) },
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.weight(1f)
                                        ) { Text("Decline") }
                                        Button(
                                            onClick = { viewModel.respondToRequest(true) },
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.weight(1f)
                                        ) { Text("Accept") }
                                    }
                                }
                            }
                        }
                    } else if (chatMeta?.status == PrivateChatStatus.DECLINED.name) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth().padding(14.dp)
                        ) {
                            Text(
                                text = "This chat request was declined and messaging is closed.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    }

                    if (messages.isEmpty()) {
                        Column(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            verticalArrangement = Arrangement.Center
                        ) {
                            EmptyIllustrationState(
                                title = if (chatMeta?.status == PrivateChatStatus.ACCEPTED.name) "Say hello!" else "Awaiting consent",
                                subtitle = "Private conversations are restricted to the two participants only."
                            )
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(vertical = 8.dp)
                        ) {
                            items(messages, key = { it.id }) { message ->
                                ChatBubble(
                                    message = message,
                                    isMine = message.senderId == currentUserId,
                                    myUserId = currentUserId,
                                    showSenderHeader = false,
                                    onReply = { viewModel.setReplyTo(message) },
                                    onReact = { emoji -> viewModel.toggleReaction(message, emoji) }
                                )
                            }
                        }
                    }

                    val canMessage = chatMeta?.status == PrivateChatStatus.ACCEPTED.name
                    ChatComposer(
                        text = draft,
                        onTextChange = {
                            draft = it
                            if (canMessage) viewModel.onDraftChanged(it)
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
                            val chat = chatMeta ?: return@ChatComposer
                            val body = draft
                            val img = pendingImage
                            draft = ""
                            pendingImage = ""
                            viewModel.sendMessage(chat, myProfile, body, img, isOnline)
                        },
                        enabled = canMessage,
                        placeholder = if (canMessage) "Write a private message…" else "Waiting for request acceptance",
                        onOpenAiAssist = {
                            showSmartReplySheet = true
                            aiHelperViewModel.resetPolish()
                            aiHelperViewModel.generateSuggestions("Chat with $otherName", messages, draft)
                        }
                    )
                }
            }
        }
    }

    if (showSummarySheet) {
        AiSummaryBottomSheet(
            title = "Chat with $otherName",
            summaryState = summaryState,
            onRetry = { aiHelperViewModel.summarize("Chat with $otherName", messages) },
            onDismiss = {
                showSummarySheet = false
                aiHelperViewModel.resetSummary()
            }
        )
    }

    if (showSmartReplySheet) {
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
                aiHelperViewModel.generateSuggestions("Chat with $otherName", messages, draft)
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

    if (showSafetySheet && otherUid.isNotBlank()) {
        val isMuted = otherUid in mutedUserIds
        UserSafetyBottomSheet(
            targetName = otherName,
            isMuted = isMuted,
            onDismiss = { showSafetySheet = false },
            onToggleMute = { onToggleMute(otherUid, otherName, isMuted) },
            onBlock = { onBlock(otherUid, otherName, otherEmoji, otherColor); onBack() },
            onReport = { reason, details -> onReport(otherUid, reason, details) }
        )
    }
}
