package com.sibaqalmaalumat.app.ui.components

import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * Real back button (48dp). In RTL, back points right (→) while forward
 * (next level / next question) points left (←). Several screens used to
 * show «رجوع» as plain non-clickable text — a dead end for the thumb.
 */
@Composable
fun BackButton(onBack: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(
        onClick = onBack,
        modifier = modifier.height(48.dp).semantics { contentDescription = "رجوع" },
    ) {
        Text(
            "→ رجوع",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
