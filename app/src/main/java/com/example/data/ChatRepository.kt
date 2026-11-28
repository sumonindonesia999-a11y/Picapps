package com.example.data

import com.example.model.ChatMessage
import com.example.model.Conversation
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.Firebase
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class ChatRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }

    fun observeConversations(userId: String): Flow<List<Conversation>> = flow {
        require(userId.isNotBlank()) { "User ID must not be blank." }
        val path = "users/$userId/conversations"
        emitAll(
            db.collection("users")
                .document(userId)
                .collection("conversations")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        Conversation::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeMessages(userId: String, conversationId: String): Flow<List<ChatMessage>> = flow {
        require(userId.isNotBlank()) { "User ID must not be blank." }
        require(conversationId.isNotBlank()) { "Conversation ID must not be blank." }
        val path = "users/$userId/conversations/$conversationId/messages"
        emitAll(
            db.collection("users")
                .document(userId)
                .collection("conversations")
                .document(conversationId)
                .collection("messages")
                .orderBy("createdAt", Query.Direction.ASCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ChatMessage::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun createConversation(
        title: String,
        modelId: String,
        lastMessagePreview: String = ""
    ): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/conversations"
        return try {
            val uid = requireUserId()
            val safeTitle = title.trim().ifBlank { "New Chat" }.take(120)
            val safeModelId = modelId.trim().ifBlank { "gemini-3.8-flash" }.take(80)
            val safePreview = lastMessagePreview.trim().take(300)

            val docRef = db.collection("users").document(uid)
                .collection("conversations").document()
            docPath = docRef.path

            val payload = mapOf(
                "userId" to uid,
                "title" to safeTitle,
                "modelId" to safeModelId,
                "lastMessagePreview" to safePreview,
                "messageCount" to 0L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateConversationModel(conversationId: String, modelId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/conversations/$conversationId"
        return try {
            val uid = requireUserId()
            require(conversationId.isNotBlank()) { "Conversation ID must not be blank" }
            val safeModelId = modelId.trim().ifBlank { "gemini-3.8-flash" }.take(80)
            val docRef = db.collection("users").document(uid)
                .collection("conversations").document(conversationId)
            docPath = docRef.path
            docRef.update(
                mapOf(
                    "modelId" to safeModelId,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateConversationSummary(
        conversationId: String,
        lastMessagePreview: String,
        modelId: String? = null,
        title: String? = null
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/conversations/$conversationId"
        return try {
            val uid = requireUserId()
            require(conversationId.isNotBlank()) { "Conversation ID must not be blank" }
            val docRef = db.collection("users").document(uid)
                .collection("conversations").document(conversationId)
            docPath = docRef.path
            val updates = mutableMapOf<String, Any>(
                "lastMessagePreview" to lastMessagePreview.trim().take(300),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (!modelId.isNullOrBlank()) {
                updates["modelId"] = modelId.trim().take(80)
            }
            if (!title.isNullOrBlank()) {
                updates["title"] = title.trim().take(120)
            }
            docRef.update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun addMessage(
        conversationId: String,
        role: String,
        content: String,
        modelId: String,
        modelName: String,
        messageType: String = "text",
        hasAttachment: Boolean = false,
        imagePrompt: String? = null,
        localImagePath: String? = null,
        videoPrompt: String? = null,
        localVideoPath: String? = null,
        videoAspectRatio: String? = null,
        errorMessage: String? = null,
        updatePreview: Boolean = true
    ): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/conversations/$conversationId/messages"
        return try {
            val uid = requireUserId()
            require(conversationId.isNotBlank()) { "Conversation ID must not be blank" }
            require(role == "user" || role == "assistant") { "Invalid role: $role" }
            require(messageType == "text" || messageType == "image" || messageType == "video") {
                "Invalid messageType: $messageType"
            }
            if (videoAspectRatio != null) {
                require(videoAspectRatio == "16:9" || videoAspectRatio == "9:16") {
                    "Invalid videoAspectRatio: $videoAspectRatio"
                }
            }

            val convRef = db.collection("users").document(uid)
                .collection("conversations").document(conversationId)
            val msgRef = convRef.collection("messages").document()
            docPath = msgRef.path

            val rawPayload = mapOf(
                "userId" to uid,
                "conversationId" to conversationId,
                "role" to role,
                "content" to content.take(32000),
                "modelId" to modelId.take(80),
                "modelName" to modelName.take(80),
                "messageType" to messageType,
                "hasAttachment" to hasAttachment,
                "imagePrompt" to imagePrompt?.take(2000),
                "localImagePath" to localImagePath?.take(500),
                "videoPrompt" to videoPrompt?.take(2000),
                "localVideoPath" to localVideoPath?.take(500),
                "videoAspectRatio" to videoAspectRatio,
                "errorMessage" to errorMessage?.take(1000),
                "createdAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null } as Map<String, Any>

            val batch = db.batch()
            batch.set(msgRef, rawPayload)
            if (updatePreview) {
                val previewText = when {
                    messageType == "image" && !imagePrompt.isNullOrBlank() -> "Image: $imagePrompt"
                    messageType == "video" && !videoPrompt.isNullOrBlank() -> "Video: $videoPrompt"
                    content.isNotBlank() -> content
                    else -> "..."
                }.replace("\n", " ").trim().take(300)
                batch.update(
                    convRef,
                    mapOf(
                        "lastMessagePreview" to previewText,
                        "messageCount" to FieldValue.increment(1L),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            } else {
                batch.update(
                    convRef,
                    mapOf(
                        "messageCount" to FieldValue.increment(1L),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            batch.commit().await()
            Result.success(msgRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateMessage(
        conversationId: String,
        messageId: String,
        content: String,
        messageType: String? = null,
        imagePrompt: String? = null,
        localImagePath: String? = null,
        videoPrompt: String? = null,
        localVideoPath: String? = null,
        videoAspectRatio: String? = null,
        errorMessage: String? = null
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/conversations/$conversationId/messages/$messageId"
        return try {
            val uid = requireUserId()
            require(conversationId.isNotBlank() && messageId.isNotBlank()) {
                "Conversation ID and Message ID must not be blank"
            }
            val msgRef = db.collection("users").document(uid)
                .collection("conversations").document(conversationId)
                .collection("messages").document(messageId)
            docPath = msgRef.path

            val updates = mutableMapOf<String, Any>(
                "content" to content.take(32000)
            )
            if (messageType != null) updates["messageType"] = messageType
            if (imagePrompt != null) updates["imagePrompt"] = imagePrompt.take(2000)
            if (localImagePath != null) updates["localImagePath"] = localImagePath.take(500)
            if (videoPrompt != null) updates["videoPrompt"] = videoPrompt.take(2000)
            if (localVideoPath != null) updates["localVideoPath"] = localVideoPath.take(500)
            if (videoAspectRatio != null) updates["videoAspectRatio"] = videoAspectRatio
            if (errorMessage != null) updates["errorMessage"] = errorMessage.take(1000)

            msgRef.update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteConversation(conversationId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/conversations/$conversationId"
        return try {
            val uid = requireUserId()
            require(conversationId.isNotBlank()) { "Conversation ID must not be blank" }
            val convRef = db.collection("users").document(uid)
                .collection("conversations").document(conversationId)
            docPath = convRef.path

            val messagesSnap = convRef.collection("messages").get().await()
            val docs = messagesSnap.documents
            docs.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { batch.delete(it.reference) }
                batch.commit().await()
            }
            convRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }
}
