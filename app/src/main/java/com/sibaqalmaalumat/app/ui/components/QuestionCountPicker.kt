package com.sibaqalmaalumat.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.domain.usecase.MatchLength
import com.sibaqalmaalumat.app.ui.theme.SibaqColors

/**
 * Match-length picker (round 2 package B): 5/10/15/20 questions, the
 * player's pick, remembered across modes. Same gold-selected outlined
 * buttons as the robot-level picker and the friend-room sheet, so every
 * length choice in the app looks and reads the same (RTL, Cairo/Tajawal
 * via MaterialTheme).
 */
@Composable
fun QuestionCountPicker(
    selectedCount: Int,
    onSelectCount: (Int) -> Unit,
    modifier: Modifier = Modifier,
    label: String = "عدد الأسئلة",
) {
    Column(modifier = modifier) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MatchLength.CHOICES.forEach { n ->
                val selected = n == selectedCount
                OutlinedButton(
                    onClick = { onSelectCount(n) },
                    modifier = Modifier.weight(1f).height(48.dp)
                        .semantics {
                            contentDescription = "عدد الأسئلة: $n"
                            stateDescription = if (selected) "مختار" else "غير مختار"
                        },
                    colors = if (selected) {
                        ButtonDefaults.outlinedButtonColors(
                            containerColor = SibaqColors.Gold.copy(alpha = 0.25f),
                        )
                    } else {
                        ButtonDefaults.outlinedButtonColors()
                    },
                ) {
                    Text(
                        (if (selected) "✓ " else "") + "$n",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}
