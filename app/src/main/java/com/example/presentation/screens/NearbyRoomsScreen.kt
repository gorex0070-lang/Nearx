package com.example.presentation.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.NearbyRoom
import com.example.data.model.UiState
import com.example.domain.GeoHashUtil
import com.example.presentation.components.CreateRoomDialog
import com.example.presentation.components.DistanceBadge
import com.example.presentation.components.EmptyIllustrationState
import com.example.presentation.components.ErrorStateBox
import com.example.presentation.components.GhostModeBanner
import com.example.presentation.components.LoadingStateBox
import com.example.presentation.components.OfflineBanner
import com.example.presentation.components.RadiusSelectorBar

@Composable
fun NearbyRoomsScreen(
    roomsState: UiState<List<NearbyRoom>>,
    selectedRadius: GeoHashUtil.RadiusBucket,
    currentZone: GeoHashUtil.GeoZone,
    isOnline: Boolean,
    ghostMode: Boolean,
    onSelectRadius: (GeoHashUtil.RadiusBucket) -> Unit,
    onRefreshLocation: () -> Unit,
    onOpenRoom: (roomId: String, roomName: String) -> Unit,
    onOpenAiGuide: () -> Unit,
    onCreateRoom: (name: String, topic: String) -> Unit
) {
    var showCreateDialog by remember { mutableStateOf(false) }

    Scaffold(
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showCreateDialog = true },
                containerColor = MaterialTheme.colorScheme.secondary,
                contentColor = MaterialTheme.colorScheme.onSecondary,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.testTag("create_room_fab")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Create nearby room")
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(innerPadding)
        ) {
            // Header
            Text(
                text = "Nearby Rooms",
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

            when (roomsState) {
                is UiState.Loading -> LoadingStateBox("Finding active rooms in ${selectedRadius.label}…")
                is UiState.Error -> ErrorStateBox(roomsState.message, onRetry = onRefreshLocation)
                is UiState.Success -> {
                    val rooms = roomsState.data
                    val autoRoom = rooms.firstOrNull {
                        it.room.autoGenerated && it.room.radiusKm.toInt() == selectedRadius.km
                    } ?: rooms.firstOrNull { it.room.autoGenerated }
                    val otherRooms = rooms.filter { it.room.id != autoRoom?.room?.id }

                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (autoRoom != null) {
                            item(key = "hero_${autoRoom.room.id}") {
                                AutoRoomHeroCard(
                                    room = autoRoom,
                                    radiusLabel = selectedRadius.label,
                                    onClick = { onOpenRoom(autoRoom.room.id, autoRoom.room.name) }
                                )
                            }
                        }

                        item(key = "local_guide_ai") {
                            LocalGuideAiCard(
                                areaLabel = currentZone.areaLabel,
                                onClick = onOpenAiGuide
                            )
                        }

                        if (otherRooms.isNotEmpty()) {
                            item {
                                Text(
                                    text = "Active rooms nearby",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                                )
                            }
                            items(otherRooms, key = { it.room.id }) { item ->
                                RoomRowCard(
                                    item = item,
                                    onClick = { onOpenRoom(item.room.id, item.room.name) }
                                )
                            }
                        } else if (autoRoom == null) {
                            item {
                                EmptyIllustrationState(
                                    title = "No rooms in this zone yet",
                                    subtitle = "Start a neighborhood hangout or widen your radius above.",
                                    imageRes = R.drawable.img_empty_rooms_1797879127158,
                                    actionLabel = "Create first room",
                                    onAction = { showCreateDialog = true }
                                )
                            }
                        }
                        item { Spacer(Modifier.height(72.dp)) }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        CreateRoomDialog(
            radiusLabel = selectedRadius.label,
            areaLabel = currentZone.areaLabel,
            onDismiss = { showCreateDialog = false },
            onCreate = { name, topic ->
                showCreateDialog = false
                onCreateRoom(name, topic)
            }
        )
    }
}

@Composable
private fun AutoRoomHeroCard(
    room: NearbyRoom,
    radiusLabel: String,
    onClick: () -> Unit
) {
    val gradient = Brush.linearGradient(
        colors = listOf(Color(0xFF0A4E54), Color(0xFF0B6E73), Color(0xFF149E95))
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(gradient)
            .clickable(onClick = onClick)
            .padding(20.dp)
            .testTag("auto_room_card")
    ) {
        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(color = Color(0x33FFFFFF), shape = RoundedCornerShape(8.dp)) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Rounded.Public,
                            contentDescription = null,
                            tint = Color(0xFFCCFBF1),
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "AUTO-JOIN · $radiusLabel",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = room.room.name,
                style = MaterialTheme.typography.headlineMedium,
                color = Color.White
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = room.room.lastMessageText.ifBlank {
                    room.room.topic.ifBlank { "Say hi to everyone around you!" }
                },
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFFD9F7F4),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = room.distanceLabel + " · #${room.room.geohash5.uppercase()}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFB3F2EC)
                )
                Surface(color = Color.White, shape = RoundedCornerShape(12.dp)) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Join chat",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = Color(0xFF0A4E54)
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowForward,
                            contentDescription = null,
                            tint = Color(0xFF0A4E54),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalGuideAiCard(
    areaLabel: String,
    onClick: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                1.dp,
                MaterialTheme.colorScheme.secondary.copy(alpha = 0.25f),
                RoundedCornerShape(18.dp)
            )
            .clickable(onClick = onClick)
            .testTag("open_ai_guide_card")
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = MaterialTheme.colorScheme.secondary,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondary
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Local Guide AI",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
                Text(
                    text = "Icebreakers, room ideas & tips for $areaLabel",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                contentDescription = "Open Local Guide AI",
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun RoomRowCard(
    item: NearbyRoom,
    onClick: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .testTag("room_card_${item.room.id}")
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.size(48.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Forum,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = item.room.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    DistanceBadge(label = item.distanceLabel)
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    text = if (item.room.lastMessageText.isNotBlank()) {
                        "${item.room.lastMessageSender}: ${item.room.lastMessageText}"
                    } else {
                        item.room.topic.ifBlank { "Open room · ${item.room.radiusKm} km radius" }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
