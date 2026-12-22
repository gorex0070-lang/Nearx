package com.example.data.repository

import android.content.Context
import com.example.R
import com.example.data.firebase.OperationType
import com.example.data.firebase.handleFirestoreError
import com.example.data.local.CachedMessageEntity
import com.example.data.local.NearChatDatabase
import com.example.data.local.PendingMessageEntity
import com.example.data.model.DisplayMessage
import com.example.data.model.MessageStatus
import com.example.data.model.PresenceProfile
import com.example.data.model.PrivateChat
import com.example.data.model.PrivateChatStatus
import com.example.data.model.PrivateMessage
import com.example.data.model.UserProfile
import com.example.domain.GeoHashUtil
import com.example.domain.SafetyFilter
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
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
import java.util.UUID

class PrivateChatRepository(
    private val db: FirebaseFirestore,
    private val cacheDb: NearChatDatabase,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        db = FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        ),
        cacheDb = NearChatDatabase.getInstance(context.applicationContext)
    )

    private val messageDao = cacheDb.messageCacheDao()
    private val rateLimiter = SafetyFilter.RateLimiter()

    /** Matches firestore.rules allow list: request.auth.uid in existing().memberUids */
    fun observeMyPrivateChats(uid: String): Flow<List<PrivateChat>> = flow {
        db.collection("private_chats")
            .whereArrayContains("memberUids", uid)
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(
                    PrivateChat::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                ).sortedByDescending { it.lastMessageAt?.seconds ?: it.updatedAt?.seconds ?: 0L }
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                if (auth.currentUser?.uid == uid) {
                    handleFirestoreError(firestoreError ?: error, OperationType.LIST, "private_chats")
                }
                throw error
            }
            .collect { emit(it) }
    }

    fun observePrivateChatMeta(uid: String, chatId: String): Flow<PrivateChat?> = flow {
        db.collection("private_chats").document(chatId).snapshots()
            .map { snap ->
                if (!snap.exists()) null
                else snap.toObject(PrivateChat::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                if (auth.currentUser?.uid == uid) {
                    handleFirestoreError(firestoreError ?: error, OperationType.GET, "private_chats/$chatId")
                }
                throw error
            }
            .collect { emit(it) }
    }

    /** Creates or opens a deterministic 1-to-1 chat request requiring recipient consent. */
    suspend fun requestPrivateChat(myProfile: UserProfile, target: PresenceProfile): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in."))
        if (target.userId == uid || target.userId.isBlank()) {
            return Result.failure(IllegalArgumentException("Cannot chat with yourself."))
        }
        val chatId = GeoHashUtil.privateChatId(uid, target.userId)
        val docRef = db.collection("private_chats").document(chatId)
        return try {
            val existing = docRef.get().await()
            if (!existing.exists()) {
                val sorted = listOf(uid, target.userId).sorted()
                val payload = mapOf(
                    "memberUids" to sorted,
                    "requesterId" to uid,
                    "recipientId" to target.userId,
                    "status" to PrivateChatStatus.PENDING.name,
                    "participantNames" to mapOf(
                        uid to myProfile.displayName.ifBlank { "Neighbor" }.take(40),
                        target.userId to target.displayName.ifBlank { "Neighbor" }.take(40)
                    ),
                    "participantEmojis" to mapOf(
                        uid to myProfile.avatarEmoji.ifBlank { "👋" }.take(16),
                        target.userId to target.avatarEmoji.ifBlank { "👋" }.take(16)
                    ),
                    "participantColors" to mapOf(
                        uid to myProfile.avatarColorHex.ifBlank { "#0B6E73" }.take(16),
                        target.userId to target.avatarColorHex.ifBlank { "#2D5A63" }.take(16)
                    ),
                    "typingUids" to emptyList<String>(),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(payload).await()
            }
            Result.success(chatId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun respondToChatRequest(chatId: String, accept: Boolean): Result<Unit> {
        val path = "private_chats/$chatId"
        return try {
            val newStatus = if (accept) PrivateChatStatus.ACCEPTED.name else PrivateChatStatus.DECLINED.name
            db.document(path).update(
                mapOf(
                    "status" to newStatus,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    /** Matches firestore.rules allow list: request.auth.uid in existing().memberUids */
    fun observePrivateMessages(uid: String, chatId: String, otherEmoji: String, otherColorHex: String): Flow<List<DisplayMessage>> = flow {
        db.collection("private_chats").document(chatId).collection("messages")
            .whereArrayContains("memberUids", uid)
            .snapshots()
            .map { snapshot ->
                val remote = snapshot.toObjects(
                    PrivateMessage::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                ).sortedBy { it.createdAt ?: Timestamp(0, 0) }

                messageDao.upsertMessages(
                    remote.map { m ->
                        CachedMessageEntity(
                            messageId = m.id,
                            channelType = "PRIVATE",
                            channelId = chatId,
                            senderId = m.senderId,
                            senderName = m.senderName,
                            senderAvatarEmoji = if (m.senderId == uid) "🙂" else otherEmoji,
                            senderAvatarColorHex = if (m.senderId == uid) "#0B6E73" else otherColorHex,
                            text = m.text,
                            imageDataUrl = m.imageDataUrl,
                            replyToMessageId = m.replyToMessageId,
                            replyToSenderName = m.replyToSenderName,
                            replyToText = m.replyToText,
                            status = m.status,
                            createdAtMillis = m.createdAt?.toDate()?.time ?: System.currentTimeMillis(),
                            pendingSync = false
                        )
                    }
                )
                remote.map { m ->
                    DisplayMessage(
                        id = m.id,
                        senderId = m.senderId,
                        senderName = m.senderName,
                        senderAvatarEmoji = if (m.senderId == uid) "🙂" else otherEmoji,
                        senderAvatarColorHex = if (m.senderId == uid) "#0B6E73" else otherColorHex,
                        text = m.text,
                        imageDataUrl = m.imageDataUrl,
                        replyToMessageId = m.replyToMessageId,
                        replyToSenderName = m.replyToSenderName,
                        replyToText = m.replyToText,
                        reactions = m.reactions,
                        status = if (m.readBy.any { it != m.senderId }) MessageStatus.READ else MessageStatus.safeValueOf(m.status),
                        timestampMillis = m.createdAt?.toDate()?.time ?: System.currentTimeMillis(),
                        pendingSync = false
                    )
                }
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                if (auth.currentUser?.uid == uid) {
                    handleFirestoreError(firestoreError ?: error, OperationType.LIST, "private_chats/$chatId/messages")
                }
                throw error
            }
            .collect { emit(it) }
    }

    fun observeCachedPrivateMessages(chatId: String): Flow<List<DisplayMessage>> =
        messageDao.observeMessages("PRIVATE", chatId).map { rows ->
            rows.map { e ->
                DisplayMessage(
                    id = e.messageId,
                    senderId = e.senderId,
                    senderName = e.senderName,
                    senderAvatarEmoji = e.senderAvatarEmoji,
                    senderAvatarColorHex = e.senderAvatarColorHex,
                    text = e.text,
                    imageDataUrl = e.imageDataUrl,
                    replyToMessageId = e.replyToMessageId,
                    replyToSenderName = e.replyToSenderName,
                    replyToText = e.replyToText,
                    reactions = emptyMap(),
                    status = MessageStatus.safeValueOf(e.status),
                    timestampMillis = e.createdAtMillis,
                    pendingSync = e.pendingSync
                )
            }
        }

    fun observePendingPrivateMessages(chatId: String): Flow<List<DisplayMessage>> =
        messageDao.observePendingForChannel("PRIVATE", chatId).map { rows ->
            rows.map { p ->
                DisplayMessage(
                    id = p.localId,
                    senderId = p.senderId,
                    senderName = p.senderName,
                    senderAvatarEmoji = p.senderAvatarEmoji,
                    senderAvatarColorHex = p.senderAvatarColorHex,
                    text = p.text,
                    imageDataUrl = p.imageDataUrl,
                    replyToMessageId = p.replyToMessageId,
                    replyToSenderName = p.replyToSenderName,
                    replyToText = p.replyToText,
                    reactions = emptyMap(),
                    status = MessageStatus.SENT,
                    timestampMillis = p.createdAtMillis,
                    pendingSync = true
                )
            }
        }

    suspend fun sendPrivateMessage(
        chat: PrivateChat,
        profile: UserProfile,
        rawText: String,
        imageDataUrl: String = "",
        replyTo: DisplayMessage? = null,
        online: Boolean = true
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in."))
        val filteredText = SafetyFilter.filterProfanity(rawText.trim(), profile.profanityFilterEnabled).take(1000)
        if (filteredText.isEmpty() && imageDataUrl.isEmpty()) {
            return Result.failure(IllegalArgumentException("Message cannot be empty."))
        }
        if (chat.status != PrivateChatStatus.ACCEPTED.name) {
            return Result.failure(IllegalStateException("Wait for this chat request to be accepted first."))
        }
        if (!rateLimiter.canSend()) {
            val wait = rateLimiter.retryAfterSeconds()
            return Result.failure(IllegalStateException("Slow down — try again in ${wait}s."))
        }
        rateLimiter.recordSend()

        val senderName = profile.displayName.ifBlank { "Neighbor" }.take(60)
        if (!online) {
            queueOfflinePrivate(chat, uid, senderName, profile, filteredText, imageDataUrl, replyTo)
            return Result.success(Unit)
        }

        return try {
            val msgRef = db.collection("private_chats").document(chat.id).collection("messages").document()
            val payload = mapOf(
                "chatId" to chat.id,
                "memberUids" to chat.memberUids,
                "senderId" to uid,
                "senderName" to senderName,
                "text" to filteredText.ifEmpty { null },
                "imageDataUrl" to imageDataUrl.ifEmpty { null },
                "replyToMessageId" to replyTo?.id?.ifBlank { null },
                "replyToSenderName" to replyTo?.senderName?.take(60)?.ifBlank { null },
                "replyToText" to replyTo?.text?.ifBlank { "📷 Photo" }?.take(200),
                "reactions" to emptyMap<String, List<String>>(),
                "status" to MessageStatus.SENT.name,
                "readBy" to listOf(uid),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            msgRef.set(payload).await()

            val preview = if (filteredText.isNotEmpty()) filteredText.take(160) else "📷 Photo"
            db.collection("private_chats").document(chat.id).update(
                mapOf(
                    "lastMessageText" to preview,
                    "lastMessageSenderId" to uid,
                    "lastMessageAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val isOffline = generateSequence<Throwable>(e) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()?.code == FirebaseFirestoreException.Code.UNAVAILABLE
            if (isOffline) {
                queueOfflinePrivate(chat, uid, senderName, profile, filteredText, imageDataUrl, replyTo)
                Result.success(Unit)
            } else {
                handleFirestoreError(e, OperationType.CREATE, "private_chats/${chat.id}/messages")
                Result.failure(e)
            }
        }
    }

    private suspend fun queueOfflinePrivate(
        chat: PrivateChat,
        uid: String,
        senderName: String,
        profile: UserProfile,
        text: String,
        imageDataUrl: String,
        replyTo: DisplayMessage?
    ) {
        val localId = "pending_${UUID.randomUUID().toString().replace("-", "")}"
        messageDao.insertPending(
            PendingMessageEntity(
                localId = localId,
                channelType = "PRIVATE",
                channelId = chat.id,
                memberUidsCsv = chat.memberUids.joinToString(","),
                senderId = uid,
                senderName = senderName,
                senderAvatarEmoji = profile.avatarEmoji,
                senderAvatarColorHex = profile.avatarColorHex,
                text = text,
                imageDataUrl = imageDataUrl,
                replyToMessageId = replyTo?.id.orEmpty(),
                replyToSenderName = replyTo?.senderName.orEmpty(),
                replyToText = replyTo?.text.orEmpty(),
                createdAtMillis = System.currentTimeMillis()
            )
        )
    }

    suspend fun syncPendingPrivateMessages(): Int {
        val uid = auth.currentUser?.uid ?: return 0
        val pending = messageDao.getAllPending().filter { it.channelType == "PRIVATE" && it.senderId == uid }
        var synced = 0
        for (item in pending) {
            val members = item.memberUidsCsv.split(",").filter { it.isNotBlank() }
            if (members.size != 2) continue
            try {
                val msgRef = db.collection("private_chats").document(item.channelId).collection("messages").document()
                val payload = mapOf(
                    "chatId" to item.channelId,
                    "memberUids" to members,
                    "senderId" to uid,
                    "senderName" to item.senderName.take(60),
                    "text" to item.text.ifEmpty { null },
                    "imageDataUrl" to item.imageDataUrl.ifEmpty { null },
                    "replyToMessageId" to item.replyToMessageId.ifEmpty { null },
                    "replyToSenderName" to item.replyToSenderName.ifEmpty { null },
                    "replyToText" to item.replyToText.ifEmpty { null },
                    "reactions" to emptyMap<String, List<String>>(),
                    "status" to MessageStatus.DELIVERED.name,
                    "readBy" to listOf(uid),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                msgRef.set(payload).await()
                messageDao.deletePending(item.localId)
                synced++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handleFirestoreError(e, OperationType.CREATE, "private_chats/${item.channelId}/messages")
            }
        }
        return synced
    }

    suspend fun markMessagesRead(chatId: String, messageIds: List<String>) {
        val uid = auth.currentUser?.uid ?: return
        for (msgId in messageIds.take(20)) {
            try {
                db.collection("private_chats").document(chatId).collection("messages").document(msgId)
                    .update(
                        mapOf(
                            "readBy" to FieldValue.arrayUnion(uid),
                            "status" to MessageStatus.READ.name,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
            } catch (_: Exception) {
                // Non-critical read receipt failure
            }
        }
    }

    suspend fun toggleReaction(chatId: String, messageId: String, emoji: String, currentReactions: Map<String, List<String>>): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in."))
        val path = "private_chats/$chatId/messages/$messageId"
        return try {
            val updated = currentReactions.toMutableMap()
            val list = updated[emoji].orEmpty().toMutableList()
            if (list.contains(uid)) list.remove(uid) else list.add(uid)
            if (list.isEmpty()) updated.remove(emoji) else updated[emoji] = list
            db.document(path).update(
                mapOf("reactions" to updated, "updatedAt" to FieldValue.serverTimestamp())
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun setTyping(chatId: String, typing: Boolean) {
        val uid = auth.currentUser?.uid ?: return
        try {
            val op = if (typing) FieldValue.arrayUnion(uid) else FieldValue.arrayRemove(uid)
            db.collection("private_chats").document(chatId).update(
                mapOf("typingUids" to op, "updatedAt" to FieldValue.serverTimestamp())
            ).await()
        } catch (_: Exception) {
        }
    }
}
