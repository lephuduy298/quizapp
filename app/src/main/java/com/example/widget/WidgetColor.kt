package com.example.widget

import android.content.res.Configuration
import androidx.annotation.ColorRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.glance.LocalContext
import androidx.glance.color.ColorProvider

/** Resolve both resource variants using Glance's public day/night color API. */
@Composable
internal fun widgetColor(@ColorRes resource: Int): androidx.glance.unit.ColorProvider {
    val context = LocalContext.current
    return remember(context, resource) {
        fun resolve(mode: Int): Color {
            val config = Configuration(context.resources.configuration)
            config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mode
            return Color(context.createConfigurationContext(config).getColor(resource))
        }
        ColorProvider(day = resolve(Configuration.UI_MODE_NIGHT_NO), night = resolve(Configuration.UI_MODE_NIGHT_YES))
    }
}
