package com.example.data.repository

import android.content.Context
import com.example.R
import com.example.data.firebase.OperationType
import com.example.data.firebase.handleFirestoreError
import com.example.data.model.BlockedUser
import com.example.data.model.MutedUser
import com.example.data.model.NearbyPerson
import com.example.data.model.PresenceProfile
import com.example.data.model.UserProfile
import com.example.domain.GeoHashUtil
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class UserSafetyRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")

    fun observeMyProfile(userId: String): Flow<UserProfile?> = flow {
        val path = "users/$userId"
        emitAllSafely(
            source = db.collection("users").document(userId).snapshots()
                .map { snap ->
                    if (!snap.exists()) null
                    else snap.toObject(UserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                },
            uid = userId,
            op = OperationType.GET,
            path = path
        )
    }

    suspend fun saveUserProfile(
        displayName: String,
        avatarEmoji: String,
        avatarColorHex: String,
        avatarDataUrl: String,
        bio: String,
        zone: GeoHashUtil.GeoZone,
        selectedRadiusKm: Int,
        ghostMode: Boolean,
        profanityFilterEnabled: Boolean,
        notificationsEnabled: Boolean,
        onboardingComplete: Boolean
    ): Result<Unit> {
        val cleanName = displayName.trim().take(40)
        if (cleanName.length < 2) {
            return Result.failure(IllegalArgumentException("Display name must be at least 2 characters."))
        }
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in."))
        val userPath = "users/$uid"
        val presencePath = "presence/$uid"
        return try {
            val userRef = db.collection("users").document(uid)
            val existingUser = userRef.get().await()
            val safeRadius = selectedRadiusKm.takeIf { it in listOf(1, 5, 25, 50) } ?: 5
            val userEmail = auth.currentUser?.email.orEmpty().take(160)

            val commonFields = mutableMapOf<String, Any?>(
                "displayName" to cleanName,
                "avatarEmoji" to avatarEmoji.ifBlank { "👋" }.take(16),
                "avatarColorHex" to avatarColorHex.ifBlank { "#0B6E73" }.take(16),
                "avatarDataUrl" to avatarDataUrl.take(200_000),
                "bio" to bio.trim().take(160),
                "email" to userEmail,
                "geohash4" to zone.geohash4,
                "geohash5" to zone.geohash5,
                "geohash6" to zone.geohash6,
                "areaLabel" to zone.areaLabel.take(80),
                "selectedRadiusKm" to safeRadius,
                "ghostMode" to ghostMode,
                "profanityFilterEnabled" to profanityFilterEnabled,
                "notificationsEnabled" to notificationsEnabled,
                "onboardingComplete" to onboardingComplete,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (existingUser.exists()) {
                userRef.update(commonFields.filterValues { it != null }).await()
            } else {
                commonFields["userId"] = uid
                commonFields["createdAt"] = FieldValue.serverTimestamp()
                userRef.set(commonFields.filterValues { it != null }).await()
            }

            // Sync PII-free public presence (never stores email/phone!)
            val presenceRef = db.collection("presence").document(uid)
            val existingPresence = presenceRef.get().await()
            val presenceFields = mutableMapOf<String, Any?>(
                "displayName" to cleanName,
                "avatarEmoji" to avatarEmoji.ifBlank { "👋" }.take(16),
                "avatarColorHex" to avatarColorHex.ifBlank { "#0B6E73" }.take(16),
                "avatarDataUrl" to avatarDataUrl.take(200_000),
                "bio" to bio.trim().take(160),
                "geohash4" to zone.geohash4,
                "geohash5" to zone.geohash5,
                "geohash6" to zone.geohash6,
                "approxLat" to zone.approxLat,
                "approxLng" to zone.approxLng,
                "areaLabel" to zone.areaLabel.take(80),
                "visible" to !ghostMode,
                "lastSeenAt" to FieldValue.serverTimestamp()
            )
            if (existingPresence.exists()) {
                presenceRef.update(presenceFields.filterValues { it != null }).await()
            } else {
                presenceFields["userId"] = uid
                presenceFields["createdAt"] = FieldValue.serverTimestamp()
                presenceRef.set(presenceFields.filterValues { it != null }).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "$userPath | $presencePath")
            Result.failure(e)
        }
    }

    suspend fun updateGhostMode(ghostMode: Boolean): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in."))
        return try {
            db.collection("users").document(uid).update(
                mapOf("ghostMode" to ghostMode, "updatedAt" to FieldValue.serverTimestamp())
            ).await()
            val presenceRef = db.collection("presence").document(uid)
            if (presenceRef.get().await().exists()) {
                presenceRef.update(
                    mapOf("visible" to !ghostMode, "lastSeenAt" to FieldValue.serverTimestamp())
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "users/$uid")
            Result.failure(e)
        }
    }

    suspend fun updatePreferences(
        radiusKm: Int? = null,
        profanityFilter: Boolean? = null,
        notificationsEnabled: Boolean? = null,
        zone: GeoHashUtil.GeoZone? = null
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in."))
        return try {
            val userUpdates = mutableMapOf<String, Any>("updatedAt" to FieldValue.serverTimestamp())
            if (radiusKm != null && radiusKm in listOf(1, 5, 25, 50)) userUpdates["selectedRadiusKm"] = radiusKm
            if (profanityFilter != null) userUpdates["profanityFilterEnabled"] = profanityFilter
            if (notificationsEnabled != null) userUpdates["notificationsEnabled"] = notificationsEnabled
            if (zone != null) {
                userUpdates["geohash4"] = zone.geohash4
                userUpdates["geohash5"] = zone.geohash5
                userUpdates["geohash6"] = zone.geohash6
                userUpdates["areaLabel"] = zone.areaLabel.take(80)
            }
            db.collection("users").document(uid).update(userUpdates).await()
            if (zone != null) {
                val presenceRef = db.collection("presence").document(uid)
                if (presenceRef.get().await().exists()) {
                    presenceRef.update(
                        mapOf(
                            "geohash4" to zone.geohash4,
                            "geohash5" to zone.geohash5,
                            "geohash6" to zone.geohash6,
                            "approxLat" to zone.approxLat,
                            "approxLng" to zone.approxLng,
                            "areaLabel" to zone.areaLabel.take(80),
                            "lastSeenAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "users/$uid")
            Result.failure(e)
        }
    }

    /** Matches firestore.rules allow list: geohash4 is string && visible == true */
    fun observeNearbyPeople(
        myUid: String,
        zone: GeoHashUtil.GeoZone,
        radiusKm: Int,
        blockedIds: Set<String>
    ): Flow<List<NearbyPerson>> = flow {
        val path = "presence"
        emitAllSafely(
            source = db.collection("presence")
                .whereEqualTo("geohash4", zone.geohash4)
                .whereEqualTo("visible", true)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        PresenceProfile::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                        .filter { it.userId != myUid && it.userId !in blockedIds }
                        .map { profile ->
                            val dist = GeoHashUtil.distanceKm(
                                zone.approxLat, zone.approxLng,
                                profile.approxLat, profile.approxLng
                            )
                            NearbyPerson(
                                profile = profile,
                                approximateDistanceKm = dist,
                                distanceLabel = GeoHashUtil.formatApproximateDistance(dist)
                            )
                        }
                        .filter { it.approximateDistanceKm <= radiusKm + 2.0 }
                        .sortedBy { it.approximateDistanceKm }
                },
            uid = myUid,
            op = OperationType.LIST,
            path = path
        )
    }

    fun observeBlockedUsers(userId: String): Flow<List<BlockedUser>> = flow {
        val path = "users/$userId/blocked"
        emitAllSafely(
            source = db.collection("users").document(userId).collection("blocked")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        BlockedUser::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.createdAt?.seconds ?: 0L }
                },
            uid = userId,
            op = OperationType.LIST,
            path = path
        )
    }

    fun observeMutedUsers(userId: String): Flow<List<MutedUser>> = flow {
        val path = "users/$userId/muted"
        emitAllSafely(
            source = db.collection("users").document(userId).collection("muted")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        MutedUser::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                },
            uid = userId,
            op = OperationType.LIST,
            path = path
        )
    }

    suspend fun blockUser(targetUid: String, displayName: String, emoji: String, colorHex: String): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in."))
        if (targetUid == uid || targetUid.isBlank()) return Result.failure(IllegalArgumentException("Invalid user."))
        val path = "users/$uid/blocked/$targetUid"
        return try {
            db.document(path).set(
                mapOf(
                    "ownerId" to uid,
                    "blockedUserId" to targetUid,
                    "displayName" to displayName.ifBlank { "Neighbor" }.take(60),
                    "avatarEmoji" to emoji.ifBlank { "🚫" }.take(16),
                    "avatarColorHex" to colorHex.ifBlank { "#2D5A63" }.take(16),
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun unblockUser(targetUid: String): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in."))
        val path = "users/$uid/blocked/$targetUid"
        return try {
            db.document(path).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun toggleMuteUser(targetUid: String, displayName: String, currentlyMuted: Boolean): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in."))
        if (targetUid == uid || targetUid.isBlank()) return Result.failure(IllegalArgumentException("Invalid user."))
        val path = "users/$uid/muted/$targetUid"
        return try {
            if (currentlyMuted) {
                db.document(path).delete().await()
            } else {
                db.document(path).set(
                    mapOf(
                        "ownerId" to uid,
                        "mutedUserId" to targetUid,
                        "displayName" to displayName.ifBlank { "Neighbor" }.take(60),
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun submitReport(
        reportedUserId: String,
        reason: String,
        details: String = "",
        roomId: String = "",
        messageId: String = ""
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in."))
        if (reportedUserId == uid || reportedUserId.isBlank()) {
            return Result.failure(IllegalArgumentException("Invalid reported user."))
        }
        val docRef = db.collection("reports").document()
        return try {
            val payload = mapOf(
                "reporterId" to uid,
                "reportedUserId" to reportedUserId.take(128),
                "reason" to reason.ifBlank { "Other safety concern" }.take(60),
                "details" to details.trim().take(500).ifBlank { null },
                "roomId" to roomId.take(128).ifBlank { null },
                "messageId" to messageId.take(128).ifBlank { null },
                "createdAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    private suspend fun <T> kotlinx.coroutines.flow.FlowCollector<T>.emitAllSafely(
        source: Flow<T>,
        uid: String,
        op: OperationType,
        path: String
    ) {
        val safeSource = source.catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            if (auth.currentUser?.uid == uid) {
                handleFirestoreError(firestoreError ?: error, op, path)
            }
            throw error
        }
        safeSource.collect { emit(it) }
    }
}
