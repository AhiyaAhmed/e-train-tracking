package com.etrain.tracking.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.etrain.tracking.R
import com.etrain.tracking.data.chat.ChatMessage
import com.etrain.tracking.data.chat.ChatRepository
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val Bg = Color(0xFF141B2B)
private val Card = Color(0xFF0A1020)
private val Mine = Color(0xFF1F3A2E)
private val Muted = Color(0xFF94A3B8)
private val Emerald = Color(0xFF34D399)
private val Orange = Color(0xFFF97316)

@Composable
fun ChatSheet(
    trainId: String,
    trainName: String,
    chatRepo: ChatRepository,
    onSignInRequired: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    var messages by remember { mutableStateOf<List<ChatMessage>>(emptyList()) }
    var draft by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val canSend = chatRepo.isAuthenticated()

    LaunchedEffect(trainId) {
        chatRepo.messages(trainId).collect { messages = it }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            runCatching { listState.animateScrollToItem(messages.lastIndex) }
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth().fillMaxHeight(0.88f),
        color = Bg,
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.chat_title),
                        color = Color.White,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        trainName,
                        color = Muted,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_close), color = Muted)
                }
            }

            HorizontalDivider(color = Color(0xFF22304A))

            if (messages.isEmpty()) {
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(R.string.chat_empty),
                        color = Muted,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(32.dp)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    state = listState,
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(messages, key = { it.messageId }) { m -> MessageBubble(m) }
                }
            }

            if (!canSend) {
                Surface(color = Card, shape = RoundedCornerShape(12.dp)) {
                    Row(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            stringResource(R.string.chat_sign_in_required),
                            color = Muted,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onSignInRequired) {
                            Text(stringResource(R.string.auth_sign_in), color = Emerald)
                        }
                    }
                }
            } else {
                error?.let {
                    Text(
                        it,
                        color = Orange,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = {
                            if (it.length <= ChatMessage.MAX_TEXT_LENGTH) draft = it
                        },
                        modifier = Modifier.weight(1f),
                        placeholder = {
                            Text(stringResource(R.string.chat_input_hint), color = Muted)
                        },
                        maxLines = 4,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = Card,
                            unfocusedContainerColor = Card,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedBorderColor = Emerald,
                            unfocusedBorderColor = Color(0xFF22304A),
                            cursorColor = Emerald
                        )
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            if (sending || draft.isBlank()) return@Button
                            sending = true
                            error = null
                            scope.launch {
                                val res = chatRepo.post(trainId, draft)
                                sending = false
                                when (res) {
                                    is ChatRepository.PostResult.Success -> draft = ""
                                    is ChatRepository.PostResult.Failure ->
                                        error = res.reason
                                }
                            }
                        },
                        enabled = !sending && draft.isNotBlank(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Emerald,
                            contentColor = Color(0xFF04121A)
                        )
                    ) {
                        Text(if (sending) "…" else stringResource(R.string.chat_send))
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(m: ChatMessage) {
    val stamp = remember(m.createdAtMs) {
        if (m.createdAtMs <= 0) ""
        else runCatching {
            DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
                .format(Instant.ofEpochMilli(m.createdAtMs).atZone(ZoneId.systemDefault()))
        }.getOrDefault("")
    }

    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (m.isMine) Arrangement.End else Arrangement.Start
    ) {
        Column(
            Modifier
                .widthIn(max = 280.dp)
                .background(
                    if (m.isMine) Mine else Card,
                    RoundedCornerShape(12.dp)
                )
                .padding(10.dp)
        ) {
            if (!m.isMine) {
                Text(
                    m.authorName,
                    color = Color(0xFF60A5FA),
                    style = MaterialTheme.typography.labelSmall
                )
                Spacer(Modifier.height(2.dp))
            }
            Text(
                m.text,
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(2.dp))
            Text(stamp, color = Muted, style = MaterialTheme.typography.labelSmall)
        }
    }
}
