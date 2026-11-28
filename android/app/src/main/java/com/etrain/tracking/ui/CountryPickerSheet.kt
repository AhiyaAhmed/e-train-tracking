package com.etrain.tracking.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.etrain.tracking.data.country.Country
import com.etrain.tracking.data.country.CoverageLevel

private val SheetBg = Color(0xFF141B2B)
private val LineColor = Color(0xFF22304A)
private val TextMuted = Color(0xFF94A3B8)

private fun coverageColor(level: CoverageLevel): Color = when (level) {
    CoverageLevel.OFFICIAL_LIVE -> Color(0xFF34D399)
    CoverageLevel.PARTIAL_LIVE -> Color(0xFFFBBF24)
    CoverageLevel.SCHEDULE_ONLY -> Color(0xFF60A5FA)
    CoverageLevel.COMMUNITY_ONLY -> Color(0xFFA78BFA)
    CoverageLevel.NONE -> Color(0xFF64748B)
}

@Composable
fun CountryPickerSheet(
    countries: List<Country>,
    selectedIso: String?,
    onSelect: (Country?) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    var query by remember { mutableStateOf("") }

    val filtered = remember(countries, query) { countries.filter { it.matches(query) } }
    val grouped = remember(filtered) { filtered.groupBy { it.region }.toSortedMap() }

    Surface(
        modifier = modifier.fillMaxWidth().fillMaxHeight(0.85f),
        color = SheetBg,
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    ) {
        Column(Modifier.padding(20.dp)) {
            Box(
                Modifier.align(Alignment.CenterHorizontally)
                    .width(40.dp).height(4.dp)
                    .background(LineColor, RoundedCornerShape(2.dp))
            )
            Spacer(Modifier.height(16.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Country",
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onDismiss) { Text("Close", color = TextMuted) }
            }

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search country or code", color = TextMuted) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    focusedBorderColor = Color(0xFF34D399),
                    unfocusedBorderColor = LineColor,
                    cursorColor = Color(0xFF34D399)
                )
            )

            Spacer(Modifier.height(10.dp))

            Row(
                Modifier.fillMaxWidth().clickable { onSelect(null) }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "All countries",
                    color = if (selectedIso == null) Color(0xFF34D399) else Color.White,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f)
                )
                if (selectedIso == null) Text("selected", color = TextMuted,
                    style = MaterialTheme.typography.labelSmall)
            }

            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                grouped.forEach { (region, list) ->
                    item(key = "hdr-$region") {
                        Text(
                            region.uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = TextMuted,
                            modifier = Modifier.padding(top = 14.dp, bottom = 6.dp)
                        )
                    }
                    items(list, key = { it.iso }) { c ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable { onSelect(c) }
                                .padding(vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(c.flag, style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    c.nameEn,
                                    color = if (c.iso == selectedIso) Color(0xFF34D399) else Color.White,
                                    style = MaterialTheme.typography.bodyLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (c.nameLocal.isNotBlank() && c.nameLocal != c.nameEn) {
                                    Text(
                                        c.nameLocal,
                                        color = TextMuted,
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            val col = coverageColor(c.coverage.level)
                            Box(
                                Modifier
                                    .background(col.copy(alpha = 0.14f), RoundedCornerShape(50))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    c.coverageLabel,
                                    color = col,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
