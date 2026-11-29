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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.etrain.tracking.R
import com.etrain.tracking.data.chat.ChatRepository
import com.etrain.tracking.data.lostfound.LostFoundItem
import com.etrain.tracking.data.lostfound.LostFoundRepository
import com.etrain.tracking.data.lostfound.LostFoundStatus
import kotlinx.coroutines.launch

private val Bg = Color(0xFF0A1020)
private val Card = Color(0xFF141B2B)
private val Muted = Color(0xFF94A3B8)
private val Emerald = Color(0xFF34D399)
private val Orange = Color(0xFFF97316)
private val Blue = Color(0xFF60A5FA)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LostFoundDetailScreen(
    item: LostFoundItem,
    repo: LostFoundRepository,
    chatRepo: ChatRepository,
    onBack: () -> Unit,
    onSignInRequired: () -> Unit,
    onDeleted: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val isOwner = repo.isOwner(item)
    var showChat by remember { mutableStateOf(false) }
    var showReport by remember { mutableStateOf(false) }
    var reportReason by remember { mutableStateOf("") }
    var reportSent by remember { mutableStateOf(false) }
    var reportBusy by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = Bg,
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(R.string.lostfound_title), color = Color.White)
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
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
        ) {
            // Photo only when one exists — no placeholder, no dead button.
            // (No photo upload in this build: Storage needs a paid plan.)
            item.photoUrl?.let { url ->
                AsyncImage(
                    model = url,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(220.dp)
                )
            }

            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LostFoundTypeChip(item.type)
                    Spacer(Modifier.width(8.dp))
                    LostFoundStatusChip(item.status)
                    Spacer(Modifier.weight(1f))
                    Text(
                        lostFoundRelativeTime(item.createdAt.toDate().time),
                        color = Muted,
                        style = MaterialTheme.typography.labelSmall
                    )
                }

                Spacer(Modifier.height(12.dp))

                Text(
                    item.title,
                    color = Color.White,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )

                Spacer(Modifier.height(6.dp))

                Text(
                    "${item.stationName} · ${item.countryName}",
                    color = Blue,
                    style = MaterialTheme.typography.bodyMedium
                )

                Spacer(Modifier.height(16.dp))

                Text(
                    item.description,
                    color = Color(0xFFF1F5F9),
                    style = MaterialTheme.typography.bodyMedium
                )

                Spacer(Modifier.height(16.dp))

                Text(
                    item.authorName,
                    color = Muted,
                    style = MaterialTheme.typography.labelSmall
                )

                Spacer(Modifier.height(24.dp))

                error?.let {
                    Text(
                        it,
                        color = Orange,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }

                // ---- contact reporter (per-item chat thread) ----
                if (!isOwner) {
                    Button(
                        onClick = { showChat = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Emerald,
                            contentColor = Color(0xFF04121A)
                        )
                    ) {
                        Text(stringResource(R.string.lostfound_contact_reporter))
                    }
                    Spacer(Modifier.height(10.dp))
                }

                // ---- owner actions ----
                if (isOwner) {
                    if (item.status == LostFoundStatus.OPEN) {
                        OutlinedButton(
                            onClick = {
                                if (busy) return@OutlinedButton
                                busy = true
                                error = null
                                scope.launch {
                                    val res = repo.updateStatus(
                                        item.id, LostFoundStatus.CLAIMED
                                    )
                                    busy = false
                                    if (res is LostFoundRepository.OpResult.Failure) {
                                        error = res.reason
                                    }
                                }
                            },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = Emerald
                            )
                        ) {
                            Text(stringResource(R.string.lostfound_mark_claimed))
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    if (item.status == LostFoundStatus.CLAIMED) {
                        OutlinedButton(
                            onClick = {
                                if (busy) return@OutlinedButton
                                busy = true
                                error = null
                                scope.launch {
                                    val res = repo.updateStatus(
                                        item.id, LostFoundStatus.RESOLVED
                                    )
                                    busy = false
                                    if (res is LostFoundRepository.OpResult.Failure) {
                                        error = res.reason
                                    }
                                }
                            },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = Emerald
                            )
                        ) {
                            Text(stringResource(R.string.lostfound_mark_resolved))
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    TextButton(
                        onClick = { confirmDelete = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.lostfound_delete), color = Orange)
                    }
                    Spacer(Modifier.height(10.dp))
                }

                // ---- report this listing ----
                if (reportSent) {
                    Text(
                        stringResource(R.string.lostfound_report_sent),
                        color = Emerald,
                        style = MaterialTheme.typography.labelSmall
                    )
                } else {
                    TextButton(
                        onClick = { showReport = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            stringResource(R.string.lostfound_report_listing),
                            color = Muted
                        )
                    }
                }

                Spacer(Modifier.height(24.dp))
            }
        }
    }

    // ---- per-item chat: thread id "lostfound:{itemId}", item title as subtitle ----
    if (showChat) {
        ModalBottomSheet(
            onDismissRequest = { showChat = false },
            containerColor = Color(0xFF141B2B),
            dragHandle = null
        ) {
            ChatSheet(
                trainId = "lostfound:${item.id}",
                trainName = item.title,
                chatRepo = chatRepo,
                onSignInRequired = {
                    showChat = false
                    onSignInRequired()
                },
                onDismiss = { showChat = false }
            )
        }
    }

    // ---- report dialog ----
    if (showReport) {
        AlertDialog(
            onDismissRequest = { showReport = false },
            containerColor = Card,
            title = {
                Text(
                    stringResource(R.string.lostfound_report_listing),
                    color = Color.White
                )
            },
            text = {
                Column {
                    OutlinedTextField(
                        value = reportReason,
                        onValueChange = { reportReason = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = {
                            Text(
                                stringResource(R.string.lostfound_report_reason),
                                color = Muted
                            )
                        },
                        minLines = 2,
                        maxLines = 4,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = Bg,
                            unfocusedContainerColor = Bg,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedBorderColor = Emerald,
                            unfocusedBorderColor = Color(0xFF22304A),
                            cursorColor = Emerald
                        )
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (reportBusy || reportReason.isBlank()) return@TextButton
                        reportBusy = true
                        scope.launch {
                            val res = repo.report(item.id, reportReason)
                            reportBusy = false
                            when (res) {
                                is LostFoundRepository.OpResult.Success -> {
                                    showReport = false
                                    reportSent = true
                                }
                                is LostFoundRepository.OpResult.Failure -> {
                                    error = res.reason
                                    showReport = false
                                }
                            }
                        }
                    },
                    enabled = !reportBusy && reportReason.isNotBlank()
                ) { Text(stringResource(R.string.lostfound_submit), color = Emerald) }
            },
            dismissButton = {
                TextButton(onClick = { showReport = false }) {
                    Text(stringResource(R.string.action_cancel), color = Muted)
                }
            }
        )
    }

    // ---- delete confirmation ----
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = Card,
            title = {
                Text(stringResource(R.string.lostfound_delete), color = Color.White)
            },
            text = {
                Text(
                    stringResource(R.string.lostfound_delete_body, item.title),
                    color = Muted,
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = item
                    confirmDelete = false
                    scope.launch {
                        when (val res = repo.delete(target.id)) {
                            is LostFoundRepository.OpResult.Success -> onDeleted()
                            is LostFoundRepository.OpResult.Failure -> error = res.reason
                        }
                    }
                }) { Text(stringResource(R.string.lostfound_delete), color = Orange) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text(stringResource(R.string.action_cancel), color = Muted)
                }
            }
        )
    }
}
