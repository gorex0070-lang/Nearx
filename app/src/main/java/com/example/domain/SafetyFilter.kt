package com.example.domain

/**
 * Basic client-side profanity masking and sliding-window rate limiter to protect
 * neighborhood chat rooms from spam and abusive messages.
 */
object SafetyFilter {
    private val blockedTerms = setOf(
        "fuck", "shit", "bitch", "asshole", "bastard", "damn", "crap",
        "dick", "piss", "slut", "whore", "idiot", "moron", "retard"
    )

    private val wordRegex = Regex("\\b[a-zA-Z]+\\b")

    fun filterProfanity(input: String, enabled: Boolean): String {
        if (!enabled || input.isBlank()) return input
        return wordRegex.replace(input) { match ->
            val word = match.value
            if (blockedTerms.contains(word.lowercase())) {
                if (word.length <= 2) "**" else word.first() + "*".repeat(word.length - 1)
            } else {
                word
            }
        }
    }

    /** Sliding-window rate limiter: max 5 messages per 10 seconds. */
    class RateLimiter(
        private val maxMessages: Int = 5,
        private val windowMillis: Long = 10_000L
    ) {
        private val timestamps = ArrayDeque<Long>()

        @Synchronized
        fun canSend(nowMillis: Long = System.currentTimeMillis()): Boolean {
            prune(nowMillis)
            return timestamps.size < maxMessages
        }

        @Synchronized
        fun recordSend(nowMillis: Long = System.currentTimeMillis()) {
            prune(nowMillis)
            timestamps.addLast(nowMillis)
        }

        @Synchronized
        fun retryAfterSeconds(nowMillis: Long = System.currentTimeMillis()): Int {
            prune(nowMillis)
            if (timestamps.size < maxMessages) return 0
            val oldest = timestamps.firstOrNull() ?: return 0
            val remainingMs = (oldest + windowMillis - nowMillis).coerceAtLeast(0L)
            return ((remainingMs + 999L) / 1000L).toInt().coerceAtLeast(1)
        }

        private fun prune(nowMillis: Long) {
            while (timestamps.isNotEmpty() && nowMillis - timestamps.first() > windowMillis) {
                timestamps.removeFirst()
            }
        }
    }

    val reportReasons = listOf(
        "Spam or scam",
        "Harassment or bullying",
        "Inappropriate content",
        "Sharing personal info",
        "Impersonation",
        "Other safety concern"
    )
}
