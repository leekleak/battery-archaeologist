/*
 * Adapted from Traffic Light's ui/theme/Fonts.kt
 * (https://github.com/leekleak/traffic-light), GPL-3.0, same author.
 * The bundled `res/font/google_sans_flex.ttf` comes from the same source; see
 * THIRD_PARTY_NOTICES.md.
 */

package com.leekleak.batteryarcheologist.ui.theme

import androidx.annotation.FloatRange
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import com.leekleak.batteryarcheologist.R

/**
 * Google Sans Flex, the display face used by Traffic Light.
 *
 * The bundled file is the variable font, so every call selects an instance of
 * the same resource instead of shipping one file per weight. Only the `wght`
 * axis is left in the file: `wdth`, `GRAD`, `ROND` and `slnt` are pinned at
 * their defaults, and `wght` is capped to the 400–700 range the UI uses. That
 * takes the resource from 1.4 MB to 240 KB. Re-pin the pristine font before
 * adding an axis or a lighter weight back; see THIRD_PARTY_NOTICES.md.
 *
 * Callers should wrap this in `remember` when they use it during composition.
 */
fun googleSans(
    @FloatRange(400.0, 700.0) weight: Float = 400f,
): FontFamily {
    return FontFamily(
        Font(
            R.font.google_sans_flex,
            variationSettings = FontVariation.Settings(
                FontVariation.Setting("wght", weight),
            ),
        ),
    )
}
