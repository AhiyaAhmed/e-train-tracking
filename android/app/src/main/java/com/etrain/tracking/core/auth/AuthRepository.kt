package com.etrain.tracking.core.auth

import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.UserProfileChangeRequest
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

class AuthRepository {

    private val auth = FirebaseAuth.getInstance()

    fun current(): AuthState = toState(auth.currentUser)

    fun observe(): Flow<AuthState> = callbackFlow {
        val listener = FirebaseAuth.AuthStateListener { trySend(toState(it.currentUser)) }
        auth.addAuthStateListener(listener)
        awaitClose { auth.removeAuthStateListener(listener) }
    }

    /** Silent sign-in so community features have a uid without any prompt. */
    suspend fun ensureAnonymous(): AuthState {
        val existing = auth.currentUser
        if (existing != null) return toState(existing)
        val result = auth.signInAnonymously().await()
        return toState(result.user)
    }

    suspend fun signIn(email: String, password: String): AuthState {
        val result = auth.signInWithEmailAndPassword(email.trim(), password).await()
        return toState(result.user)
    }

    /**
     * If an anonymous session already exists, upgrade it in place so any
     * data written under that uid (chat messages, alarms) carries over.
     * Otherwise create a fresh account.
     */
    suspend fun signUp(email: String, password: String, displayName: String): AuthState {
        val user = auth.currentUser
        val cleanName = displayName.trim().take(40)
        return if (user != null && user.isAnonymous) {
            val credential = EmailAuthProvider.getCredential(email.trim(), password)
            val upgraded = user.linkWithCredential(credential).await().user
                ?: return AuthState.SignedOut
            if (cleanName.isNotBlank()) {
                runCatching {
                    upgraded.updateProfile(
                        UserProfileChangeRequest.Builder()
                            .setDisplayName(cleanName)
                            .build()
                    ).await()
                }
            }
            toState(auth.currentUser)
        } else {
            val created = auth.createUserWithEmailAndPassword(email.trim(), password).await().user
                ?: return AuthState.SignedOut
            if (cleanName.isNotBlank()) {
                runCatching {
                    created.updateProfile(
                        UserProfileChangeRequest.Builder()
                            .setDisplayName(cleanName)
                            .build()
                    ).await()
                }
            }
            toState(auth.currentUser)
        }
    }

    suspend fun signOut() {
        auth.signOut()
    }

    suspend fun updateDisplayName(name: String) {
        val user = auth.currentUser ?: return
        runCatching {
            user.updateProfile(
                UserProfileChangeRequest.Builder()
                    .setDisplayName(name.trim().take(40))
                    .build()
            ).await()
        }
    }

    private fun toState(user: FirebaseUser?): AuthState = when {
        user == null -> AuthState.SignedOut
        user.isAnonymous -> AuthState.Anonymous(user.uid)
        else -> AuthState.SignedIn(user.uid, user.email, user.displayName)
    }
}
