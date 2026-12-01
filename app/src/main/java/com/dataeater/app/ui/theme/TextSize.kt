package com.dataeater.app.ui.theme

import android.content.Context
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/** App text choices; the former Largest preference migrates to Large. */
enum class TextSize(val scale: Float, val label: String) {
    SMALL(0.85f, "Small"),
    DEFAULT(1.0f, "Default"),
    LARGE(1.3f, "Large");

    /** The scale for the next size up, or this one if already the largest. */
    val larger: TextSize
        get() = entries.getOrElse(ordinal + 1) { this }

    /** The scale for the next size down, or this one if already the smallest. */
    val smaller: TextSize
        get() = entries.getOrElse(ordinal - 1) { this }

    companion object {
        /** The stored value, or [DEFAULT] if nothing was ever chosen. */
        fun fromName(name: String?): TextSize =
            if (name == "LARGEST") LARGE else entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

/**
 * Remembers the chosen text size across restarts.
 *
 * SharedPreferences in the app's private folder, holding one enum name. It has
 * to outlive the process: somebody who set the text large for a job site does
 * not want to set it again tomorrow.
 */
class TextSizeStore(context: Context) {

    private val preferences =
        context.getSharedPreferences("dataeater-text-size", Context.MODE_PRIVATE)

    fun read(): TextSize = TextSize.fromName(preferences.getString(KEY, null))

    fun write(size: TextSize) {
        preferences.edit().putString(KEY, size.name).apply()
    }

    private companion object {
        const val KEY = "text_size"
    }
}

/**
 * Every style of the default typography, with its text scaled.
 *
 * WHY NOT JUST `bodyLarge.copy(fontSize = ...)`
 * ---------------------------------------------
 * Because that would scale one style and leave the rest. The captions that
 * matter here — the citation under an answer, the warning about an unchecked
 * answer, the status line beside the composer — are all `labelSmall` and
 * `labelMedium`. Scaling only the body would make the important text smaller
 * relative to everything else, which is the opposite of the point.
 *
 * WHY LINE HEIGHT IS SCALED TOO
 * -----------------------------
 * A larger font in the same line height clips descenders and touches ascenders
 * to the line above. Material's ratios are good, so the ratio is kept and only
 * the multiplier applied.
 *
 * WHY IT IS A PURE FUNCTION
 * -------------------------
 * So the scaling can be tested on a computer with no phone and no Android
 * runtime. A font-size setting that silently stops scaling four of the twelve
 * styles would be very hard to see and very easy to do.
 */
fun scaledTypography(scale: Float, base: Typography = Typography()): Typography =
    Typography(
        displayLarge = base.displayLarge.scaled(scale),
        displayMedium = base.displayMedium.scaled(scale),
        displaySmall = base.displaySmall.scaled(scale),

        headlineLarge = base.headlineLarge.scaled(scale),
        headlineMedium = base.headlineMedium.scaled(scale),
        headlineSmall = base.headlineSmall.scaled(scale),

        titleLarge = base.titleLarge.scaled(scale),
        titleMedium = base.titleMedium.scaled(scale),
        titleSmall = base.titleSmall.scaled(scale),

        bodyLarge = base.bodyLarge.scaled(scale),
        bodyMedium = base.bodyMedium.scaled(scale),
        bodySmall = base.bodySmall.scaled(scale),

        labelLarge = base.labelLarge.scaled(scale),
        labelMedium = base.labelMedium.scaled(scale),
        labelSmall = base.labelSmall.scaled(scale),
    )

/** One style, with its size and line height multiplied. Letter spacing is left alone. */
private fun TextStyle.scaled(scale: Float): TextStyle =
    copy(
        fontSize = (fontSize.value * scale).sp,
        lineHeight = (lineHeight.value * scale).sp,
    )

/**
 * Multiplies a unit, used only by the tests to state the expectation.
 *
 * A tiny helper rather than an inline calculation in each test, so the rounding
 * behaviour is stated once.
 */
internal fun scaledUnit(unit: TextUnit, scale: Float): Float = unit.value * scale
