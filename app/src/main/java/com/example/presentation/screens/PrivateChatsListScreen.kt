package com.example.presentation.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.PrivateChat
import com.example.data.model.PrivateChatStatus
import com.example.data.model.UiState
import com.example.presentation.components.AvatarBadge
import com.example.presentation.components.EmptyIllustrationState
import com.example.presentation.components.ErrorStateBox
import com.example.presentation.components.LoadingStateBox
import com.example.presentation.components.OfflineBanner

@Composable
fun PrivateChatsListScreen(
    currentUserId: String,
    chatsState: UiState<List<PrivateChat>>,
    isOnline: Boolean,
    onOpenChat: (String) -> Unit,
    onRespondRequest: (chatId: String, accept: Boolean) -> Unit,
    onGoDiscover: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Text(
            text = "Private Chats",
            style = MaterialTheme.typography.headlineLarge,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp)
        )
        OfflineBanner(isOnline = isOnline)

        when (chatsState) {
            is UiState.Loading -> LoadingStateBox("Loading conversations…")
            is UiState.Error -> ErrorStateBox(chatsState.message)
            is UiState.Success -> {
                val chats = chatsState.data.filter { it.status != PrivateChatStatus.DECLINED.name }
                if (chats.isEmpty()) {
                    EmptyIllustrationState(
                        title = "No private chats yet",
                        subtitle = "Tap any neighbor on the Discover tab to send a consent-based 1-to-1 request.",
                        imageRes = R.drawable.img_empty_rooms_1797879127158,
                        actionLabel = "Discover neighbors",
                        onAction = onGoDiscover
                    )
                } else {
                    val incoming = chats.filter {
                        it.status == PrivateChatStatus.PENDING.name && it.recipientId == currentUserId
                    }
                    val active = chats.filter { it.status == PrivateChatStatus.ACCEPTED.name }
                    val sent = chats.filter {
                        it.status == PrivateChatStatus.PENDING.name && it.requesterId == currentUserId
                    }

                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (incoming.isNotEmpty()) {
                            item {
                                Text(
                                    text = "Pending requests",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                            items(incoming, key = { "in_${it.id}" }) { chat ->
                                ChatListCard(
                                    chat = chat,
                                    myUid = currentUserId,
                                    badge = "Request",
                                    onClick = { onOpenChat(chat.id) },
                                    footer = {
                                        Spacer(Modifier.height(10.dp))
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedButton(
                                                onClick = { onRespondRequest(chat.id, false) },
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.weight(1f)
                                            ) { Text("Decline") }
                                            Button(
                                                onClick = { onRespondRequest(chat.id, true) },
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.weight(1f)
                                            ) { Text("Accept") }
                                        }
                                    }
                                )
                            }
                        }

                        if (active.isNotEmpty()) {
                            item {
                                Text(
                                    text = "Conversations",
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                            }
                            items(active, key = { "act_${it.id}" }) { chat ->
                                ChatListCard(
                                    chat = chat,
                                    myUid = currentUserId,
                                    badge = null,
                                    onClick = { onOpenChat(chat.id) }
                                )
                            }
                        }

                        if (sent.isNotEmpty()) {
                            item {
                                Text(
                                    text = "Awaiting acceptance",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                            }
                            items(sent, key = { "sent_${it.id}" }) { chat ->
                                ChatListCard(
                                    chat = chat,
                                    myUid = currentUserId,
                                    badge = "Sent",
                                    onClick = { onOpenChat(chat.id) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatListCard(
    chat: PrivateChat,
    myUid: String,
    badge: String?,
    onClick: () -> Unit,
    footer: (@Composable () -> Unit)? = null
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .testTag("private_chat_card_${chat.id}")
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AvatarBadge(
                    emoji = chat.otherEmoji(myUid),
                    colorHex = chat.otherColorHex(myUid),
                    size = 48.dp,
                    showOnlineDot = chat.status == PrivateChatStatus.ACCEPTED.name
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = chat.otherName(myUid),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (badge != null) {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = badge,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = chat.lastMessageText.ifBlank {
                            when (chat.status) {
                                PrivateChatStatus.PENDING.name -> "Waiting for consent before messaging"
                                else -> "Tap to say hello"
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            footer?.invoke()
        }
    }
}
