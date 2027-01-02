package de.mm20.launcher2.ui.extensions

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.decode.SvgDecoder
import coil.request.ImageRequest
import de.mm20.launcher2.extensions.ExtensionConstants
import de.mm20.launcher2.extensions.R as ExtensionsR
import de.mm20.launcher2.extensions.storage.ExtensionRegistry
import de.mm20.launcher2.extensions.ui.UiTreeValidator
import de.mm20.launcher2.ui.R
import org.koin.compose.koinInject
import java.io.File

@Composable
internal fun ExtensionIcon(
    extensionId: String,
    iconRef: String,
    size: Dp = 24.dp,
    tint: Color = LocalContentColor.current,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
) {
    if (iconRef.startsWith(UiTreeValidator.ASSET_PREFIX)) {
        val context = LocalContext.current
        val registry = koinInject<ExtensionRegistry>()
        val svgFile = remember(extensionId, iconRef) {
            resolveAssetSvgFile(registry, extensionId, iconRef)
        }
        if (svgFile != null) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(svgFile)
                    .decoderFactory(SvgDecoder.Factory())
                    .crossfade(false)
                    .build(),
                contentDescription = contentDescription,
                contentScale = ContentScale.Fit,
                colorFilter = if (tint != Color.Unspecified) ColorFilter.tint(tint) else null,
                modifier = modifier.size(size),
            )
            return
        }
    }

    val drawableRes = remember(iconRef) { resolveMaterialIconRes(iconRef) }
    Icon(
        painter = painterResource(drawableRes),
        contentDescription = contentDescription,
        tint = if (tint != Color.Unspecified) tint else MaterialTheme.colorScheme.onSurface,
        modifier = modifier.size(size),
    )
}

internal fun resolveAssetSvgFile(
    registry: ExtensionRegistry,
    extensionId: String,
    iconRef: String,
): File? {
    if (!UiTreeValidator.isValidIconReference(iconRef)) return null
    if (!iconRef.startsWith(UiTreeValidator.ASSET_PREFIX)) return null
    val fileName = iconRef.removePrefix(UiTreeValidator.ASSET_PREFIX)
    return try {
        val pkgDir = registry.packageDir(extensionId).canonicalFile
        val assetsDir = File(pkgDir, ExtensionConstants.ASSETS_DIR_PREFIX.trimEnd('/')).canonicalFile
        val candidate = File(assetsDir, fileName).canonicalFile
        if (!candidate.toPath().startsWith(assetsDir.toPath())) return null
        if (!candidate.isFile || candidate.length() > ExtensionConstants.MAX_SVG_ASSET_BYTES) return null
        candidate
    } catch (_: Throwable) {
        null
    }
}

internal fun resolveMaterialIconRes(name: String): Int = when (name) {
    "water_drop" -> ExtensionsR.drawable.ic_ext_water_drop_24px
    "undo" -> ExtensionsR.drawable.ic_ext_undo_24px
    "send" -> ExtensionsR.drawable.ic_ext_send_24px
    "remove", "minus" -> ExtensionsR.drawable.ic_ext_remove_24px
    "refresh" -> ExtensionsR.drawable.ic_ext_refresh_24px

    "add", "plus" -> R.drawable.add_24px
    "alarm" -> R.drawable.alarm_24px
    "bolt" -> R.drawable.bolt_24px
    "calendar", "today" -> R.drawable.today_24px
    "call", "phone" -> R.drawable.call_24px
    "check" -> R.drawable.check_24px
    "check_circle" -> R.drawable.check_circle_24px
    "close" -> R.drawable.close_24px
    "code" -> R.drawable.code_24px
    "delete" -> R.drawable.delete_24px
    "edit" -> R.drawable.edit_24px
    "error" -> R.drawable.error_24px
    "event" -> R.drawable.event_24px
    "extension" -> R.drawable.extension_24px
    "favorite" -> R.drawable.favorite_24px
    "flag" -> R.drawable.flag_24px
    "home" -> R.drawable.home_24px
    "info" -> R.drawable.info_24px
    "link" -> R.drawable.link_24px
    "location", "location_on" -> R.drawable.location_on_24px
    "lock" -> R.drawable.lock_24px
    "mail", "email" -> R.drawable.mail_24px
    "music", "music_note" -> R.drawable.music_note_24px
    "notes", "sticky_note" -> R.drawable.sticky_note_2_24px
    "notifications" -> R.drawable.notifications_24px
    "open_in_new" -> R.drawable.open_in_new_24px
    "pause" -> R.drawable.pause_24px
    "person" -> R.drawable.person_24px
    "play", "play_arrow" -> R.drawable.play_arrow_24px
    "power" -> R.drawable.power_settings_new_24px
    "restart" -> R.drawable.restart_alt_24px
    "save" -> R.drawable.save_24px
    "schedule" -> R.drawable.schedule_24px
    "search" -> R.drawable.search_24px
    "settings" -> R.drawable.settings_24px
    "share" -> R.drawable.share_24px
    "show_chart" -> R.drawable.show_chart_24px
    "sms", "message" -> R.drawable.sms_24px
    "star" -> R.drawable.star_24px
    "task_alt" -> R.drawable.task_alt_24px
    "terminal" -> R.drawable.terminal_24px
    "timer" -> R.drawable.timer_24px
    "tune" -> R.drawable.tune_24px
    "warning" -> R.drawable.warning_24px
    "widgets" -> R.drawable.widgets_24px
    else -> R.drawable.extension_24px
}
