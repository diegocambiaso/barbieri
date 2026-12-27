package com.barbieri.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.barbieri.app.data.CatalogData
import com.barbieri.app.data.StyleItem
import com.barbieri.app.data.TryOnModifiers
import com.barbieri.app.ui.components.SelectionBar
import com.barbieri.app.ui.components.StyleCard

@Composable
fun CatalogScreen(
    catalog: CatalogData,
    selectedHaircut: StyleItem?,
    selectedBeard: StyleItem?,
    modifiers: TryOnModifiers,
    canTryOn: Boolean,
    isFavorite: Boolean,
    onSelectHaircut: (StyleItem) -> Unit,
    onSelectBeard: (StyleItem) -> Unit,
    onOpenModifiers: () -> Unit,
    onToggleFavorite: () -> Unit,
    onTryOnClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var activeTab by remember { mutableIntStateOf(0) } // 0 = Cabello, 1 = Barba
    var hairCategory by remember { mutableStateOf("todos") }
    var beardCategory by remember { mutableStateOf("todos") }

    val visibleStyles = remember(activeTab, hairCategory, beardCategory, catalog) {
        if (activeTab == 0) {
            if (hairCategory == "todos") catalog.haircuts
            else catalog.haircuts.filter { it.category == hairCategory || it.isKeepCurrent }
        } else {
            if (beardCategory == "todos") catalog.beards
            else catalog.beards.filter { it.category == beardCategory || it.isKeepCurrent }
        }
    }

    val categories = if (activeTab == 0) catalog.hairCategories else catalog.beardCategories
    val currentCategory = if (activeTab == 0) hairCategory else beardCategory
    val activeModifiersCount = modifiers.activeCount()

    Column(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            Text(
                text = "Elige tu próximo look",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Combina libremente cabello y barba antes de probártelo en tu foto.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(14.dp))

            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = activeTab == 0,
                    onClick = { activeTab = 0 },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    colors = SegmentedButtonDefaults.colors(
                        activeContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        activeContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ),
                    label = { Text("Cabello (${catalog.haircuts.size})") }
                )
                SegmentedButton(
                    selected = activeTab == 1,
                    onClick = { activeTab = 1 },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    colors = SegmentedButtonDefaults.colors(
                        activeContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        activeContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ),
                    label = { Text("Barba (${catalog.beards.size})") }
                )
            }
            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenModifiers,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Tune,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (activeModifiersCount > 0) "Ajustes ($activeModifiersCount)" else "Ajustes",
                        style = MaterialTheme.typography.labelMedium
                    )
                }

                LazyRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(categories, key = { it.id }) { cat ->
                        FilterChip(
                            selected = currentCategory == cat.id,
                            onClick = {
                                if (activeTab == 0) hairCategory = cat.id else beardCategory = cat.id
                            },
                            label = { Text(cat.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                selectedLabelColor = MaterialTheme.colorScheme.primary
                            )
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(visibleStyles, key = { it.id }) { style ->
                val isSelected = if (activeTab == 0) {
                    selectedHaircut?.id == style.id
                } else {
                    selectedBeard?.id == style.id
                }
                StyleCard(
                    style = style,
                    selected = isSelected,
                    onClick = {
                        if (activeTab == 0) onSelectHaircut(style) else onSelectBeard(style)
                    }
                )
            }
        }

        SelectionBar(
            haircut = selectedHaircut,
            beard = selectedBeard,
            activeModifiersCount = activeModifiersCount,
            canTryOn = canTryOn,
            isFavorite = isFavorite,
            onToggleFavorite = onToggleFavorite,
            onTryOnClick = onTryOnClick
        )
    }
}
