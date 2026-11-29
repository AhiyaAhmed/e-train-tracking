package com.etrain.tracking.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.etrain.tracking.R
import com.etrain.tracking.core.i18n.AppLanguage
import com.etrain.tracking.core.i18n.LocaleStore

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onImportRoute: () -> Unit = {},
    onManageRoutes: () -> Unit = {},
    onLostFound: () -> Unit = {},
    accountLabel: String = "",
    onAccountTap: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val ctx = LocalContext.current
    var current by remember { mutableStateOf(LocaleStore.effective(ctx)) }
    var showPicker by remember { mutableStateOf(false) }
    // true when the user has not chosen a language and the device one is used
    var usingSystemLanguage by remember { mutableStateOf(LocaleStore.savedTag(ctx) == null) }

    fun applyLanguage(lang: AppLanguage) {
        LocaleStore.save(ctx, lang)
        usingSystemLanguage = false
        current = lang
        findActivity(ctx)?.recreate()
    }

    fun useSystemLanguage() {
        LocaleStore.clear(ctx)
        usingSystemLanguage = true
        current = AppLanguage.fromDevice(java.util.Locale.getDefault().language)
        findActivity(ctx)?.recreate()
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = Color(0xFF0A1020),
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(R.string.settings_title), color = Color.White)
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
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color(0xFF0A1020)
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(8.dp))

            // ---- account ----
            SectionCard {
                Row(
                    Modifier.fillMaxWidth().clickable(onClick = onAccountTap).padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.settings_account),
                            color = Color.White,
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            accountLabel,
                            color = Color(0xFF94A3B8),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    Icon(
                        Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = Color(0xFF34D399)
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // ---- language ----
            SectionCard {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { showPicker = true }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.settings_language),
                            color = Color.White,
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            if (usingSystemLanguage)
                                stringResource(R.string.settings_language_system)
                            else
                                "${current.nativeName} · ${current.englishName}",
                            color = Color(0xFF94A3B8),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    Icon(
                        Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = Color(0xFF34D399)
                    )
                }

                if (!usingSystemLanguage) {
                    HorizontalDivider(color = Color(0xFF22304A))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { useSystemLanguage() }
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            stringResource(R.string.settings_language_system),
                            color = Color(0xFF60A5FA),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // ---- GPS sync ----
            SectionCard {
                Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                    GpsSyncStatusRow()
                }
            }

            Spacer(Modifier.height(12.dp))

            SectionCard {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onImportRoute() }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.settings_import_route),
                            color = Color.White,
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            stringResource(R.string.settings_local_routes_sub),
                            color = Color(0xFF94A3B8),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    Icon(
                        Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = Color(0xFF34D399)
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // ---- known routes ----
            SectionCard {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onManageRoutes)
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.settings_known_routes),
                            color = Color.White,
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            stringResource(R.string.settings_known_routes_sub),
                            color = Color(0xFF94A3B8),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    Icon(
                        Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = Color(0xFF34D399)
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // ---- lost & found ----
            SectionCard {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onLostFound)
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.settings_lostfound),
                            color = Color.White,
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            stringResource(R.string.settings_lostfound_sub),
                            color = Color(0xFF94A3B8),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    Icon(
                        Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = Color(0xFF34D399)
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // ---- about ----
            SectionCard {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        stringResource(R.string.settings_about),
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        stringResource(R.string.settings_about_body),
                        color = Color(0xFF94A3B8),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }

    if (showPicker) {
        ModalBottomSheet(
            onDismissRequest = { showPicker = false },
            containerColor = Color(0xFF141B2B),
            dragHandle = null
        ) {
            LanguagePickerSheet(
                current = current,
                onSelect = { lang ->
                    showPicker = false
                    if (lang != current || usingSystemLanguage) applyLanguage(lang)
                },
                onDismiss = { showPicker = false }
            )
        }
    }
}

@Composable
private fun SectionCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = Color(0xFF141B2B),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(content = content)
    }
}

/** LocalContext may be a ContextThemeWrapper — walk up until the Activity. */
private fun findActivity(ctx: Context): Activity? {
    var c: Context? = ctx
    var guard = 0
    while (c is ContextWrapper && guard++ < 10) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}
