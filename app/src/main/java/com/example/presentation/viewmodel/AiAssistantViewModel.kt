package com.example.presentation.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.firebase.GeminiAiService
import com.example.data.model.DisplayMessage
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.content
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class AiGuideMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val isStreaming: Boolean = false
)

sealed interface AiTextUiState {
    data object Idle : AiTextUiState
    data object Loading : AiTextUiState
    data class Streaming(val text: String) : AiTextUiState
    data class Success(val text: String) : AiTextUiState
    data class Error(val message: String) : AiTextUiState
}

sealed interface AiSuggestionsUiState {
    data object Idle : AiSuggestionsUiState
    data object Loading : AiSuggestionsUiState
    data class Success(val suggestions: List<String>) : AiSuggestionsUiState
    data class Error(val message: String) : AiSuggestionsUiState
}

class AiAssistantViewModel(
    private val aiService: GeminiAiService = GeminiAiService(),
    private val areaLabel: String = "your area"
) : ViewModel() {

    private companion object {
        const val TAG = "AiAssistantVM"
    }

    private val conversationHistory = mutableListOf<Content>()
    private var messageCounter = 0

    private val _messages = MutableStateFlow<List<AiGuideMessage>>(emptyList())
    val messages: StateFlow<List<AiGuideMessage>> = _messages.asStateFlow()

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    fun sendMessage(rawPrompt: String) {
        val userText = rawPrompt.trim()
        if (userText.isEmpty() || _isGenerating.value) return

        val promptForModel = if (conversationHistory.isEmpty() && areaLabel.isNotBlank()) {
            "Approximate area: $areaLabel.\n\n$userText"
        } else {
            userText
        }

        val userMsgId = "u_${++messageCounter}"
        val aiMsgId = "a_${++messageCounter}"
        _messages.value = _messages.value + AiGuideMessage(id = userMsgId, isUser = true, text = userText) +
            AiGuideMessage(id = aiMsgId, isUser = false, text = "", isStreaming = true)
        _isGenerating.value = true
        _error.value = null

        viewModelScope.launch {
            try {
                val replyText = aiService.sendGuideMessageStream(
                    history = conversationHistory.toList(),
                    userPrompt = promptForModel,
                    onPartialText = { partial ->
                        _messages.value = _messages.value.map { msg ->
                            if (msg.id == aiMsgId) msg.copy(text = partial, isStreaming = true) else msg
                        }
                    }
                )
                if (replyText.isNotBlank()) {
                    conversationHistory.add(content("user") { text(promptForModel) })
                    conversationHistory.add(content("model") { text(replyText) })
                    _messages.value = _messages.value.map { msg ->
                        if (msg.id == aiMsgId) msg.copy(text = replyText, isStreaming = false) else msg
                    }
                } else {
                    removeMessage(aiMsgId)
                    _error.value = "Gemini returned an empty response. Please try again."
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "AI guide request timed out after fallback", e)
                removeMessage(aiMsgId)
                _error.value = "Request timed out. Please try again."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "AI guide generation failed", e)
                removeMessage(aiMsgId)
                _error.value = e.localizedMessage ?: "Couldn't reach Gemini right now. Please try again."
            } finally {
                _isGenerating.value = false
            }
        }
    }

    fun clearConversation() {
        if (_isGenerating.value) return
        conversationHistory.clear()
        _messages.value = emptyList()
        _error.value = null
    }

    fun dismissError() {
        _error.value = null
    }

    private fun removeMessage(id: String) {
        _messages.value = _messages.value.filterNot { it.id == id }
    }
}

class ChatAiHelperViewModel(
    private val aiService: GeminiAiService = GeminiAiService()
) : ViewModel() {

    private companion object {
        const val TAG = "ChatAiHelperVM"
    }

    private val _summaryState = MutableStateFlow<AiTextUiState>(AiTextUiState.Idle)
    val summaryState: StateFlow<AiTextUiState> = _summaryState.asStateFlow()

    private val _suggestionsState = MutableStateFlow<AiSuggestionsUiState>(AiSuggestionsUiState.Idle)
    val suggestionsState: StateFlow<AiSuggestionsUiState> = _suggestionsState.asStateFlow()

    private val _polishState = MutableStateFlow<AiTextUiState>(AiTextUiState.Idle)
    val polishState: StateFlow<AiTextUiState> = _polishState.asStateFlow()

    fun summarize(contextTitle: String, messages: List<DisplayMessage>) {
        if (messages.isEmpty()) {
            _summaryState.value = AiTextUiState.Error("No messages to summarize yet.")
            return
        }
        viewModelScope.launch {
            _summaryState.value = AiTextUiState.Loading
            try {
                val fullText = aiService.summarizeConversationStream(
                    contextTitle = contextTitle,
                    messages = messages,
                    onPartialText = { partial ->
                        _summaryState.value = AiTextUiState.Streaming(partial)
                    }
                )
                if (fullText.isNotBlank()) {
                    _summaryState.value = AiTextUiState.Success(fullText)
                } else {
                    _summaryState.value = AiTextUiState.Error("Gemini returned an empty summary.")
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Summary timed out", e)
                _summaryState.value = AiTextUiState.Error("Summary timed out. Please try again.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Summary generation failed", e)
                _summaryState.value = AiTextUiState.Error(
                    e.localizedMessage ?: "Couldn't generate summary."
                )
            }
        }
    }

    fun generateSuggestions(contextTitle: String, messages: List<DisplayMessage>, draftHint: String = "") {
        viewModelScope.launch {
            _suggestionsState.value = AiSuggestionsUiState.Loading
            try {
                val items = aiService.suggestReplies(contextTitle, messages, draftHint)
                if (items.isNotEmpty()) {
                    _suggestionsState.value = AiSuggestionsUiState.Success(items)
                } else {
                    _suggestionsState.value = AiSuggestionsUiState.Error("No suggestions returned.")
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Suggestions timed out", e)
                _suggestionsState.value = AiSuggestionsUiState.Error("Suggestion request timed out. Please try again.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Suggestion generation failed", e)
                _suggestionsState.value = AiSuggestionsUiState.Error(
                    e.localizedMessage ?: "Couldn't generate suggestions."
                )
            }
        }
    }

    fun polishDraft(draft: String) {
        val cleaned = draft.trim()
        if (cleaned.isEmpty()) return
        viewModelScope.launch {
            _polishState.value = AiTextUiState.Loading
            try {
                val rewritten = aiService.polishDraftStream(
                    draft = cleaned,
                    onPartialText = { partial ->
                        _polishState.value = AiTextUiState.Streaming(partial)
                    }
                )
                if (rewritten.isNotBlank()) {
                    _polishState.value = AiTextUiState.Success(rewritten)
                } else {
                    _polishState.value = AiTextUiState.Error("Gemini returned an empty rewrite.")
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Polish draft timed out", e)
                _polishState.value = AiTextUiState.Error("Rewrite timed out. Please try again.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Polish draft failed", e)
                _polishState.value = AiTextUiState.Error(
                    e.localizedMessage ?: "Couldn't rewrite your message."
                )
            }
        }
    }

    fun resetSummary() {
        _summaryState.value = AiTextUiState.Idle
    }

    fun resetSuggestions() {
        _suggestionsState.value = AiSuggestionsUiState.Idle
    }

    fun resetPolish() {
        _polishState.value = AiTextUiState.Idle
    }
}
