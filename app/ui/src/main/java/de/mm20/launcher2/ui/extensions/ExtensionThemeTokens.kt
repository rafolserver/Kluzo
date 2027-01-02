package de.mm20.launcher2.ui.extensions

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import de.mm20.launcher2.extensions.ui.SemanticColorToken
import de.mm20.launcher2.extensions.ui.UiColorSpec

internal fun UiColorSpec.resolve(colorScheme: ColorScheme, alpha: Float = 1f): Color {
    val base = when (this) {
        is UiColorSpec.Semantic -> when (token) {
            SemanticColorToken.PRIMARY -> colorScheme.primary
            SemanticColorToken.ON_PRIMARY -> colorScheme.onPrimary
            SemanticColorToken.PRIMARY_CONTAINER -> colorScheme.primaryContainer
            SemanticColorToken.ON_PRIMARY_CONTAINER -> colorScheme.onPrimaryContainer
            SemanticColorToken.SECONDARY -> colorScheme.secondary
            SemanticColorToken.ON_SECONDARY -> colorScheme.onSecondary
            SemanticColorToken.SECONDARY_CONTAINER -> colorScheme.secondaryContainer
            SemanticColorToken.ON_SECONDARY_CONTAINER -> colorScheme.onSecondaryContainer
            SemanticColorToken.TERTIARY -> colorScheme.tertiary
            SemanticColorToken.ON_TERTIARY -> colorScheme.onTertiary
            SemanticColorToken.TERTIARY_CONTAINER -> colorScheme.tertiaryContainer
            SemanticColorToken.ON_TERTIARY_CONTAINER -> colorScheme.onTertiaryContainer
            SemanticColorToken.SURFACE -> colorScheme.surface
            SemanticColorToken.SURFACE_VARIANT -> colorScheme.surfaceVariant
            SemanticColorToken.ON_SURFACE -> colorScheme.onSurface
            SemanticColorToken.ON_SURFACE_VARIANT -> colorScheme.onSurfaceVariant
            SemanticColorToken.OUTLINE -> colorScheme.outline
            SemanticColorToken.OUTLINE_VARIANT -> colorScheme.outlineVariant
            SemanticColorToken.ERROR -> colorScheme.error
            SemanticColorToken.ON_ERROR -> colorScheme.onError
            SemanticColorToken.ERROR_CONTAINER -> colorScheme.errorContainer
            SemanticColorToken.ON_ERROR_CONTAINER -> colorScheme.onErrorContainer
            SemanticColorToken.TRANSPARENT -> Color.Transparent
        }

        is UiColorSpec.Hex -> Color(argb.toInt())
    }
    return if (alpha >= 1f) base else base.copy(alpha = (base.alpha * alpha).coerceIn(0f, 1f))
}
