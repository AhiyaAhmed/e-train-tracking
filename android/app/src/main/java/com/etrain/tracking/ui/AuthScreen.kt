package com.etrain.tracking.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.etrain.tracking.R
import com.etrain.tracking.core.auth.AuthRepository
import kotlinx.coroutines.launch

private val Bg = Color(0xFF0A1020)
private val Card = Color(0xFF141B2B)
private val Line = Color(0xFF22304A)
private val Muted = Color(0xFF94A3B8)
private val Emerald = Color(0xFF34D399)
private val Orange = Color(0xFFF97316)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuthScreen(
    onBack: () -> Unit,
    onAuthenticated: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ctx = LocalContext.current
    val repo = remember { AuthRepository() }
    val scope = rememberCoroutineScope()

    var isSignUp by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun submit() {
        if (busy) return
        error = null
        val trimmedEmail = email.trim()
        if (trimmedEmail.isBlank() || !trimmedEmail.contains("@")) {
            error = "Enter a valid email address"
            return
        }
        if (password.length < 6) {
            error = "Password must be at least 6 characters"
            return
        }
        if (isSignUp && displayName.trim().length < 2) {
            error = "Display name needs at least 2 characters"
            return
        }
        busy = true
        scope.launch {
            val result = runCatching {
                if (isSignUp) repo.signUp(trimmedEmail, password, displayName)
                else repo.signIn(trimmedEmail, password)
            }
            busy = false
            result
                .onSuccess { onAuthenticated() }
                .onFailure { error = mapFirebaseError(it.message) }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = Bg,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(
                            if (isSignUp) R.string.auth_sign_up_title
                            else R.string.auth_sign_in_title
                        ),
                        color = Color.White
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            stringResource(R.string.action_back),
                            tint = Color.White
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Bg)
            )
        }
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(R.string.auth_blurb),
                color = Muted,
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(20.dp))

            if (isSignUp) {
                AuthField(
                    label = stringResource(R.string.auth_display_name),
                    value = displayName,
                    onValueChange = { displayName = it },
                    keyboardType = KeyboardType.Text
                )
                Spacer(Modifier.height(12.dp))
            }

            AuthField(
                label = stringResource(R.string.auth_email),
                value = email,
                onValueChange = { email = it },
                keyboardType = KeyboardType.Email
            )
            Spacer(Modifier.height(12.dp))

            AuthField(
                label = stringResource(R.string.auth_password),
                value = password,
                onValueChange = { password = it },
                keyboardType = KeyboardType.Password,
                isPassword = true,
                showPassword = showPassword,
                onTogglePassword = { showPassword = !showPassword }
            )

            error?.let {
                Spacer(Modifier.height(12.dp))
                Surface(color = Orange.copy(alpha = 0.12f), shape = RoundedCornerShape(10.dp)) {
                    Text(
                        it,
                        modifier = Modifier.padding(12.dp),
                        color = Orange,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            Spacer(Modifier.height(20.dp))
            Button(
                onClick = { submit() },
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(14.dp),
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Emerald,
                    contentColor = Color(0xFF04121A)
                )
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = Color(0xFF04121A)
                    )
                } else {
                    Text(
                        stringResource(
                            if (isSignUp) R.string.auth_create_account
                            else R.string.auth_sign_in
                        ),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            TextButton(
                onClick = { isSignUp = !isSignUp; error = null },
                modifier = Modifier.align(Alignment.CenterHorizontally)
            ) {
                Text(
                    stringResource(
                        if (isSignUp) R.string.auth_switch_to_sign_in
                        else R.string.auth_switch_to_sign_up
                    ),
                    color = Color(0xFF60A5FA)
                )
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun AuthField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    keyboardType: KeyboardType,
    isPassword: Boolean = false,
    showPassword: Boolean = false,
    onTogglePassword: (() -> Unit)? = null
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, color = Muted) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
            keyboardType = keyboardType,
            imeAction = ImeAction.Next
        ),
        visualTransformation = if (isPassword && !showPassword)
            PasswordVisualTransformation() else VisualTransformation.None,
        trailingIcon = if (isPassword && onTogglePassword != null) {
            {
                TextButton(onClick = onTogglePassword) {
                    Text(
                        if (showPassword) "Hide" else "Show",
                        color = Color(0xFF60A5FA),
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        } else null,
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = Card,
            unfocusedContainerColor = Card,
            focusedTextColor = Color.White,
            unfocusedTextColor = Color.White,
            focusedBorderColor = Emerald,
            unfocusedBorderColor = Line,
            cursorColor = Emerald
        )
    )
}

private fun mapFirebaseError(msg: String?): String {
    val m = msg ?: return "Something went wrong"
    return when {
        m.contains("email address is already in use", true) ->
            "This email is already registered. Sign in instead."
        m.contains("password is invalid", true) ||
            m.contains("INVALID_LOGIN_CREDENTIALS", true) ->
            "Wrong email or password."
        m.contains("no user record", true) -> "No account found for this email."
        m.contains("network", true) -> "Network error. Check your connection."
        m.contains("credential is already linked", true) ->
            "This email is linked to another account."
        else -> m.substringBefore(" at ").take(160)
    }
}
