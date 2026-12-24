package ai.nolee.notetaker.ui

import android.content.Context
import android.provider.Settings
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import ai.nolee.notetaker.R

val NoleeFriendlyFamily = FontFamily.SansSerif
val NoleeMonoFamily = FontFamily(
    Font(R.font.spline_sans_mono_variable, FontWeight.Normal),
    Font(R.font.spline_sans_mono_variable, FontWeight.Medium),
    Font(R.font.spline_sans_mono_variable, FontWeight.SemiBold),
)
private val designerToyFamily = FontFamily(
    Font(R.font.quicksand, FontWeight.Normal),
    Font(R.font.quicksand, FontWeight.Medium),
    Font(R.font.quicksand, FontWeight.SemiBold),
    Font(R.font.quicksand, FontWeight.Bold),
)

object CompanionFontStore {
    const val SETTINGS_KEY = "nolee_companion_font_theme"
    fun read(context: Context): String = runCatching {
        Settings.Global.getString(context.contentResolver, SETTINGS_KEY)
    }.getOrNull().takeUnless { it !in setOf("regular", "tactical", "designer_toy", "editorial") } ?: "regular"
}

private fun family(id: String) = when (id) {
    "tactical" -> NoleeMonoFamily
    "designer_toy" -> designerToyFamily
    "editorial" -> FontFamily.Serif
    else -> FontFamily.SansSerif
}

private fun TextStyle.themed(id: String): TextStyle = copy(
    fontFamily = family(id),
    fontSize = fontSize * when (id) {
        "tactical" -> 0.88f
        "designer_toy" -> 0.92f
        "editorial" -> 0.91f
        else -> 0.94f
    },
    lineHeight = lineHeight * if (id == "designer_toy") 0.96f else 0.92f,
    letterSpacing = if (id == "tactical") 0.045.em else letterSpacing,
)

private val base = Typography()
fun noleeTypography(id: String) = Typography(
    displayLarge=base.displayLarge.themed(id),displayMedium=base.displayMedium.themed(id),displaySmall=base.displaySmall.themed(id),
    headlineLarge=base.headlineLarge.themed(id),headlineMedium=base.headlineMedium.themed(id),headlineSmall=base.headlineSmall.themed(id),
    titleLarge=base.titleLarge.themed(id),titleMedium=base.titleMedium.themed(id),titleSmall=base.titleSmall.themed(id),
    bodyLarge=base.bodyLarge.themed(id),bodyMedium=base.bodyMedium.themed(id),bodySmall=base.bodySmall.themed(id),
    labelLarge=base.labelLarge.themed(id),labelMedium=base.labelMedium.themed(id),labelSmall=base.labelSmall.themed(id),
)
