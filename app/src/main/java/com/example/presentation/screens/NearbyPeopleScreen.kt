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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.NearbyPerson
import com.example.data.model.PresenceProfile
import com.example.data.model.PrivateChat
import com.example.data.model.PrivateChatStatus
import com.example.data.model.UiState
import com.example.domain.GeoHashUtil
import com.example.presentation.components.AvatarBadge
import com.example.presentation.components.DistanceBadge
import com.example.presentation.components.EmptyIllustrationState
import com.example.presentation.components.ErrorStateBox
import com.example.presentation.components.GhostModeBanner
import com.example.presentation.components.LoadingStateBox
import com.example.presentation.components.OfflineBanner
import com.example.presentation.components.RadiusSelectorBar
import com.example.presentation.components.UserSafetyBottomSheet

@Composable
fun NearbyPeopleScreen(
    currentUserId: String,
    peopleState: UiState<List<NearbyPerson>>,
    privateChats: List<PrivateChat>,
    mutedUserIds: Set<String>,
    selectedRadius: GeoHashUtil.RadiusBucket,
    currentZone: GeoHashUtil.GeoZone,
    isOnline: Boolean,
    ghostMode: Boolean,
    onSelectRadius: (GeoHashUtil.RadiusBucket) -> Unit,
    onRefreshLocation: () -> Unit,
    onRequestChat: (PresenceProfile) -> Unit,
    onRespondRequest: (chatId: String, accept: Boolean) -> Unit,
    onOpenChat: (chatId: String) -> Unit,
    onToggleMute: (targetUid: String, displayName: String, currentlyMuted: Boolean) -> Unit,
    onBlock: (targetUid: String, displayName: String, emoji: String, colorHex: String) -> Unit,
    onReport: (targetUid: String, reason: String, details: String) -> Unit
) {
    var safetyTarget by remember { mutableStateOf<PresenceProfile?>(null) }

    val incomingRequests = remember(privateChats, currentUserId) {
        privateChats.filter {
            it.status == PrivateChatStatus.PENDING.name && it.recipientId == currentUserId
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Text(
            text = "Discover",
            style = MaterialTheme.typography.headlineLarge,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 2.dp)
        )
        OfflineBanner(isOnline = isOnline)
        GhostModeBanner(visible = ghostMode)
        RadiusSelectorBar(
            selectedRadius = selectedRadius,
            areaLabel = currentZone.areaLabel,
            geohashLabel = when (selectedRadius) {
                GeoHashUtil.RadiusBucket.ONE_KM -> currentZone.geohash6
                GeoHashUtil.RadiusBucket.FIVE_KM -> currentZone.geohash5
                else -> currentZone.geohash4
            },
            onSelect = onSelectRadius,
            onRefreshLocation = onRefreshLocation
        )

        when (peopleState) {
            is UiState.Loading -> LoadingStateBox("Looking for neighbors nearby…")
            is UiState.Error -> ErrorStateBox(peopleState.message, onRetry = onRefreshLocation)
            is UiState.Success -> {
                val people = peopleState.data
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (incomingRequests.isNotEmpty()) {
                        item {
                            Text(
                                text = "Chat requests (${incomingRequests.size})",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                            )
                        }
                        items(incomingRequests, key = { "req_${it.id}" }) { req ->
                            IncomingRequestCard(
                                chat = req,
                                myUid = currentUserId,
                                onAccept = { onRespondRequest(req.id, true) },
                                onDecline = { onRespondRequest(req.id, false) },
                                onOpen = { onOpenChat(req.id) }
                            )
                        }
                    }

                    item {
                        Text(
                            text = "People within ${selectedRadius.label}",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                        )
                    }

                    if (people.isEmpty()) {
                        item {
                            EmptyIllustrationState(
                                title = "Quiet neighborhood right now",
                                subtitle = "No visible users in ${selectedRadius.label} yet. Expand your radius or say hi in the public room.",
                                imageRes = R.drawable.img_empty_rooms_1797879127158
                            )
                        }
                    } else {
                        items(people, key = { it.profile.userId }) { person ->
                            NearbyPersonCard(
                                person = person,
                                onStartChat = { onRequestChat(person.profile) },
                                onMoreActions = { safetyTarget = person.profile }
                            )
                        }
                    }
                    item { Spacer(Modifier.height(24.dp)) }
                }
            }
        }
    }

    safetyTarget?.let { target ->
        val isMuted = target.userId in mutedUserIds
        UserSafetyBottomSheet(
            targetName = target.displayName,
            isMuted = isMuted,
            onDismiss = { safetyTarget = null },
            onToggleMute = { onToggleMute(target.userId, target.displayName, isMuted) },
            onBlock = { onBlock(target.userId, target.displayName, target.avatarEmoji, target.avatarColorHex) },
            onReport = { reason, details -> onReport(target.userId, reason, details) }
        )
    }
}

@Composable
private fun IncomingRequestCard(
    chat: PrivateChat,
    myUid: String,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    onOpen: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AvatarBadge(
                    emoji = chat.otherEmoji(myUid),
                    colorHex = chat.otherColorHex(myUid),
                    size = 44.dp
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = chat.otherName(myUid),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "Wants to start a 1-to-1 private chat",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onDecline,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f).testTag("decline_request_${chat.id}")
                ) {
                    Text("Decline")
                }
                Button(
                    onClick = onAccept,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f).testTag("accept_request_${chat.id}")
                ) {
                    Text("Accept")
                }
            }
        }
    }
}

@Composable
private fun NearbyPersonCard(
    person: NearbyPerson,
    onStartChat: () -> Unit,
    onMoreActions: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
            .clickable(onClick = onStartChat)
            .testTag("person_card_${person.profile.userId}")
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AvatarBadge(
                emoji = person.profile.avatarEmoji,
                colorHex = person.profile.avatarColorHex,
                imageDataUrl = person.profile.avatarDataUrl,
                size = 50.dp,
                showOnlineDot = true
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = person.profile.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    DistanceBadge(label = person.distanceLabel)
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = person.profile.bio.ifBlank {
                        "Approximate zone: ${person.profile.areaLabel} · #${person.profile.geohash5.uppercase()}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onStartChat) {
                Icon(
                    imageVector = Icons.Rounded.ChatBubbleOutline,
                    contentDescription = "Request private chat",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
            IconButton(onClick = onMoreActions) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = "Safety options",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
