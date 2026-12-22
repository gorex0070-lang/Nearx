package com.example

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.data.firebase.AuthManager
import com.example.data.firebase.configureAppCheck
import com.example.data.local.NearChatDatabase
import com.example.data.local.NearChatPreferences
import com.example.data.model.UiState
import com.example.data.model.UserProfile
import com.example.data.repository.PrivateChatRepository
import com.example.data.repository.RoomChatRepository
import com.example.data.repository.UserSafetyRepository
import com.example.domain.ConnectivityObserver
import com.example.domain.NotificationHelper
import com.example.presentation.components.ErrorStateBox
import com.example.presentation.navigation.Routes
import com.example.presentation.screens.AiAssistantScreen
import com.example.presentation.screens.AuthScreen
import com.example.presentation.screens.BlockedUsersScreen
import com.example.presentation.screens.ChatRoomScreen
import com.example.presentation.screens.NearbyPeopleScreen
import com.example.presentation.screens.NearbyRoomsScreen
import com.example.presentation.screens.PrivateChatScreen
import com.example.presentation.screens.PrivateChatsListScreen
import com.example.presentation.screens.ProfileSetupScreen
import com.example.presentation.screens.SettingsScreen
import com.example.presentation.screens.SplashScreen
import com.example.presentation.viewmodel.AiAssistantViewModel
import com.example.presentation.viewmodel.ChatAiHelperViewModel
import com.example.presentation.viewmodel.NearChatSessionViewModel
import com.example.presentation.viewmodel.PrivateChatViewModel
import com.example.presentation.viewmodel.RoomChatViewModel
import com.example.ui.theme.NearChatTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
        enableEdgeToEdge()
        NotificationHelper.ensureChannels(this)
        setContent {
            NearChatTheme {
                NearChatRoot()
            }
        }
    }
}

private data class BottomTab(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

private val bottomTabs = listOf(
    BottomTab(Routes.ROOMS, "Rooms", Icons.Rounded.Forum, Icons.Outlined.Forum),
    BottomTab(Routes.DISCOVER, "Discover", Icons.Rounded.Explore, Icons.Outlined.Explore),
    BottomTab(Routes.CHATS, "Chats", Icons.Rounded.ChatBubble, Icons.Outlined.ChatBubbleOutline),
    BottomTab(Routes.SETTINGS, "Settings", Icons.Rounded.Settings, Icons.Outlined.Settings)
)

@Composable
private fun NearChatRoot() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }
    var splashDone by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    LaunchedEffect(Unit) {
        AuthManager.attemptAutoSignIn(
            context = context,
            credentialManager = credentialManager,
            scope = scope,
            onAuthSuccess = { currentUser = Firebase.auth.currentUser },
            onUnauthenticated = { }
        )
        delay(850L)
        splashDone = true
    }

    if (!splashDone) {
        SplashScreen()
    } else if (currentUser == null) {
        AuthScreen(onAuthSuccess = { currentUser = Firebase.auth.currentUser })
    } else {
        val user = currentUser!!
        key(user.uid) {
            AuthenticatedNearChatApp(
                currentUserId = user.uid,
                defaultDisplayName = user.displayName.orEmpty().ifBlank { "Neighbor" },
                onSignOut = {
                    AuthManager.signOut(credentialManager, scope) {
                        currentUser = null
                    }
                }
            )
        }
    }
}

@Composable
private fun AuthenticatedNearChatApp(
    currentUserId: String,
    defaultDisplayName: String,
    onSignOut: () -> Unit
) {
    val context = LocalContext.current
    val db = remember(context) {
        FirebaseFirestore.getInstance(context.applicationContext.getString(R.string.firestore_database_id))
    }
    val cacheDb = remember(context) { NearChatDatabase.getInstance(context.applicationContext) }
    val roomRepo = remember(db, cacheDb) { RoomChatRepository(db, cacheDb) }
    val privateRepo = remember(db, cacheDb) { PrivateChatRepository(db, cacheDb) }
    val userRepo = remember(db) { UserSafetyRepository(db) }

    val sessionVm: NearChatSessionViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val prefs = NearChatPreferences(app)
                val conn = ConnectivityObserver(app)
                NearChatSessionViewModel(
                    currentUserId = currentUserId,
                    appContext = app,
                    userRepo = userRepo,
                    roomRepo = roomRepo,
                    privateRepo = privateRepo,
                    preferences = prefs,
                    connectivityObserver = conn
                )
            }
        }
    )

    val profileState by sessionVm.profileState.collectAsStateWithLifecycle()
    val roomsState by sessionVm.nearbyRoomsState.collectAsStateWithLifecycle()
    val peopleState by sessionVm.nearbyPeopleState.collectAsStateWithLifecycle()
    val privateChatsState by sessionVm.privateChatsState.collectAsStateWithLifecycle()
    val blockedUsers by sessionVm.blockedUsers.collectAsStateWithLifecycle()
    val mutedUsers by sessionVm.mutedUsers.collectAsStateWithLifecycle()
    val selectedRadius by sessionVm.selectedRadius.collectAsStateWithLifecycle()
    val currentZone by sessionVm.currentZone.collectAsStateWithLifecycle()
    val isOnline by sessionVm.isOnline.collectAsStateWithLifecycle()
    val isSavingProfile by sessionVm.isSavingProfile.collectAsStateWithLifecycle()
    val pendingRequestsCount by sessionVm.pendingRequestsCount.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        sessionVm.snackbar.collect { snackbarHostState.showSnackbar(it) }
    }

    when (val pState = profileState) {
        is UiState.Loading -> SplashScreen()
        is UiState.Error -> ErrorStateBox(pState.message)
        is UiState.Success -> {
            val profile = pState.data
            if (profile == null || !profile.onboardingComplete) {
                ProfileSetupScreen(
                    existingProfile = profile,
                    defaultDisplayName = defaultDisplayName,
                    isSaving = isSavingProfile,
                    isEditing = false,
                    onSave = { name, emoji, color, avatarUrl, bio, useLoc, notifs ->
                        sessionVm.completeProfileSetup(
                            displayName = name,
                            avatarEmoji = emoji,
                            avatarColorHex = color,
                            avatarDataUrl = avatarUrl,
                            bio = bio,
                            useDeviceLocation = useLoc,
                            notificationsEnabled = notifs,
                            onSuccess = { }
                        )
                    }
                )
            } else {
                LaunchedEffect(Unit) {
                    sessionVm.ensureAutoRoom()
                }
                NearChatMainScaffold(
                    currentUserId = currentUserId,
                    profile = profile,
                    sessionVm = sessionVm,
                    roomRepo = roomRepo,
                    privateRepo = privateRepo,
                    roomsState = roomsState,
                    peopleState = peopleState,
                    privateChatsState = privateChatsState,
                    blockedUsers = blockedUsers,
                    mutedUsers = mutedUsers,
                    selectedRadius = selectedRadius,
                    currentZone = currentZone,
                    isOnline = isOnline,
                    isSavingProfile = isSavingProfile,
                    pendingRequestsCount = pendingRequestsCount,
                    snackbarHostState = snackbarHostState,
                    onSignOut = onSignOut
                )
            }
        }
    }
}

@Composable
private fun NearChatMainScaffold(
    currentUserId: String,
    profile: UserProfile,
    sessionVm: NearChatSessionViewModel,
    roomRepo: RoomChatRepository,
    privateRepo: PrivateChatRepository,
    roomsState: UiState<List<com.example.data.model.NearbyRoom>>,
    peopleState: UiState<List<com.example.data.model.NearbyPerson>>,
    privateChatsState: UiState<List<com.example.data.model.PrivateChat>>,
    blockedUsers: List<com.example.data.model.BlockedUser>,
    mutedUsers: List<com.example.data.model.MutedUser>,
    selectedRadius: com.example.domain.GeoHashUtil.RadiusBucket,
    currentZone: com.example.domain.GeoHashUtil.GeoZone,
    isOnline: Boolean,
    isSavingProfile: Boolean,
    pendingRequestsCount: Int,
    snackbarHostState: SnackbarHostState,
    onSignOut: () -> Unit
) {
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route
    val showTopLevelNav = currentRoute in bottomTabs.map { it.route }

    val blockedIds = remember(blockedUsers) { blockedUsers.map { it.blockedUserId }.toSet() }
    val mutedIds = remember(mutedUsers) { mutedUsers.map { it.mutedUserId }.toSet() }
    val privateChats = (privateChatsState as? UiState.Success)?.data.orEmpty()

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (showTopLevelNav && !useRail) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        bottomTabs.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(tab.route) {
                                        popUpTo(Routes.ROOMS) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    BadgedBox(
                                        badge = {
                                            if (tab.route == Routes.CHATS && pendingRequestsCount > 0) {
                                                Badge { Text(pendingRequestsCount.toString()) }
                                            }
                                        }
                                    ) {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = tab.label
                                        )
                                    }
                                },
                                label = { Text(tab.label) }
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (showTopLevelNav && useRail) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                        bottomTabs.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(tab.route) {
                                        popUpTo(Routes.ROOMS) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    BadgedBox(
                                        badge = {
                                            if (tab.route == Routes.CHATS && pendingRequestsCount > 0) {
                                                Badge { Text(pendingRequestsCount.toString()) }
                                            }
                                        }
                                    ) {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = tab.label
                                        )
                                    }
                                },
                                label = { Text(tab.label) }
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = Routes.ROOMS,
                    modifier = Modifier.weight(1f)
                ) {
                    composable(Routes.ROOMS) {
                        NearbyRoomsScreen(
                            roomsState = roomsState,
                            selectedRadius = selectedRadius,
                            currentZone = currentZone,
                            isOnline = isOnline,
                            ghostMode = profile.ghostMode,
                            onSelectRadius = sessionVm::selectRadius,
                            onRefreshLocation = sessionVm::refreshLocation,
                            onOpenRoom = { id, name -> navController.navigate(Routes.roomChat(id, name)) },
                            onOpenAiGuide = { navController.navigate(Routes.AI_ASSISTANT) },
                            onCreateRoom = { name, topic ->
                                sessionVm.createRoom(name, topic) { id, createdName ->
                                    navController.navigate(Routes.roomChat(id, createdName))
                                }
                            }
                        )
                    }

                    composable(Routes.DISCOVER) {
                        NearbyPeopleScreen(
                            currentUserId = currentUserId,
                            peopleState = peopleState,
                            privateChats = privateChats,
                            mutedUserIds = mutedIds,
                            selectedRadius = selectedRadius,
                            currentZone = currentZone,
                            isOnline = isOnline,
                            ghostMode = profile.ghostMode,
                            onSelectRadius = sessionVm::selectRadius,
                            onRefreshLocation = sessionVm::refreshLocation,
                            onRequestChat = { target ->
                                sessionVm.startPrivateChat(target) { chatId ->
                                    navController.navigate(Routes.privateChat(chatId))
                                }
                            },
                            onRespondRequest = sessionVm::respondToRequest,
                            onOpenChat = { chatId -> navController.navigate(Routes.privateChat(chatId)) },
                            onToggleMute = sessionVm::toggleMuteUser,
                            onBlock = sessionVm::blockUser,
                            onReport = { target, reason, details ->
                                sessionVm.reportUser(target, reason, details)
                            }
                        )
                    }

                    composable(Routes.CHATS) {
                        PrivateChatsListScreen(
                            currentUserId = currentUserId,
                            chatsState = privateChatsState,
                            isOnline = isOnline,
                            onOpenChat = { chatId -> navController.navigate(Routes.privateChat(chatId)) },
                            onRespondRequest = sessionVm::respondToRequest,
                            onGoDiscover = {
                                navController.navigate(Routes.DISCOVER) {
                                    popUpTo(Routes.ROOMS) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            }
                        )
                    }

                    composable(Routes.SETTINGS) {
                        SettingsScreen(
                            profile = profile,
                            currentZone = currentZone,
                            blockedCount = blockedUsers.size,
                            onEditProfile = { navController.navigate(Routes.PROFILE_SETUP) },
                            onToggleGhostMode = sessionVm::toggleGhostMode,
                            onToggleProfanityFilter = sessionVm::toggleProfanityFilter,
                            onToggleNotifications = sessionVm::toggleNotifications,
                            onRefreshLocation = sessionVm::refreshLocation,
                            onOpenBlockedUsers = { navController.navigate(Routes.BLOCKED_USERS) },
                            onSignOut = onSignOut
                        )
                    }

                    composable(Routes.PROFILE_SETUP) {
                        ProfileSetupScreen(
                            existingProfile = profile,
                            defaultDisplayName = profile.displayName,
                            isSaving = isSavingProfile,
                            isEditing = true,
                            onBack = { navController.popBackStack() },
                            onSave = { name, emoji, color, avatarUrl, bio, useLoc, notifs ->
                                sessionVm.completeProfileSetup(
                                    displayName = name,
                                    avatarEmoji = emoji,
                                    avatarColorHex = color,
                                    avatarDataUrl = avatarUrl,
                                    bio = bio,
                                    useDeviceLocation = useLoc,
                                    notificationsEnabled = notifs,
                                    onSuccess = { navController.popBackStack() }
                                )
                            }
                        )
                    }

                    composable(Routes.BLOCKED_USERS) {
                        BlockedUsersScreen(
                            blockedUsers = blockedUsers,
                            onUnblock = sessionVm::unblockUser,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(Routes.AI_ASSISTANT) {
                        val aiVm: AiAssistantViewModel = viewModel(
                            key = "${currentUserId}_ai_guide_${currentZone.geohash5}",
                            factory = viewModelFactory {
                                initializer {
                                    AiAssistantViewModel(areaLabel = currentZone.areaLabel)
                                }
                            }
                        )
                        AiAssistantScreen(
                            areaLabel = currentZone.areaLabel,
                            viewModel = aiVm,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(
                        route = Routes.ROOM_CHAT,
                        arguments = listOf(
                            navArgument("roomId") { type = NavType.StringType },
                            navArgument("roomName") { type = NavType.StringType }
                        )
                    ) { entry ->
                        val roomId = Uri.decode(entry.arguments?.getString("roomId").orEmpty())
                        val roomName = Uri.decode(entry.arguments?.getString("roomName").orEmpty())
                        val roomVm: RoomChatViewModel = viewModel(
                            key = "${currentUserId}_room_$roomId",
                            factory = viewModelFactory {
                                initializer {
                                    RoomChatViewModel(currentUserId, roomId, roomRepo, sessionVm.isOnline)
                                }
                            }
                        )
                        val aiHelperVm: ChatAiHelperViewModel = viewModel(
                            key = "${currentUserId}_room_ai_$roomId",
                            factory = viewModelFactory {
                                initializer { ChatAiHelperViewModel() }
                            }
                        )
                        ChatRoomScreen(
                            roomId = roomId,
                            fallbackRoomName = roomName,
                            currentUserId = currentUserId,
                            myProfile = profile,
                            blockedUserIds = blockedIds,
                            mutedUserIds = mutedIds,
                            isOnline = isOnline,
                            viewModel = roomVm,
                            aiHelperViewModel = aiHelperVm,
                            onBack = { navController.popBackStack() },
                            onToggleMute = sessionVm::toggleMuteUser,
                            onBlock = sessionVm::blockUser,
                            onReport = sessionVm::reportUser
                        )
                    }

                    composable(
                        route = Routes.PRIVATE_CHAT,
                        arguments = listOf(navArgument("chatId") { type = NavType.StringType })
                    ) { entry ->
                        val chatId = Uri.decode(entry.arguments?.getString("chatId").orEmpty())
                        val dmVm: PrivateChatViewModel = viewModel(
                            key = "${currentUserId}_dm_$chatId",
                            factory = viewModelFactory {
                                initializer {
                                    PrivateChatViewModel(currentUserId, chatId, privateRepo, sessionVm.isOnline)
                                }
                            }
                        )
                        val aiHelperVm: ChatAiHelperViewModel = viewModel(
                            key = "${currentUserId}_dm_ai_$chatId",
                            factory = viewModelFactory {
                                initializer { ChatAiHelperViewModel() }
                            }
                        )
                        PrivateChatScreen(
                            currentUserId = currentUserId,
                            myProfile = profile,
                            mutedUserIds = mutedIds,
                            isOnline = isOnline,
                            viewModel = dmVm,
                            aiHelperViewModel = aiHelperVm,
                            onBack = { navController.popBackStack() },
                            onToggleMute = sessionVm::toggleMuteUser,
                            onBlock = sessionVm::blockUser,
                            onReport = { target, reason, details ->
                                sessionVm.reportUser(target, reason, details)
                            }
                        )
                    }
                }
            }
        }
    }
}
