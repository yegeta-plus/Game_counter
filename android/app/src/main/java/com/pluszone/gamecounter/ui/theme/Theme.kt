package com.pluszone.gamecounter.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object PlusZoneColors {
    val MintWhite = Color(0xFFEEF8F0)
    val CardWhite = Color(0xFFFFFFFF)
    val Emerald = Color(0xFF2E9E5B)
    val EmeraldSoft = Color(0xFFDFF3E5)
    val DeepInk = Color(0xFF22302A)
    val MutedInk = Color(0xFF5D6F66)
    val Blue = Color(0xFF2F7FD8)
    val BlueSoft = Color(0xFFE8F1FC)
    val Crimson = Color(0xFFD9433B)
    val CrimsonSoft = Color(0xFFFBDAD7)
    val BorderMint = Color(0xFFC6E6D1)
    val Amber = Color(0xFFEE8A2A)
    val AmberSoft = Color(0xFFFFF0DE)
}

val TabularClockStyle = TextStyle(
    fontFeatureSettings = "tnum",
    fontWeight = FontWeight.Bold,
    fontSize = 20.sp,
    color = PlusZoneColors.DeepInk
)

val TabularAmountStyle = TextStyle(
    fontFeatureSettings = "tnum",
    fontWeight = FontWeight.ExtraBold,
    fontSize = 18.sp,
    color = PlusZoneColors.Emerald
)

private val PlusZoneColorScheme = lightColorScheme(
    primary = PlusZoneColors.Emerald,
    onPrimary = Color.White,
    secondary = PlusZoneColors.Blue,
    onSecondary = Color.White,
    error = PlusZoneColors.Crimson,
    onError = Color.White,
    background = PlusZoneColors.MintWhite,
    onBackground = PlusZoneColors.DeepInk,
    surface = PlusZoneColors.CardWhite,
    onSurface = PlusZoneColors.DeepInk,
    surfaceVariant = PlusZoneColors.EmeraldSoft,
    onSurfaceVariant = PlusZoneColors.MutedInk,
    outline = PlusZoneColors.BorderMint
)

@Composable
fun PlusZoneTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = PlusZoneColorScheme,
        typography = Typography(),
        content = content
    )
}
