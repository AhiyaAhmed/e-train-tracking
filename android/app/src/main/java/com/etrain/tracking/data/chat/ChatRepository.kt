package com.etrain.tracking.data.chat

import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

class ChatRepository(
    private val firestore: FirebaseFirestore?,
    private val auth: FirebaseAuth = FirebaseAuth.getInstance()
) {
    companion object {
        private const val COLLECTION = "chats"
        private const val FIELD_MESSAGES = "messages"
        private const val PAGE_SIZE = 60L
    }

    sealed interface PostResult {
        data object Success : PostResult
        data class Failure(val reason: String) : PostResult
    }

    fun isAuthenticated(): Boolean {
        val u = auth.currentUser ?: return false
        return !u.isAnonymous
    }

    fun currentAuthorName(): String {
        val u = auth.currentUser ?: return ""
        return u.displayName?.takeIf { it.isNotBlank() }
            ?: u.email?.substringBefore("@")?.takeIf { it.isNotBlank() }
            ?: "Passenger"
    }

    /** Live tail of the last N messages for one train. */
    fun messages(trainId: String): Flow<List<ChatMessage>> = callbackFlow {
        val fs = firestore
        if (fs == null || trainId.isBlank()) {
            trySend(emptyList())
            awaitClose { }
            return@callbackFlow
        }

        val myUid = auth.currentUser?.uid
        val reg = fs.collection(COLLECTION)
            .document(trainId)
            .collection(FIELD_MESSAGES)
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(PAGE_SIZE)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    trySend(emptyList())
                    return@addSnapshotListener
                }
                val list = snap?.documents?.mapNotNull { doc ->
                    runCatching {
                        val ts = doc.getTimestamp("createdAt")
                        ChatMessage(
                            messageId = doc.id,
                            trainId = trainId,
                            uid = doc.getString("uid") ?: "",
                            authorName = doc.getString("authorName") ?: "Passenger",
                            text = doc.getString("text") ?: "",
                            createdAtMs = ts?.toDate()?.time ?: 0L,
                            isMine = myUid != null && doc.getString("uid") == myUid
                        )
                    }.getOrNull()
                } ?: emptyList()
                trySend(list.reversed())
            }

        awaitClose { reg.remove() }
    }

    /**
     * Rate limit is enforced here as well as in the security rules. Client
     * check gives a clear message instead of a silent permission denial.
     */
    suspend fun post(trainId: String, text: String): PostResult {
        val fs = firestore ?: return PostResult.Failure("Chat is unavailable offline")
        val user = auth.currentUser
            ?: return PostResult.Failure("Sign in first")
        if (user.isAnonymous) {
            return PostResult.Failure("Sign in to send messages")
        }

        val clean = text.trim()
        if (clean.isEmpty()) return PostResult.Failure("Message is empty")
        if (clean.length > ChatMessage.MAX_TEXT_LENGTH) {
            return PostResult.Failure("Message too long")
        }
        if (trainId.isBlank()) return PostResult.Failure("No train selected")

        return runCatching {
            // Fetch the newest own message to enforce the 3s interval.
            val recent = fs.collection(COLLECTION)
                .document(trainId)
                .collection(FIELD_MESSAGES)
                .whereEqualTo("uid", user.uid)
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(1)
                .get().await()

            val last = recent.documents.firstOrNull()
                ?.getTimestamp("createdAt")?.toDate()?.time
            if (last != null && System.currentTimeMillis() - last < ChatMessage.MIN_INTERVAL_MS) {
                return PostResult.Failure("Slow down — wait a moment")
            }

            fs.collection(COLLECTION)
                .document(trainId)
                .collection(FIELD_MESSAGES)
                .add(
                    mapOf(
                        "uid" to user.uid,
                        "authorName" to currentAuthorName(),
                        "text" to clean,
                        "createdAt" to Timestamp.now()
                    )
                ).await()
            PostResult.Success
        }.getOrElse {
            PostResult.Failure(it.message?.substringBefore(" at ")?.take(140)
                ?: "Could not send")
        }
    }
}
