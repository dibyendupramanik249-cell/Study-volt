package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private val DarkColorScheme = darkColorScheme(
  primary = ScholarIndigoLight,
  onPrimary = ScholarIndigoDark,
  primaryContainer = ScholarIndigo,
  onPrimaryContainer = Color.White,
  secondary = WarmAmberLight,
  onSecondary = Color(0xFF281800),
  tertiary = MasterySageLight,
  onTertiary = Color(0xFF00210B),
  background = MidnightBackground,
  onBackground = Color(0xFFF1F5F9),
  surface = MidnightSurface,
  onSurface = Color(0xFFF1F5F9),
  surfaceVariant = MidnightSurfaceVariant,
  onSurfaceVariant = Color(0xFFCBD5E1),
  error = Color(0xFFF87171),
)

private val LightColorScheme = lightColorScheme(
  primary = ScholarIndigo,
  onPrimary = Color.White,
  primaryContainer = Color(0xFFDCE2F9),
  onPrimaryContainer = ScholarIndigoDark,
  secondary = WarmAmber,
  onSecondary = Color.White,
  secondaryContainer = Color(0xFFFEF3C7),
  onSecondaryContainer = Color(0xFF451A03),
  tertiary = MasterySage,
  onTertiary = Color.White,
  tertiaryContainer = Color(0xFFDCFCE7),
  onTertiaryContainer = Color(0xFF052E16),
  background = ParchmentBackground,
  onBackground = Color(0xFF0F172A),
  surface = ParchmentSurface,
  onSurface = Color(0xFF0F172A),
  surfaceVariant = ParchmentSurfaceVariant,
  onSurfaceVariant = Color(0xFF475569),
  error = CrimsonGap,
)

private val StudyVaultShapes = Shapes(
  small = RoundedCornerShape(10.dp),
  medium = RoundedCornerShape(16.dp),
  large = RoundedCornerShape(22.dp),
)

@Composable
fun StudyVaultTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  dynamicColor: Boolean = false,
  content: @Composable () -> Unit,
) {
  val colorScheme = when {
    dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
      val context = LocalContext.current
      if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    }
    darkTheme -> DarkColorScheme
    else -> LightColorScheme
  }

  MaterialTheme(
    colorScheme = colorScheme,
    typography = StudyVaultTypography,
    shapes = StudyVaultShapes,
    content = content,
  )
}
