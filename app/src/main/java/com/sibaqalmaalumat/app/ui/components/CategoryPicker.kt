package com.sibaqalmaalumat.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.domain.model.QuestionCategories
import com.sibaqalmaalumat.app.ui.theme.SibaqColors
import com.sibaqalmaalumat.app.ui.theme.SibaqDesign

/**
 * Category picker (round 2, Ali's decision: the player chooses the
 * question category). «الكل» plus the six bank categories, in the
 * round-1 identity: deep violet surfaces, gold #e4b24f selection,
 * Cairo/Tajawal through [MaterialTheme]. The selected chip carries a
 * gold fill + thicker gold border + ✓ (never colour alone), every
 * chip is at least 48dp tall, and the selection is exposed to screen
 * readers as a selected state with an Arabic description.
 *
 * [selectedCategory] is "" for «الكل» or one of
 * [QuestionCategories.ALL]; the caller persists the choice.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CategoryPicker(
    selectedCategory: String,
    onCategoryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    note: String? = null,
) {
    Column(modifier = modifier) {
        Text(
            "فئة الأسئلة",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val options = listOf("" to QuestionCategories.ALL_LABEL) +
                QuestionCategories.ALL.map { it to it }
            options.forEach { (value, label) ->
                val isSelected = value == selectedCategory
                OutlinedButton(
                    onClick = { onCategoryChange(value) },
                    modifier = Modifier
                        .heightIn(min = SibaqDesign.MinTouchTarget)
                        .semantics {
                            selected = isSelected
                            stateDescription = if (isSelected) "مختارة" else "غير مختارة"
                            contentDescription = "فئة الأسئلة: $label"
                        },
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(
                        width = if (isSelected) 1.5.dp else 1.dp,
                        color = if (isSelected) {
                            SibaqColors.Gold
                        } else {
                            MaterialTheme.colorScheme.outline
                        },
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = if (isSelected) {
                            SibaqColors.Gold.copy(alpha = 0.28f)
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = (if (isSelected) "✓ " else "") + label,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = if (isSelected) {
                                FontWeight.ExtraBold
                            } else {
                                FontWeight.Bold
                            },
                        ),
                    )
                }
            }
        }
        if (note != null) {
            Text(
                note,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}
