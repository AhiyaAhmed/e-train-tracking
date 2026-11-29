package com.etrain.tracking.data.lostfound

import com.etrain.tracking.core.auth.AuthRepository
import com.etrain.tracking.core.auth.AuthState
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

/**
 * Lost & Found repository — same shape as ChatRepository: nullable
 * Firestore (app works offline from Room when Firebase is not configured),
 * AuthRepository for the current user, snapshot listeners via callbackFlow,
 * and runCatching everywhere so a backend failure never crashes the app.
 *
 * NOTE: no photo upload in this build — Firebase Storage needs a paid Blaze
 * plan and the project stays on free Spark. photoUrl is always null for now.
 */
class LostFoundRepository(
    private val firestore: FirebaseFirestore?,
    private val auth: AuthRepository
) {
    companion object {
        private const val COLLECTION = "lostFound"
        private const val FIELD_REPORTS = "reports"
        private const val PAGE_SIZE = 100L
    }

    sealed interface OpResult {
        data class Success(val itemId: String = "") : OpResult
        data class Failure(val reason: String) : OpResult
    }

    fun isAuthenticated(): Boolean = auth.current() is AuthState.SignedIn

    fun currentUid(): String? = when (val s = auth.current()) {
        is AuthState.SignedIn -> s.uid
        is AuthState.Anonymous -> s.uid
        else -> null
    }

    fun currentAuthorName(): String = when (val s = auth.current()) {
        is AuthState.SignedIn -> s.displayName?.takeIf { it.isNotBlank() }
            ?: s.email?.substringBefore("@")?.takeIf { it.isNotBlank() }
            ?: "Passenger"
        is AuthState.Anonymous -> "Passenger"
        else -> "Passenger"
    }

    fun isOwner(item: LostFoundItem): Boolean {
        val uid = currentUid() ?: return false
        return item.uid.isNotBlank() && item.uid == uid
    }

    /** Live list, newest first. Country/type filters are applied client-side. */
    fun itemsFlow(
        countryIso: String? = null,
        type: LostFoundType? = null
    ): Flow<List<LostFoundItem>> = callbackFlow {
        val fs = firestore
        if (fs == null) {
            trySend(emptyList())
            awaitClose { }
            return@callbackFlow
        }

        val reg = fs.collection(COLLECTION)
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(PAGE_SIZE)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    trySend(emptyList())
                    return@addSnapshotListener
                }
                val list = snap?.documents?.mapNotNull { doc ->
                    LostFoundItem.fromMap(doc.id, doc.data)
                } ?: emptyList()
                val filtered = list.filter {
                    (countryIso.isNullOrBlank() || it.countryIso == countryIso) &&
                        (type == null || it.type == type)
                }
                trySend(filtered)
            }

        awaitClose { reg.remove() }
    }

    /**
     * Creates a listing. Requires a signed-in (non-anonymous) account —
     * anonymous users are blocked, matching the chat rule.
     */
    suspend fun create(
        title: String,
        description: String,
        countryIso: String,
        countryName: String,
        stationName: String,
        type: LostFoundType
    ): OpResult {
        val fs = firestore ?: return OpResult.Failure("Lost & found is unavailable offline")
        val state = auth.current()
        if (state !is AuthState.SignedIn) {
            return OpResult.Failure("Sign in first")
        }

        val cleanTitle = title.trim()
        val cleanDesc = description.trim()
        if (cleanTitle.length < 3) return OpResult.Failure("Title is too short")
        if (cleanDesc.length < 10) return OpResult.Failure("Description is too short")
        if (countryIso.isBlank()) return OpResult.Failure("Country is required")
        if (stationName.trim().isBlank()) return OpResult.Failure("Station is required")

        return runCatching {
            val ref = fs.collection(COLLECTION).document()
            val now = Timestamp.now()
            val item = LostFoundItem(
                id = ref.id,
                type = type,
                countryIso = countryIso.trim(),
                countryName = countryName.trim(),
                stationName = stationName.trim(),
                title = cleanTitle,
                description = cleanDesc,
                photoUrl = null,
                status = LostFoundStatus.OPEN,
                uid = state.uid,
                authorName = currentAuthorName(),
                createdAt = now,
                updatedAt = now
            )
            ref.set(item.toMap()).await()
            OpResult.Success(ref.id)
        }.getOrElse {
            OpResult.Failure(it.message?.take(140) ?: "Could not save")
        }
    }

    /** Owner only — the Firestore rule enforces the same check server-side. */
    suspend fun updateStatus(itemId: String, status: LostFoundStatus): OpResult {
        val fs = firestore ?: return OpResult.Failure("Lost & found is unavailable offline")
        val uid = currentUid() ?: return OpResult.Failure("Sign in first")
        if (itemId.isBlank()) return OpResult.Failure("No item selected")

        return runCatching {
            val ref = fs.collection(COLLECTION).document(itemId)
            val owner = ref.get().await().getString("uid")
            if (owner != uid) return OpResult.Failure("Only the reporter can do this")
            ref.update(
                mapOf(
                    "status" to status.name,
                    "updatedAt" to Timestamp.now()
                )
            ).await()
            OpResult.Success(itemId)
        }.getOrElse {
            OpResult.Failure(it.message?.take(140) ?: "Could not update")
        }
    }

    /** Owner only — the Firestore rule enforces the same check server-side. */
    suspend fun delete(itemId: String): OpResult {
        val fs = firestore ?: return OpResult.Failure("Lost & found is unavailable offline")
        val uid = currentUid() ?: return OpResult.Failure("Sign in first")
        if (itemId.isBlank()) return OpResult.Failure("No item selected")

        return runCatching {
            val ref = fs.collection(COLLECTION).document(itemId)
            val owner = ref.get().await().getString("uid")
            if (owner != uid) return OpResult.Failure("Only the reporter can do this")
            ref.delete().await()
            OpResult.Success(itemId)
        }.getOrElse {
            OpResult.Failure(it.message?.take(140) ?: "Could not delete")
        }
    }

    /** Abuse report — any signed-in user; only admins can read reports. */
    suspend fun report(itemId: String, reason: String): OpResult {
        val fs = firestore ?: return OpResult.Failure("Lost & found is unavailable offline")
        val state = auth.current()
        if (state !is AuthState.SignedIn) {
            return OpResult.Failure("Sign in first")
        }
        val clean = reason.trim()
        if (clean.isEmpty()) return OpResult.Failure("Please add a reason")
        if (itemId.isBlank()) return OpResult.Failure("No item selected")

        return runCatching {
            fs.collection(COLLECTION)
                .document(itemId)
                .collection(FIELD_REPORTS)
                .add(
                    mapOf(
                        "reporterUid" to state.uid,
                        "reason" to clean,
                        "createdAt" to Timestamp.now()
                    )
                ).await()
            OpResult.Success(itemId)
        }.getOrElse {
            OpResult.Failure(it.message?.take(140) ?: "Could not report")
        }
    }
}
