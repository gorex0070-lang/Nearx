package com.example.presentation.viewmodel

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.firebase.friendlyFirestoreMessage
import com.example.data.local.NearChatPreferences
import com.example.data.model.BlockedUser
import com.example.data.model.MutedUser
import com.example.data.model.NearbyPerson
import com.example.data.model.NearbyRoom
import com.example.data.model.PresenceProfile
import com.example.data.model.PrivateChat
import com.example.data.model.PrivateChatStatus
import com.example.data.model.UiState
import com.example.data.model.UserProfile
import com.example.data.repository.PrivateChatRepository
import com.example.data.repository.RoomChatRepository
import com.example.data.repository.UserSafetyRepository
import com.example.domain.ConnectivityObserver
import com.example.domain.GeoHashUtil
import com.example.domain.LocationHelper
import com.example.domain.NotificationHelper
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class NearChatSessionViewModel(
    val currentUserId: String,
    private val appContext: Context,
    private val userRepo: UserSafetyRepository,
    private val roomRepo: RoomChatRepository,
    private val privateRepo: PrivateChatRepository,
    private val preferences: NearChatPreferences,
    private val connectivityObserver: ConnectivityObserver
) : ViewModel() {

    private val _selectedRadius = MutableStateFlow(GeoHashUtil.RadiusBucket.FIVE_KM)
    val selectedRadius: StateFlow<GeoHashUtil.RadiusBucket> = _selectedRadius.asStateFlow()

    private val _currentZone = MutableStateFlow(GeoHashUtil.defaultZone())
    val currentZone: StateFlow<GeoHashUtil.GeoZone> = _currentZone.asStateFlow()

    private val _snackbar = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbar: SharedFlow<String> = _snackbar.asSharedFlow()

    private val _isSavingProfile = MutableStateFlow(false)
    val isSavingProfile: StateFlow<Boolean> = _isSavingProfile.asStateFlow()

    private val _autoJoinRoomId = MutableStateFlow<String?>(null)
    val autoJoinRoomId: StateFlow<String?> = _autoJoinRoomId.asStateFlow()

    private val knownPendingRequestIds = mutableSetOf<String>()

    val isOnline: StateFlow<Boolean> = connectivityObserver.onlineFlow
        .onEach { online ->
            if (online) syncPendingQueues()
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), true)

    val profileState: StateFlow<UiState<UserProfile?>> = userRepo.observeMyProfile(currentUserId)
        .onEach { profile ->
            if (profile != null) {
                val radiusBucket = GeoHashUtil.RadiusBucket.fromKm(profile.selectedRadiusKm.toInt())
                _selectedRadius.value = radiusBucket
                if (profile.geohash4.isNotBlank() && profile.geohash5.isNotBlank()) {
                    val (cLat, cLng) = GeoHashUtil.decodeCenter(profile.geohash5)
                    _currentZone.value = GeoHashUtil.GeoZone(
                        geohash4 = profile.geohash4,
                        geohash5 = profile.geohash5,
                        geohash6 = profile.geohash6.ifBlank { profile.geohash5 + "k" },
                        approxLat = cLat,
                        approxLng = cLng,
                        areaLabel = profile.areaLabel.ifBlank { "Nearby Zone" }
                    )
                }
            }
        }
        .map<UserProfile?, UiState<UserProfile?>> { UiState.Success(it) }
        .catch { error ->
            handleFlowError("profile", error) { emit(UiState.Error(it)) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), UiState.Loading)

    val blockedUsers: StateFlow<List<BlockedUser>> = userRepo.observeBlockedUsers(currentUserId)
        .catch { error ->
            val fs = findFirestoreError(error)
            if (fs == null && error is CancellationException) throw error
            Log.w(TAG, "Error observing blocked users", fs ?: error)
            emit(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    val mutedUsers: StateFlow<List<MutedUser>> = userRepo.observeMutedUsers(currentUserId)
        .catch { error ->
            val fs = findFirestoreError(error)
            if (fs == null && error is CancellationException) throw error
            Log.w(TAG, "Error observing muted users", fs ?: error)
            emit(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    val nearbyRoomsState: StateFlow<UiState<List<NearbyRoom>>> = combine(
        _currentZone,
        _selectedRadius,
        isOnline
    ) { zone, radius, online -> Triple(zone, radius, online) }
        .distinctUntilChanged()
        .flatMapLatest { (zone, radius, online) ->
            if (online) {
                roomRepo.observeNearbyRooms(currentUserId, zone, radius.km)
                    .map<List<NearbyRoom>, UiState<List<NearbyRoom>>> { UiState.Success(it) }
                    .catch { error ->
                        handleFlowError("rooms", error) { emit(UiState.Error(it)) }
                    }
            } else {
                roomRepo.observeCachedRooms(zone, radius.km)
                    .map<List<NearbyRoom>, UiState<List<NearbyRoom>>> { UiState.Success(it) }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), UiState.Loading)

    val nearbyPeopleState: StateFlow<UiState<List<NearbyPerson>>> = combine(
        _currentZone,
        _selectedRadius,
        blockedUsers.map { list -> list.map { it.blockedUserId }.toSet() }.distinctUntilChanged()
    ) { zone, radius, blockedSet -> Triple(zone, radius, blockedSet) }
        .flatMapLatest { (zone, radius, blockedSet) ->
            userRepo.observeNearbyPeople(currentUserId, zone, radius.km, blockedSet)
                .map<List<NearbyPerson>, UiState<List<NearbyPerson>>> { UiState.Success(it) }
                .catch { error ->
                    handleFlowError("presence", error) { emit(UiState.Error(it)) }
                }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), UiState.Loading)

    val privateChatsState: StateFlow<UiState<List<PrivateChat>>> = privateRepo.observeMyPrivateChats(currentUserId)
        .onEach { chats ->
            val myProfile = (profileState.value as? UiState.Success)?.data
            val notifsOn = myProfile?.notificationsEnabled ?: true
            chats.filter {
                it.status == PrivateChatStatus.PENDING.name &&
                    it.recipientId == currentUserId &&
                    knownPendingRequestIds.add(it.id)
            }.forEach { req ->
                if (notifsOn && knownPendingRequestIds.size <= 5) {
                    NotificationHelper.showChatRequestAlert(appContext, req.otherName(currentUserId))
                }
            }
        }
        .map<List<PrivateChat>, UiState<List<PrivateChat>>> { UiState.Success(it) }
        .catch { error ->
            handleFlowError("private_chats", error) { emit(UiState.Error(it)) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), UiState.Loading)

    val pendingRequestsCount: StateFlow<Int> = privateChatsState.map { state ->
        (state as? UiState.Success)?.data?.count {
            it.status == PrivateChatStatus.PENDING.name && it.recipientId == currentUserId
        } ?: 0
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), 0)

    init {
        viewModelScope.launch {
            preferences.prefsFlow.collect { prefs ->
                _selectedRadius.value = GeoHashUtil.RadiusBucket.fromKm(prefs.selectedRadiusKm)
            }
        }
    }

    fun selectRadius(bucket: GeoHashUtil.RadiusBucket) {
        _selectedRadius.value = bucket
        viewModelScope.launch {
            preferences.setRadiusKm(bucket.km)
            val profile = (profileState.value as? UiState.Success)?.data
            if (profile?.onboardingComplete == true) {
                userRepo.updatePreferences(radiusKm = bucket.km)
                ensureAutoRoom(_currentZone.value, bucket)
            }
        }
    }

    fun refreshLocation() {
        viewModelScope.launch {
            val zone = LocationHelper.fetchApproximateZone(appContext)
            _currentZone.value = zone
            preferences.setAreaLabel(zone.areaLabel)
            val profile = (profileState.value as? UiState.Success)?.data
            if (profile != null) {
                userRepo.updatePreferences(zone = zone)
                ensureAutoRoom(zone, _selectedRadius.value)
            }
            _snackbar.emit("Updated approximate area: ${zone.areaLabel}")
        }
    }

    fun ensureAutoRoom(zone: GeoHashUtil.GeoZone = _currentZone.value, radius: GeoHashUtil.RadiusBucket = _selectedRadius.value) {
        viewModelScope.launch {
            val result = roomRepo.ensureAutoJoinRoom(zone, radius)
            result.onSuccess { id -> _autoJoinRoomId.value = id }
        }
    }

    fun completeProfileSetup(
        displayName: String,
        avatarEmoji: String,
        avatarColorHex: String,
        avatarDataUrl: String,
        bio: String,
        useDeviceLocation: Boolean,
        notificationsEnabled: Boolean,
        onSuccess: () -> Unit
    ) {
        viewModelScope.launch {
            _isSavingProfile.value = true
            val zone = if (useDeviceLocation && LocationHelper.hasLocationPermission(appContext)) {
                LocationHelper.fetchApproximateZone(appContext)
            } else {
                _currentZone.value
            }
            _currentZone.value = zone
            preferences.setAreaLabel(zone.areaLabel)
            preferences.setNotificationsEnabled(notificationsEnabled)

            val existing = (profileState.value as? UiState.Success)?.data
            val res = userRepo.saveUserProfile(
                displayName = displayName,
                avatarEmoji = avatarEmoji,
                avatarColorHex = avatarColorHex,
                avatarDataUrl = avatarDataUrl,
                bio = bio,
                zone = zone,
                selectedRadiusKm = _selectedRadius.value.km,
                ghostMode = existing?.ghostMode ?: false,
                profanityFilterEnabled = existing?.profanityFilterEnabled ?: true,
                notificationsEnabled = notificationsEnabled,
                onboardingComplete = true
            )
            _isSavingProfile.value = false
            res.onSuccess {
                ensureAutoRoom(zone, _selectedRadius.value)
                onSuccess()
            }.onFailure { err ->
                _snackbar.emit(friendlyFirestoreMessage(err, "Could not save profile."))
            }
        }
    }

    fun toggleGhostMode(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setGhostMode(enabled)
            userRepo.updateGhostMode(enabled)
                .onSuccess {
                    _snackbar.emit(if (enabled) "Ghost mode enabled — you're hidden nearby" else "You're visible to nearby users")
                }
                .onFailure { _snackbar.emit(friendlyFirestoreMessage(it)) }
        }
    }

    fun toggleProfanityFilter(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setProfanityFilter(enabled)
            userRepo.updatePreferences(profanityFilter = enabled)
        }
    }

    fun toggleNotifications(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setNotificationsEnabled(enabled)
            userRepo.updatePreferences(notificationsEnabled = enabled)
        }
    }

    fun createRoom(name: String, topic: String, onCreated: (String, String) -> Unit) {
        viewModelScope.launch {
            roomRepo.createCustomRoom(name, topic, _currentZone.value, _selectedRadius.value)
                .onSuccess { id ->
                    _snackbar.emit("Room created!")
                    onCreated(id, name.trim())
                }
                .onFailure { _snackbar.emit(friendlyFirestoreMessage(it)) }
        }
    }

    fun startPrivateChat(target: PresenceProfile, onOpenChat: (String) -> Unit) {
        val myProfile = (profileState.value as? UiState.Success)?.data
        if (myProfile == null) {
            _snackbar.tryEmit("Please complete profile setup first.")
            return
        }
        viewModelScope.launch {
            privateRepo.requestPrivateChat(myProfile, target)
                .onSuccess { chatId -> onOpenChat(chatId) }
                .onFailure { _snackbar.emit(friendlyFirestoreMessage(it)) }
        }
    }

    fun respondToRequest(chatId: String, accept: Boolean) {
        viewModelScope.launch {
            privateRepo.respondToChatRequest(chatId, accept)
                .onSuccess {
                    _snackbar.emit(if (accept) "Chat request accepted" else "Request declined")
                }
                .onFailure { _snackbar.emit(friendlyFirestoreMessage(it)) }
        }
    }

    fun blockUser(targetUid: String, displayName: String, emoji: String, colorHex: String) {
        viewModelScope.launch {
            userRepo.blockUser(targetUid, displayName, emoji, colorHex)
                .onSuccess { _snackbar.emit("$displayName blocked") }
                .onFailure { _snackbar.emit(friendlyFirestoreMessage(it)) }
        }
    }

    fun unblockUser(targetUid: String) {
        viewModelScope.launch {
            userRepo.unblockUser(targetUid)
                .onSuccess { _snackbar.emit("User unblocked") }
                .onFailure { _snackbar.emit(friendlyFirestoreMessage(it)) }
        }
    }

    fun toggleMuteUser(targetUid: String, displayName: String, currentlyMuted: Boolean) {
        viewModelScope.launch {
            userRepo.toggleMuteUser(targetUid, displayName, currentlyMuted)
                .onSuccess {
                    _snackbar.emit(if (currentlyMuted) "Unmuted $displayName" else "Muted $displayName")
                }
                .onFailure { _snackbar.emit(friendlyFirestoreMessage(it)) }
        }
    }

    fun reportUser(targetUid: String, reason: String, details: String, roomId: String = "", messageId: String = "") {
        viewModelScope.launch {
            userRepo.submitReport(targetUid, reason, details, roomId, messageId)
                .onSuccess { _snackbar.emit("Report submitted. Thank you for keeping NearChat safe.") }
                .onFailure { _snackbar.emit(friendlyFirestoreMessage(it)) }
        }
    }

    private fun syncPendingQueues() {
        viewModelScope.launch {
            val roomSynced = roomRepo.syncPendingRoomMessages()
            val dmSynced = privateRepo.syncPendingPrivateMessages()
            val total = roomSynced + dmSynced
            if (total > 0) {
                _snackbar.emit("Synced $total offline message${if (total == 1) "" else "s"}")
            }
        }
    }

    private fun findFirestoreError(error: Throwable): FirebaseFirestoreException? =
        generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()

    private suspend fun handleFlowError(tag: String, error: Throwable, emitError: suspend (String) -> Unit) {
        val firestoreError = findFirestoreError(error)
        if (firestoreError == null && error is CancellationException) throw error
        Log.w(TAG, "Stream error [$tag]", firestoreError ?: error)
        emitError(friendlyFirestoreMessage(firestoreError ?: error))
    }

    private companion object {
        const val TAG = "NearChatSessionVM"
        const val STOP_TIMEOUT_MS = 5000L
    }
}
