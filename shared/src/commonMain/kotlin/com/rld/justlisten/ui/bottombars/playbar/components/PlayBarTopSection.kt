package com.rld.justlisten.ui.bottombars.playbar.components

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.rld.justlisten.ui.utils.lerp

@Composable
fun PlayBarTopSection(
    currentFractionProvider: () -> Float,
    onCollapsedClicked: () -> Unit,
    isCompactLandscape: Boolean = false,
) {
    val isClickable = remember(currentFractionProvider) {
        derivedStateOf { currentFractionProvider() > 0.85f }
    }
    val expandedHeight = if (isCompactLandscape) 44f else 56f

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .displayCutoutPadding()
            .layout { measurable, constraints ->
                val fraction = currentFractionProvider()
                val heightPx = lerp(0f, expandedHeight, fraction).dp.toPx().toInt()
                val placeable = measurable.measure(
                    constraints.copy(
                        minHeight = heightPx,
                        maxHeight = heightPx
                    )
                )
                layout(placeable.width, heightPx) {
                    placeable.place(0, 0)
                }
            }
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isClickable.value) {
            IconButton(
                onClick = onCollapsedClicked,
                modifier = Modifier
                    .size(48.dp)
                    .graphicsLayer {
                        val fraction = currentFractionProvider()
                        alpha = ((fraction - 0.85f) / 0.15f).coerceIn(0f, 1f)
                    }
                    .semantics {
                        role = Role.Button
                        contentDescription = "Collapse player"
                    }
            ) {
                Icon(
                    imageVector = Icons.Default.ExpandMore,
                    modifier = Modifier.size(32.dp),
                    contentDescription = null,
                    tint = Color.White
                )
            }
        }
    }
}