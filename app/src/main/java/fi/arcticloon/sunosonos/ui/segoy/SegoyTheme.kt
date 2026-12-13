package fi.arcticloon.sunosonos.ui.segoy

import android.provider.Settings as SystemSettings
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import fi.arcticloon.sunosonos.R
import segoy.tokens.SegoyColors
import segoy.tokens.SegoyFont
import segoy.tokens.SegoyTextStyle
import segoy.tokens.SegoyTokens

/** JetBrains Mono, bundled in the APK (never downloaded at runtime). */
val JetBrainsMono = FontFamily(
    Font(R.font.jetbrains_mono_regular, FontWeight.Normal),
    Font(R.font.jetbrains_mono_bold, FontWeight.Bold),
)

val LocalSegoy = staticCompositionLocalOf { SegoyTokens.Phosphor }
val LocalReduceMotion = staticCompositionLocalOf { false }

/** Segoy text style → Compose. Ligatures off, as the brand book asks. */
fun SegoyTextStyle.toCompose(): TextStyle = TextStyle(
    fontFamily = when (font) { SegoyFont.Mono, SegoyFont.Display -> JetBrainsMono },
    fontSize = fontSize,
    lineHeight = lineHeight,
    fontWeight = fontWeight,
    letterSpacing = letterSpacing,
    fontFeatureSettings = "liga 0, calt 0",
)

object Sg {
    val colors: SegoyColors @Composable get() = LocalSegoy.current
    val title @Composable get() = SegoyTokens.Type.textTitle.toCompose()
    val heading @Composable get() = SegoyTokens.Type.textHeading.toCompose()
    val body @Composable get() = SegoyTokens.Type.textBody.toCompose()
    val code @Composable get() = SegoyTokens.Type.textCode.toCompose()
    val small @Composable get() = SegoyTokens.Type.textSmall.toCompose()
    val label @Composable get() = SegoyTokens.Type.textLabel.toCompose()
    val space = SegoyTokens.Spacing
    val radius = SegoyTokens.Radius
    val touch = SegoyTokens.Size.touchAndroid
}

/** "system" follows the system (phosphor when dark, daylight when light); or pin a theme. */
@Composable
fun SegoyTheme(theme: String, content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val colors = when (theme) {
        "phosphor" -> SegoyTokens.Phosphor
        "daylight" -> SegoyTokens.Daylight
        else -> if (dark) SegoyTokens.Phosphor else SegoyTokens.Daylight
    }
    val context = LocalContext.current
    val reduceMotion = remember {
        SystemSettings.Global.getFloat(context.contentResolver, SystemSettings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    CompositionLocalProvider(
        LocalSegoy provides colors,
        LocalReduceMotion provides reduceMotion,
        LocalTextSelectionColors provides TextSelectionColors(colors.claude, colors.claudeTint),
        content = content,
    )
}
