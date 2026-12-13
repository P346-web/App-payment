package com.okwin.gateway.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val GatewayNavyBg = Color(0xFF0B1324)
val GatewaySurface = Color(0xFF131F38)
val GatewaySurfaceAlt = Color(0xFF1A2947)
val GatewayGold = Color(0xFFF5B82E)
val GatewayGreen = Color(0xFF22C55E)
val GatewayRed = Color(0xFFEF4444)
val GatewayAmber = Color(0xFFF59E0B)

private val GatewayDarkColors =
  darkColorScheme(
    primary = GatewayGold,
    onPrimary = GatewayNavyBg,
    secondary = GatewayGreen,
    onSecondary = Color.White,
    background = GatewayNavyBg,
    onBackground = Color(0xFFF8FAFC),
    surface = GatewaySurface,
    onSurface = Color(0xFFF8FAFC),
    surfaceVariant = GatewaySurfaceAlt,
    onSurfaceVariant = Color(0xFF94A3B8),
    outlineVariant = Color(0xFF2B3D61),
    error = GatewayRed,
    onError = Color.White,
  )

private val GatewayTypography =
  Typography(
    headlineSmall = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.ExtraBold),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold),
    bodyMedium = TextStyle(fontSize = 14.sp),
    labelLarge = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Bold),
  )

@Composable
fun GatewayTheme(content: @Composable () -> Unit) {
  MaterialTheme(
    colorScheme = GatewayDarkColors,
    typography = GatewayTypography,
    content = content,
  )
}
