package com.etrain.tracking.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.etrain.tracking.R
import com.etrain.tracking.data.country.Country
import com.etrain.tracking.data.lostfound.LostFoundRepository
import com.etrain.tracking.data.lostfound.LostFoundType
import kotlinx.coroutines.launch

private val Bg = Color(0xFF0A1020)
private val Card = Color(0xFF141B2B)
private val Muted = Color(0xFF94A3B8)
private val Emerald = Color(0xFF34D399)
private val Orange = Color(0xFFF97316)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LostFoundFormScreen(
    repo: LostFoundRepository,
    countries: List<Country>,
    onBack: () -> Unit,
    onSaved: () -> Unit,
    onSignInRequired: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val canSend = repo.isAuthenticated()
    var type by remember { mutableStateOf(LostFoundType.LOST) }
    var country by remember { mutableStateOf<Country?>(null) }
    var showCountryPicker by remember { mutableStateOf(false) }
    var station by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var submitting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var titleError by remember { mutableStateOf(false) }
    var descError by remember { mutableStateOf(false) }
    var stationError by remember { mutableStateOf(false) }
    var countryError by remember { mutableStateOf(false) }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = Card,
        unfocusedContainerColor = Card,
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White,
        focusedBorderColor = Emerald,
        unfocusedBorderColor = Color(0xFF22304A),
        cursorColor = Emerald
    )

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = Bg,
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(R.string.lostfound_report_item), color = Color.White)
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
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Spacer(Modifier.height(8.dp))

            if (!canSend) {
                Surface(color = Card, shape = RoundedCornerShape(12.dp)) {
                    Row(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            stringResource(R.string.lostfound_sign_in_required),
                            color = Muted,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onSignInRequired) {
                            Text(stringResource(R.string.auth_sign_in), color = Emerald)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }

            // ---- type selector ----
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = type == LostFoundType.LOST,
                    onClick = { type = LostFoundType.LOST },
                    label = { Text(stringResource(R.string.lostfound_type_lost)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Orange,
                        selectedLabelColor = Color(0xFF04121A)
                    )
                )
                FilterChip(
                    selected = type == LostFoundType.FOUND,
                    onClick = { type = LostFoundType.FOUND },
                    label = { Text(stringResource(R.string.lostfound_type_found)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Emerald,
                        selectedLabelColor = Color(0xFF04121A)
                    )
                )
            }

            Spacer(Modifier.height(16.dp))

            // ---- country picker ----
            Box(Modifier.fillMaxWidth().clickable { showCountryPicker = true }) {
                OutlinedTextField(
                    value = country?.let { "${it.flag} ${it.nameEn}" } ?: "",
                    onValueChange = {},
                    modifier = Modifier.fillMaxWidth(),
                    readOnly = true,
                    label = { Text(stringResource(R.string.lostfound_country), color = Muted) },
                    trailingIcon = {
                        Icon(
                            Icons.Default.ChevronRight,
                            contentDescription = null,
                            tint = Emerald
                        )
                    },
                    isError = countryError,
                    supportingText = if (countryError) {
                        { Text(stringResource(R.string.lostfound_error_country), color = Orange) }
                    } else null,
                    colors = fieldColors
                )
            }

            Spacer(Modifier.height(12.dp))

            // ---- station ----
            OutlinedTextField(
                value = station,
                onValueChange = { station = it; stationError = false },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.lostfound_station), color = Muted) },
                singleLine = true,
                isError = stationError,
                supportingText = if (stationError) {
                    { Text(stringResource(R.string.lostfound_error_station), color = Orange) }
                } else null,
                colors = fieldColors
            )

            Spacer(Modifier.height(12.dp))

            // ---- title ----
            OutlinedTextField(
                value = title,
                onValueChange = { title = it; titleError = false },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.lostfound_item_title), color = Muted) },
                singleLine = true,
                isError = titleError,
                supportingText = if (titleError) {
                    { Text(stringResource(R.string.lostfound_error_title), color = Orange) }
                } else null,
                colors = fieldColors
            )

            Spacer(Modifier.height(12.dp))

            // ---- description ----
            OutlinedTextField(
                value = description,
                onValueChange = { description = it; descError = false },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.lostfound_description), color = Muted) },
                minLines = 4,
                maxLines = 8,
                isError = descError,
                supportingText = if (descError) {
                    {
                        Text(
                            stringResource(R.string.lostfound_error_description),
                            color = Orange
                        )
                    }
                } else null,
                colors = fieldColors
            )

            Spacer(Modifier.height(16.dp))

            error?.let {
                Text(
                    it,
                    color = Orange,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }

            Button(
                onClick = {
                    if (submitting) return@Button
                    titleError = title.trim().length < 3
                    descError = description.trim().length < 10
                    stationError = station.trim().isBlank()
                    countryError = country == null
                    if (titleError || descError || stationError || countryError) {
                        error = null
                        return@Button
                    }
                    val picked = country ?: return@Button
                    submitting = true
                    error = null
                    scope.launch {
                        val res = repo.create(
                            title = title,
                            description = description,
                            countryIso = picked.iso,
                            countryName = picked.nameEn,
                            stationName = station,
                            type = type
                        )
                        submitting = false
                        when (res) {
                            is LostFoundRepository.OpResult.Success -> onSaved()
                            is LostFoundRepository.OpResult.Failure -> error = res.reason
                        }
                    }
                },
                enabled = canSend && !submitting,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Emerald,
                    contentColor = Color(0xFF04121A)
                )
            ) {
                if (submitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = Color(0xFF04121A),
                        strokeWidth = 2.dp
                    )
                } else {
                    Text(stringResource(R.string.lostfound_submit))
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    if (showCountryPicker) {
        ModalBottomSheet(
            onDismissRequest = { showCountryPicker = false },
            containerColor = Color(0xFF141B2B),
            dragHandle = null
        ) {
            CountryPickerSheet(
                countries = countries,
                selectedIso = country?.iso,
                onSelect = { c ->
                    country = c
                    countryError = false
                    showCountryPicker = false
                },
                onDismiss = { showCountryPicker = false }
            )
        }
    }
}
