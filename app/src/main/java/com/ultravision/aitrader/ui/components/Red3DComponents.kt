package com.ultravision.aitrader.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ultravision.aitrader.ui.theme.UltraColors

@Composable
fun RedGlowCard(
    modifier: Modifier = Modifier,
    glowing: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val borderColor by animateColorAsState(
        targetValue = if (glowing) UltraColors.RedBorderGlow else UltraColors.SubtleBorder,
        animationSpec = tween(250),
        label = "cardBorder"
    )
    val shape = RoundedCornerShape(16.dp)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .shadow(
                elevation = if (glowing) 12.dp else 6.dp,
                shape = shape,
                ambientColor = UltraColors.Crimson,
                spotColor = UltraColors.Ruby
            ),
        shape = shape,
        color = UltraColors.DarkCharcoal,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            UltraColors.ElevatedCharcoal.copy(alpha = 0.7f),
                            UltraColors.DarkCharcoal
                        )
                    )
                )
                .padding(16.dp),
            content = content
        )
    }
}

@Composable
fun Red3DButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    secondaryDark: Boolean = false
) {
    val shape = RoundedCornerShape(12.dp)
    val gradient = when {
        !enabled -> Brush.verticalGradient(
            listOf(Color(0xFF27272F), Color(0xFF1A1A20))
        )
        secondaryDark -> Brush.verticalGradient(
            listOf(Color(0xFF331418), Color(0xFF1E0B0E))
        )
        else -> Brush.verticalGradient(
            listOf(Color(0xFFF87171), Color(0xFFDC2626), Color(0xFF991B1B))
        )
    }
    val borderBrush = Brush.verticalGradient(
        listOf(
            if (enabled) Color(0xAAFCA5A5) else Color(0xFF3F3F46),
            if (enabled) Color(0xFF7F1D1D) else Color(0xFF27272A)
        )
    )

    Box(
        modifier = modifier
            .height(46.dp)
            .shadow(
                elevation = if (enabled && !secondaryDark) 10.dp else 4.dp,
                shape = shape,
                ambientColor = UltraColors.Crimson,
                spotColor = UltraColors.Ruby
            )
            .clip(shape)
            .background(gradient)
            .border(1.dp, borderBrush, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = if (enabled) Color.White else Color(0xFF71717A),
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun AnimatedAiStatusIndicator(
    label: String,
    active: Boolean,
    color: Color
) {
    val infiniteTransition = rememberInfiniteTransition(label = "aiPulse")
    val alpha by infiniteTransition.animateFloat(
        initialValue = if (active) 0.4f else 0.9f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(900),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dotAlpha"
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF1A1B24))
            .border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color.copy(alpha = alpha))
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            color = color,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text = text,
        color = UltraColors.Ruby,
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.8.sp
    )
}

@Composable
fun KeyValueRow(
    label: String,
    value: String,
    valueColor: Color = UltraColors.TextPrimary
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            color = UltraColors.TextSecondary,
            fontSize = 12.5.sp,
            modifier = Modifier.weight(0.42f)
        )
        Text(
            text = value,
            color = valueColor,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.weight(0.58f)
        )
    }
}
