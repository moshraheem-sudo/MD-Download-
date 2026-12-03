package com.irq.torrent.ui.theme

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.irq.torrent.storage.settings.AppLanguageMode
import com.irq.torrent.storage.settings.AppThemeMode
import com.irq.torrent.ui.R
import java.util.Locale

object TorrentPalette {
  val CyanPrimary = Color(0xFF00B8D9)
  val CyanDark = Color(0xFF00839E)
  val Emerald = Color(0xFF10B981)
  val Amber = Color(0xFFF59E0B)
  val Coral = Color(0xFFEF4444)

  val DarkBackground = Color(0xFF0B1018)
  val DarkSurface = Color(0xFF121923)
  val DarkSurfaceVariant = Color(0xFF1A2433)
  val DarkOutline = Color(0xFF283548)

  val LightBackground = Color(0xFFF4F7FB)
  val LightSurface = Color(0xFFFFFFFF)
  val LightSurfaceVariant = Color(0xFFE7EEF6)
  val LightOutline = Color(0xFFCBD5E1)
}

private val DarkColorScheme =
    darkColorScheme(
        primary = TorrentPalette.CyanPrimary,
        onPrimary = Color(0xFF002029),
        primaryContainer = Color(0xFF003B4A),
        onPrimaryContainer = Color(0xFFB4F0FF),
        secondary = TorrentPalette.Emerald,
        onSecondary = Color(0xFF00291B),
        secondaryContainer = Color(0xFF083B2A),
        onSecondaryContainer = Color(0xFFA7F3D0),
        tertiary = TorrentPalette.Amber,
        background = TorrentPalette.DarkBackground,
        onBackground = Color(0xFFE8EEF5),
        surface = TorrentPalette.DarkSurface,
        onSurface = Color(0xFFE8EEF5),
        surfaceVariant = TorrentPalette.DarkSurfaceVariant,
        onSurfaceVariant = Color(0xFF9FB0C7),
        outline = TorrentPalette.DarkOutline,
        error = TorrentPalette.Coral,
        onError = Color.White,
    )

private val LightColorScheme =
    lightColorScheme(
        primary = TorrentPalette.CyanDark,
        onPrimary = Color.White,
        primaryContainer = Color(0xFFD0F4FF),
        onPrimaryContainer = Color(0xFF002633),
        secondary = Color(0xFF059669),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFD1FAE5),
        onSecondaryContainer = Color(0xFF022C22),
        tertiary = Color(0xFFD97706),
        background = TorrentPalette.LightBackground,
        onBackground = Color(0xFF0F172A),
        surface = TorrentPalette.LightSurface,
        onSurface = Color(0xFF0F172A),
        surfaceVariant = TorrentPalette.LightSurfaceVariant,
        onSurfaceVariant = Color(0xFF475569),
        outline = TorrentPalette.LightOutline,
        error = Color(0xFFDC2626),
        onError = Color.White,
    )

val DisplayFontFamily = FontFamily(Font(R.font.plus_jakarta_sans, FontWeight.Normal))
val MonoFontFamily = FontFamily(Font(R.font.jetbrains_mono, FontWeight.Normal))

val TorrentTypography =
    Typography(
        headlineMedium =
            TextStyle(
                fontFamily = DisplayFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 24.sp,
                lineHeight = 30.sp,
            ),
        titleLarge =
            TextStyle(
                fontFamily = DisplayFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 20.sp,
                lineHeight = 26.sp,
            ),
        titleMedium =
            TextStyle(
                fontFamily = DisplayFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
                lineHeight = 22.sp,
            ),
        bodyLarge =
            TextStyle(
                fontFamily = DisplayFontFamily,
                fontWeight = FontWeight.Normal,
                fontSize = 15.sp,
                lineHeight = 22.sp,
            ),
        bodyMedium =
            TextStyle(
                fontFamily = DisplayFontFamily,
                fontWeight = FontWeight.Normal,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            ),
        labelLarge =
            TextStyle(
                fontFamily = DisplayFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            ),
        labelMedium =
            TextStyle(
                fontFamily = MonoFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 11.sp,
                lineHeight = 16.sp,
            ),
        labelSmall =
            TextStyle(
                fontFamily = MonoFontFamily,
                fontWeight = FontWeight.Normal,
                fontSize = 10.sp,
                lineHeight = 14.sp,
            ),
    )

val TorrentShapes =
    Shapes(
        small = RoundedCornerShape(10.dp),
        medium = RoundedCornerShape(16.dp),
        large = RoundedCornerShape(22.dp),
    )

@Composable
fun TorrentTheme(
    themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    languageMode: AppLanguageMode = AppLanguageMode.SYSTEM,
    content: @Composable () -> Unit,
) {
  val isDark =
      when (themeMode) {
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
        AppThemeMode.LIGHT -> false
        AppThemeMode.DARK -> true
      }

  val baseContext = LocalContext.current
  val baseConfig = LocalConfiguration.current

  val targetLocale =
      remember(languageMode, baseConfig) {
        when (languageMode) {
          AppLanguageMode.ARABIC -> Locale("ar")
          AppLanguageMode.ENGLISH -> Locale("en")
          AppLanguageMode.SYSTEM -> baseConfig.locales[0] ?: Locale.getDefault()
        }
      }

  val localizedConfig =
      remember(baseConfig, languageMode, targetLocale) {
        if (languageMode == AppLanguageMode.SYSTEM) {
          baseConfig
        } else {
          Configuration(baseConfig).apply {
            setLocale(targetLocale)
            setLayoutDirection(targetLocale)
          }
        }
      }

  val localizedContext: Context =
      remember(baseContext, languageMode, localizedConfig) {
        if (languageMode == AppLanguageMode.SYSTEM) {
          baseContext
        } else {
          val configResources = baseContext.createConfigurationContext(localizedConfig).resources
          LocalizedContextWrapper(baseContext, configResources)
        }
      }

  val layoutDirection =
      if (targetLocale.language.equals("ar", ignoreCase = true)) {
        LayoutDirection.Rtl
      } else {
        LayoutDirection.Ltr
      }

  CompositionLocalProvider(
      LocalContext provides localizedContext,
      LocalConfiguration provides localizedConfig,
      LocalLayoutDirection provides layoutDirection,
  ) {
    MaterialTheme(
        colorScheme = if (isDark) DarkColorScheme else LightColorScheme,
        typography = TorrentTypography,
        shapes = TorrentShapes,
        content = content,
    )
  }
}

private class LocalizedContextWrapper(
    base: Context,
    private val localizedResources: Resources,
) : ContextWrapper(base) {
  override fun getResources(): Resources = localizedResources
}
