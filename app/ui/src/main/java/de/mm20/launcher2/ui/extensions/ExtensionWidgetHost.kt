package de.mm20.launcher2.ui.extensions

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import de.mm20.launcher2.extensions.R as ExtensionsR
import de.mm20.launcher2.extensions.storage.ExtensionRegistry
import de.mm20.launcher2.services.extensions.ExtensionRuntimeCoordinator
import de.mm20.launcher2.services.extensions.WidgetRenderOutcome
import de.mm20.launcher2.ui.R
import de.mm20.launcher2.ui.settings.SettingsActivity
import de.mm20.launcher2.widgets.DynamicExtensionWidget
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

@Composable
fun ExtensionWidgetHost(
    widget: DynamicExtensionWidget,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val coordinator = koinInject<ExtensionRuntimeCoordinator>()
    val registry = koinInject<ExtensionRegistry>()

    val extensions by registry.extensions.collectAsState()
    val record = remember(extensions, widget.config.extensionId) {
        extensions.firstOrNull { it.id == widget.config.extensionId }
    }
    val refreshOnResume = record?.manifest?.widget?.refreshOnResume ?: true

    val updateTick by remember(widget.config.extensionId) {
        coordinator.observeUpdates(widget.config.extensionId)
    }.collectAsState(initial = 0L)

    var resumeTick by remember { mutableIntStateOf(0) }
    var manualRetryTick by remember { mutableIntStateOf(0) }
    var renderOutcome by remember(widget.config.extensionId) {
        mutableStateOf<WidgetRenderOutcome?>(null)
    }

    DisposableEffect(lifecycleOwner, refreshOnResume) {
        if (!refreshOnResume) {
            return@DisposableEffect onDispose {}
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumeTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(widget.config.extensionId, updateTick, resumeTick, manualRetryTick) {
        renderOutcome = coordinator.renderWidget(widget.config.extensionId)
    }

    when (val outcome = renderOutcome) {
        null -> {
            Box(
                modifier = modifier
                    .fillMaxWidth()
                    .heightIn(min = 84.dp)
                    .padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 2.dp,
                )
            }
        }

        is WidgetRenderOutcome.Success -> {
            ExtensionDslRenderer(
                extensionId = widget.config.extensionId,
                node = outcome.root,
                onAction = { action ->
                    scope.launch {
                        coordinator.dispatchWidgetEvent(widget.config.extensionId, action)
                    }
                },
                modifier = modifier.fillMaxWidth(),
            )
        }

        else -> {
            val detail = when (outcome) {
                is WidgetRenderOutcome.Missing ->
                    stringResource(ExtensionsR.string.extensions_widget_error_missing)
                is WidgetRenderOutcome.Disabled ->
                    stringResource(ExtensionsR.string.extensions_widget_error_disabled)
                is WidgetRenderOutcome.NeedsReapproval ->
                    stringResource(ExtensionsR.string.extensions_widget_error_integrity)
                is WidgetRenderOutcome.Timeout ->
                    stringResource(ExtensionsR.string.extensions_widget_error_timeout)
                is WidgetRenderOutcome.OutOfMemory ->
                    stringResource(ExtensionsR.string.extensions_widget_error_oom)
                is WidgetRenderOutcome.SecurityDenied ->
                    stringResource(ExtensionsR.string.extensions_widget_error_security, outcome.message)
                is WidgetRenderOutcome.InvalidUi ->
                    stringResource(ExtensionsR.string.extensions_widget_error_invalid_ui, outcome.message)
                is WidgetRenderOutcome.ScriptError ->
                    stringResource(ExtensionsR.string.extensions_widget_error_script, outcome.message)
                is WidgetRenderOutcome.Success -> ""
            }
            Column(
                modifier = modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.warning_24px),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                    )
                    Text(
                        text = stringResource(ExtensionsR.string.extensions_widget_error_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { manualRetryTick++ }) {
                        Text(stringResource(ExtensionsR.string.extensions_widget_retry))
                    }
                    TextButton(
                        onClick = {
                            context.startActivity(
                                Intent(context, SettingsActivity::class.java).apply {
                                    putExtra(
                                        SettingsActivity.EXTRA_ROUTE,
                                        SettingsActivity.ROUTE_EXTENSIONS,
                                    )
                                }
                            )
                        }
                    ) {
                        Text(stringResource(ExtensionsR.string.extensions_widget_open_settings))
                    }
                }
            }
        }
    }
}
