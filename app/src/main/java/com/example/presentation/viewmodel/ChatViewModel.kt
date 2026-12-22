package com.example.presentation.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.firebase.friendlyFirestoreMessage
import com.example.data.model.ChatRoom
import com.example.data.model.DisplayMessage
import com.example.data.model.PrivateChat
import com.example.data.model.UiState
import com.example.data.model.UserProfile
import com.example.data.repository.PrivateChatRepository
import com.example.data.repository.RoomChatRepository
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class RoomChatViewModel(
    private val currentUserId: String,
    private val roomId: String,
    private val roomRepo: RoomChatRepository,
    isOnlineFlow: StateFlow<Boolean>
) : ViewModel() {

    private val _replyTo = MutableStateFlow<DisplayMessage?>(null)
    val replyTo: StateFlow<DisplayMessage?> = _replyTo.asStateFlow()

    private val _toast = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val toast: SharedFlow<String> = _toast.asSharedFlow()

    private var typingJob: Job? = null

    val roomMeta: StateFlow<ChatRoom?> = roomRepo.observeRoomMeta(currentUserId, roomId)
        .catch { error ->
            val fs = generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
            if (fs == null && error is CancellationException) throw error
            Log.w(TAG, "Room meta error", fs ?: error)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    val messagesState: StateFlow<UiState<List<DisplayMessage>>> = combine(
        isOnlineFlow.flatMapLatest { online ->
            if (online) roomRepo.observeRoomMessages(currentUserId, roomId)
            else roomRepo.observeCachedRoomMessages(roomId)
        }.catch { error ->
            val fs = generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
            if (fs == null && error is CancellationException) throw error
            emitAllFallback(error)
        },
        roomRepo.observePendingRoomMessages(roomId)
    ) { live, pending ->
        (live + pending).sortedBy { it.timestampMillis }
    }
        .map<List<DisplayMessage>, UiState<List<DisplayMessage>>> { UiState.Success(it) }
        .catch { error ->
            val fs = generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
            if (fs == null && error is CancellationException) throw error
            emit(UiState.Error(friendlyFirestoreMessage(fs ?: error)))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    private suspend fun kotlinx.coroutines.flow.FlowCollector<List<DisplayMessage>>.emitAllFallback(error: Throwable) {
        Log.w(TAG, "Falling back to Room cache for room $roomId", error)
        roomRepo.observeCachedRoomMessages(roomId).collect { emit(it) }
    }

    fun setReplyTo(message: DisplayMessage?) {
        _replyTo.value = message
    }

    fun onDraftChanged(text: String) {
        typingJob?.cancel()
        if (text.isBlank()) {
            viewModelScope.launch { roomRepo.setTyping(roomId, false) }
            return
        }
        typingJob = viewModelScope.launch {
            roomRepo.setTyping(roomId, true)
            delay(2500L)
            roomRepo.setTyping(roomId, false)
        }
    }

    fun sendMessage(profile: UserProfile, text: String, imageDataUrl: String, online: Boolean) {
        val reply = _replyTo.value
        _replyTo.value = null
        viewModelScope.launch {
            roomRepo.setTyping(roomId, false)
            roomRepo.sendRoomMessage(roomId, profile, text, imageDataUrl, reply, online)
                .onSuccess {
                    if (!online) _toast.emit("Queued offline — will sync automatically")
                }
                .onFailure { _toast.emit(friendlyFirestoreMessage(it)) }
        }
    }

    fun toggleReaction(message: DisplayMessage, emoji: String) {
        if (message.pendingSync) return
        viewModelScope.launch {
            roomRepo.toggleReaction(roomId, message.id, emoji, message.reactions)
                .onFailure { _toast.emit(friendlyFirestoreMessage(it)) }
        }
    }

    fun deleteMessage(messageId: String) {
        viewModelScope.launch {
            roomRepo.deleteRoomMessage(roomId, messageId)
                .onFailure { _toast.emit(friendlyFirestoreMessage(it)) }
        }
    }

    override fun onCleared() {
        super.onCleared()
        typingJob?.cancel()
    }

    private companion object {
        const val TAG = "RoomChatVM"
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class PrivateChatViewModel(
    private val currentUserId: String,
    private val chatId: String,
    private val privateRepo: PrivateChatRepository,
    isOnlineFlow: StateFlow<Boolean>
) : ViewModel() {

    private val _replyTo = MutableStateFlow<DisplayMessage?>(null)
    val replyTo: StateFlow<DisplayMessage?> = _replyTo.asStateFlow()

    private val _toast = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val toast: SharedFlow<String> = _toast.asSharedFlow()

    private var typingJob: Job? = null

    val chatMeta: StateFlow<UiState<PrivateChat?>> = privateRepo.observePrivateChatMeta(currentUserId, chatId)
        .map<PrivateChat?, UiState<PrivateChat?>> { UiState.Success(it) }
        .catch { error ->
            val fs = generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
            if (fs == null && error is CancellationException) throw error
            emit(UiState.Error(friendlyFirestoreMessage(fs ?: error)))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    val messagesState: StateFlow<UiState<List<DisplayMessage>>> = combine(
        combine(isOnlineFlow, chatMeta) { online, meta -> online to (meta as? UiState.Success)?.data }
            .flatMapLatest { (online, chat) ->
                if (online && chat != null) {
                    privateRepo.observePrivateMessages(
                        currentUserId, chatId,
                        chat.otherEmoji(currentUserId),
                        chat.otherColorHex(currentUserId)
                    )
                } else {
                    privateRepo.observeCachedPrivateMessages(chatId)
                }
            }.catch { error ->
                val fs = generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
                if (fs == null && error is CancellationException) throw error
                privateRepo.observeCachedPrivateMessages(chatId).collect { emit(it) }
            },
        privateRepo.observePendingPrivateMessages(chatId)
    ) { live, pending ->
        (live + pending).sortedBy { it.timestampMillis }
    }
        .map<List<DisplayMessage>, UiState<List<DisplayMessage>>> { UiState.Success(it) }
        .catch { error ->
            val fs = generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
            if (fs == null && error is CancellationException) throw error
            emit(UiState.Error(friendlyFirestoreMessage(fs ?: error)))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    fun setReplyTo(message: DisplayMessage?) {
        _replyTo.value = message
    }

    fun markUnreadAsRead(messages: List<DisplayMessage>) {
        val unreadIds = messages.filter { it.senderId != currentUserId && !it.pendingSync }.map { it.id }
        if (unreadIds.isEmpty()) return
        viewModelScope.launch { privateRepo.markMessagesRead(chatId, unreadIds) }
    }

    fun onDraftChanged(text: String) {
        typingJob?.cancel()
        if (text.isBlank()) {
            viewModelScope.launch { privateRepo.setTyping(chatId, false) }
            return
        }
        typingJob = viewModelScope.launch {
            privateRepo.setTyping(chatId, true)
            delay(2500L)
            privateRepo.setTyping(chatId, false)
        }
    }

    fun sendMessage(chat: PrivateChat, profile: UserProfile, text: String, imageDataUrl: String, online: Boolean) {
        val reply = _replyTo.value
        _replyTo.value = null
        viewModelScope.launch {
            privateRepo.setTyping(chatId, false)
            privateRepo.sendPrivateMessage(chat, profile, text, imageDataUrl, reply, online)
                .onSuccess {
                    if (!online) _toast.emit("Queued offline — will sync automatically")
                }
                .onFailure { _toast.emit(friendlyFirestoreMessage(it)) }
        }
    }

    fun toggleReaction(message: DisplayMessage, emoji: String) {
        if (message.pendingSync) return
        viewModelScope.launch {
            privateRepo.toggleReaction(chatId, message.id, emoji, message.reactions)
                .onFailure { _toast.emit(friendlyFirestoreMessage(it)) }
        }
    }

    fun respondToRequest(accept: Boolean) {
        viewModelScope.launch {
            privateRepo.respondToChatRequest(chatId, accept)
                .onFailure { _toast.emit(friendlyFirestoreMessage(it)) }
        }
    }

    override fun onCleared() {
        super.onCleared()
        typingJob?.cancel()
    }
}
