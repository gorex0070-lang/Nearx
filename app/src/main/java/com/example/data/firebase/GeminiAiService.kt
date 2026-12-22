package com.example.data.firebase

import android.util.Log
import com.example.data.model.DisplayMessage
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

/**
 * Provides Gemini-powered features via Firebase AI Logic with App Check attestation.
 * Uses gemini-4-hydrogen (ThinkingLevel.LOW) with automatic transient failover to
 * gemini-3.5-flash-lite (ThinkingLevel.MINIMAL).
 */
class GeminiAiService {

    private companion object {
        const val TAG = "GeminiAiService"
        const val PRIMARY_MODEL = "gemini-4-hydrogen"
        const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
        const val PRIMARY_TIMEOUT_MS = 25_000L
        const val FALLBACK_TIMEOUT_MS = 35_000L

        val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
        val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
        val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
            "unavailable",
            "overloaded",
            "high demand",
            "resource exhausted",
            "resource_exhausted",
            "quota",
            "rate limit",
            "too many requests",
            "deadline exceeded",
        )
    }

    private val smartReplySchema = Schema.obj(
        properties = mapOf(
            "suggestions" to Schema.array(
                items = Schema.string(description = "A concise, natural, friendly reply (under 14 words)"),
                description = "Exactly 3 suggested replies or icebreakers"
            )
        )
    )

    private val guideSystemInstruction = content {
        text(
            "You are the NearChat AI Guide, a helpful and privacy-first assistant inside a " +
                "hyperlocal neighborhood chat app. Help users write friendly room topics, " +
                "conversation icebreakers, event blurbs, and local community ideas using only " +
                "their approximate area label when provided. Never ask for or invent exact GPS " +
                "coordinates, street addresses, or personal contact details. Keep answers crisp, " +
                "warm, and easy to read on mobile."
        )
    }

    private fun createTextModel(
        modelName: String,
        level: ThinkingLevel,
        systemInstruction: Content? = null
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        },
        systemInstruction = systemInstruction
    )

    private fun createStructuredRepliesModel(
        modelName: String,
        level: ThinkingLevel
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            responseMimeType = "application/json"
            responseSchema = smartReplySchema
            maxOutputTokens = 4096
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        }
    )

    private val primaryGuideModel by lazy {
        createTextModel(PRIMARY_MODEL, ThinkingLevel.LOW, guideSystemInstruction)
    }

    private val fallbackGuideModel by lazy {
        createTextModel(FALLBACK_MODEL, ThinkingLevel.MINIMAL, guideSystemInstruction)
    }

    private val primarySummaryModel by lazy {
        createTextModel(PRIMARY_MODEL, ThinkingLevel.LOW)
    }

    private val fallbackSummaryModel by lazy {
        createTextModel(FALLBACK_MODEL, ThinkingLevel.MINIMAL)
    }

    private val primaryRepliesModel by lazy {
        createStructuredRepliesModel(PRIMARY_MODEL, ThinkingLevel.LOW)
    }

    private val fallbackRepliesModel by lazy {
        createStructuredRepliesModel(FALLBACK_MODEL, ThinkingLevel.MINIMAL)
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    /**
     * Streams a multi-turn reply from the NearChat AI Local Guide.
     */
    suspend fun sendGuideMessageStream(
        history: List<Content>,
        userPrompt: String,
        onPartialText: (String) -> Unit
    ): String = runWithFallback(primaryGuideModel, fallbackGuideModel) { model ->
        val chat = model.startChat(history = history)
        val buffer = StringBuilder()
        chat.sendMessageStream(userPrompt).collect { chunk ->
            val delta = chunk.text
            if (!delta.isNullOrEmpty()) {
                buffer.append(delta)
                onPartialText(buffer.toString())
            }
        }
        buffer.toString()
    }

    /**
     * Streams a concise catch-up summary of recent messages in a room or private chat.
     */
    suspend fun summarizeConversationStream(
        contextTitle: String,
        messages: List<DisplayMessage>,
        onPartialText: (String) -> Unit
    ): String {
        val transcript = formatTranscript(messages)
        val prompt = """
            Summarize the following recent conversation from "$contextTitle" for someone catching up.
            Keep it concise (3–5 short bullet points max), highlight any plans, questions, or key topics,
            and stay strictly faithful to what was actually said. Do not invent facts.

            Messages:
            $transcript
        """.trimIndent()

        return runWithFallback(primarySummaryModel, fallbackSummaryModel) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                    onPartialText(buffer.toString())
                }
            }
            buffer.toString()
        }
    }

    /**
     * Generates 3 structured smart replies or conversation icebreakers using JSON responseSchema.
     */
    suspend fun suggestReplies(
        contextTitle: String,
        messages: List<DisplayMessage>,
        draftHint: String = ""
    ): List<String> {
        val transcript = formatTranscript(messages.takeLast(12))
        val prompt = buildString {
            appendLine("You are helping a user reply inside a chat called \"$contextTitle\".")
            if (transcript.isNotBlank()) {
                appendLine("Recent messages:")
                appendLine(transcript)
                appendLine("Return exactly 3 natural, friendly, concise reply options.")
            } else {
                appendLine("There are no messages yet.")
                appendLine("Return exactly 3 warm, casual conversation icebreakers to start chatting.")
            }
            if (draftHint.isNotBlank()) {
                appendLine("The user started typing: \"$draftHint\". Incorporate or polish that intent.")
            }
        }

        val jsonString = runWithFallback(primaryRepliesModel, fallbackRepliesModel) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                buffer.append(chunk.text.orEmpty())
            }
            buffer.toString()
        }

        if (jsonString.isBlank()) {
            throw IllegalStateException("Model returned an empty response.")
        }

        val json = JSONObject(jsonString)
        val arr = json.getJSONArray("suggestions")
        val list = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val item = arr.optString(i).trim()
            if (item.isNotEmpty()) list.add(item)
        }
        return list.take(3)
    }

    /**
     * Streams a polished, friendly rewrite of the user's draft message.
     */
    suspend fun polishDraftStream(
        draft: String,
        onPartialText: (String) -> Unit
    ): String {
        val prompt = """
            Rewrite this chat message so it sounds warm, clear, and concise while keeping the exact same meaning.
            Reply with ONLY the rewritten message text and no quotes or preamble.

            Message: $draft
        """.trimIndent()

        return runWithFallback(primarySummaryModel, fallbackSummaryModel) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                    onPartialText(buffer.toString())
                }
            }
            buffer.toString().trim()
        }
    }

    private fun formatTranscript(messages: List<DisplayMessage>): String {
        return messages
            .filter { it.text.isNotBlank() || it.imageDataUrl.isNotBlank() }
            .takeLast(30)
            .joinToString("\n") { msg ->
                val body = msg.text.ifBlank { "[shared a photo]" }
                "${msg.senderName}: $body"
            }
    }
}
