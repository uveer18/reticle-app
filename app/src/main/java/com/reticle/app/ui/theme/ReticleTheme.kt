package com.reticle.app.ui.theme

import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.reticle.app.R
import com.reticle.app.model.AccentMode
import com.reticle.app.model.AppearancePreferences
import com.reticle.app.model.ThemeMode

val ReticleRed = Color(0xFFED2024)
val ReticleLightBg = Color(0xFFFFFFFF)
val ReticleLightInk = Color(0xFF101010)
val ReticleDarkBg = Color(0xFF080808)
val ReticleDarkInk = Color(0xFFFAFAFA)

@Immutable
data class ReticleColorPalette(
    val isDark: Boolean,
    val background: Color,
    val ink: Color,
    val secondaryInk: Color,
    val mutedInk: Color,
    val hairline: Color,
    val surfaceRow: Color,
    val glassFill: Color,
    val glassBorder: Color,
    val glassScrim: Color,
    val dialRing: Color,
    val dialDot: Color,
    val dialMajorTick: Color,
    val dialMinorTick: Color,
    val dialHandTip: Color,
    val accent: Color,
    val onAccent: Color,
    val switchOffTrack: Color,
    val switchThumb: Color,
    val focusOutline: Color,
)

fun buildReticlePalette(
    isDark: Boolean,
    accent: Color,
): ReticleColorPalette {
    val bg = if (isDark) ReticleDarkBg else ReticleLightBg
    val ink = if (isDark) ReticleDarkInk else ReticleLightInk
    val onAccent = if (accent.luminance() > 0.56f) ReticleLightInk else Color.White

    return ReticleColorPalette(
        isDark = isDark,
        background = bg,
        ink = ink,
        secondaryInk = ink.copy(alpha = if (isDark) 0.60f else 145f / 255),
        mutedInk = ink.copy(alpha = 0.36f),
        hairline = ink.copy(alpha = if (isDark) 0.12f else 0.09f),
        surfaceRow = ink.copy(alpha = if (isDark) 0.07f else 0.045f),
        glassFill = if (isDark) Color(0xE8101010) else Color(0xEBFFFFFF),
        glassBorder = ink.copy(alpha = if (isDark) 0.11f else 0.08f),
        glassScrim = if (isDark) Color(0x52000000) else Color(0x18FFFFFF),
        dialRing = ink.copy(alpha = if (isDark) 19f / 255 else 14f / 255),
        dialDot = ink.copy(alpha = 41f / 255),
        dialMajorTick = ink.copy(alpha = .65f),
        dialMinorTick = ink.copy(alpha = .23f),
        dialHandTip = ink,
        accent = accent,
        onAccent = onAccent,
        switchOffTrack = ink.copy(alpha = if (isDark) 0.24f else 0.22f),
        switchThumb = Color.White,
        focusOutline = ink.copy(alpha = if (isDark) 0.26f else 0.18f),
    )
}

val LocalReticleColors = staticCompositionLocalOf {
    buildReticlePalette(isDark = false, accent = ReticleRed)
}

val LocalMotionEnabled = staticCompositionLocalOf { true }
val LocalHapticsEnabled = staticCompositionLocalOf { true }

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
val ReticleFontFamily = FontFamily(
    listOf(400, 430, 500, 550, 600, 700).map { weight ->
        Font(R.font.inter_variable, weight = FontWeight(weight),
            variationSettings = FontVariation.Settings(FontVariation.weight(weight)))
    },
)

private val ReticleTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = ReticleFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 60.sp,
        lineHeight = 64.sp,
        letterSpacing = (-1.5).sp,
        fontFeatureSettings = "tnum",
    ),
    headlineLarge = TextStyle(
        fontFamily = ReticleFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 31.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.6).sp,
    ),
    titleLarge = TextStyle(
        fontFamily = ReticleFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 24.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.3).sp,
        fontFeatureSettings = "tnum",
    ),
    titleMedium = TextStyle(
        fontFamily = ReticleFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 17.sp,
        lineHeight = 22.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = ReticleFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = ReticleFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = ReticleFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.2.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = ReticleFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 1.6.sp,
    ),
)

fun isSystemReducedMotion(context: Context): Boolean {
    return try {
        val scale = Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        )
        scale == 0f
    } catch (_: Throwable) {
        false
    }
}

private object NoIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = object : Modifier.Node() {}
    override fun hashCode(): Int = -1
    override fun equals(other: Any?): Boolean = other === this
}

@Composable
fun ReticleTheme(
    preferences: AppearancePreferences = AppearancePreferences(),
    forceReducedMotion: Boolean? = null,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val isDark = when (preferences.themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val accent = when (preferences.accentMode) {
        AccentMode.DEFAULT -> ReticleRed
        AccentMode.MATERIAL_YOU -> {
            val scheme = if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            scheme.primary
        }

        AccentMode.CUSTOM -> Color(preferences.customAccentArgb or (0xFF shl 24))
    }

    val palette = remember(isDark, accent) {
        buildReticlePalette(isDark = isDark, accent = accent)
    }

    val systemReduced = remember(context) { isSystemReducedMotion(context) }
    val motionEnabled = if (forceReducedMotion != null) {
        !forceReducedMotion && preferences.motionEnabled
    } else {
        preferences.motionEnabled && !systemReduced
    }

    val materialScheme = if (isDark) {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            background = palette.background,
            onBackground = palette.ink,
            surface = palette.background,
            onSurface = palette.ink,
            surfaceVariant = palette.surfaceRow,
            onSurfaceVariant = palette.secondaryInk,
            outline = palette.hairline,
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            background = palette.background,
            onBackground = palette.ink,
            surface = palette.background,
            onSurface = palette.ink,
            surfaceVariant = palette.surfaceRow,
            onSurfaceVariant = palette.secondaryInk,
            outline = palette.hairline,
        )
    }

    CompositionLocalProvider(
        LocalReticleColors provides palette,
        LocalMotionEnabled provides motionEnabled,
        LocalHapticsEnabled provides preferences.hapticsEnabled,
    ) {
        MaterialTheme(
            colorScheme = materialScheme,
            typography = ReticleTypography,
        ) {
            // Place inside MaterialTheme so Material 3's default ripple does not override it.
            CompositionLocalProvider(LocalIndication provides NoIndication, content = content)
        }
    }
}
