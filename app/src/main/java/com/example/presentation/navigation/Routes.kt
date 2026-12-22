package com.example.presentation.navigation

import android.net.Uri

object Routes {
    const val ROOMS = "rooms"
    const val DISCOVER = "discover"
    const val CHATS = "chats"
    const val SETTINGS = "settings"
    const val PROFILE_SETUP = "profile_setup"
    const val BLOCKED_USERS = "blocked_users"
    const val AI_ASSISTANT = "ai_assistant"
    const val ROOM_CHAT = "room_chat/{roomId}/{roomName}"
    const val PRIVATE_CHAT = "private_chat/{chatId}"

    fun roomChat(roomId: String, roomName: String): String =
        "room_chat/${Uri.encode(roomId)}/${Uri.encode(roomName)}"

    fun privateChat(chatId: String): String =
        "private_chat/${Uri.encode(chatId)}"
}
