package com.sibaqalmaalumat.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.domain.model.Avatar
import com.sibaqalmaalumat.app.ui.theme.SibaqColors

/**
 * Faceless avatar (SPEC §5.4): the default shows the player's first letter;
 * the others show their emoji content icon on a gradient-ish background.
 * No faces anywhere.
 */
@Composable
fun AvatarView(
    avatar: Avatar,
    name: String,
    size: Dp = 56.dp,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val bg = when (avatar) {
        Avatar.DEFAULT -> SibaqColors.Gold
        Avatar.LION -> Color(0xFF92400E)
        Avatar.FALCON -> Color(0xFF0369A1)
        Avatar.CRESCENT -> SibaqColors.GoldDeep
        Avatar.BOOK -> Color(0xFF6D28D9)
        Avatar.STAR -> Color(0xFFA16207)
        Avatar.LANTERN -> Color(0xFFB45309)
        Avatar.SHIELD -> Color(0xFF0F766E)
    }
    val label = if (avatar == Avatar.DEFAULT) name.take(1).ifEmpty { "ض" } else avatar.emoji
    Box(
        modifier = modifier
            .size(if (onClick != null) maxOf(size, 48.dp) else size)
            .clip(CircleShape)
            .background(bg)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .semantics { contentDescription = "الأفاتار: ${avatar.labelAr}" },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = if (avatar == Avatar.DEFAULT) {
                MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Black)
            } else {
                MaterialTheme.typography.headlineMedium
            },
            color = if (avatar == Avatar.DEFAULT) Color(0xFF1A1206) else Color.White,
        )
    }
}
