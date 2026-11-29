package com.etrain.tracking.core.auth

sealed interface AuthState {
    data object SignedOut : AuthState
    data class Anonymous(val uid: String) : AuthState
    data class SignedIn(
        val uid: String,
        val email: String?,
        val displayName: String?
    ) : AuthState {
        val hasRealAccount: Boolean get() = !email.isNullOrBlank()
    }
}
