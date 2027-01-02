package de.mm20.launcher2.ui.launcher.search.extensions

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.mm20.launcher2.extensions.R as ExtensionsR
import de.mm20.launcher2.services.extensions.commands.ExtensionCommandResult
import de.mm20.launcher2.ui.extensions.ExtensionIcon
import de.mm20.launcher2.ui.launcher.search.common.list.ListItemSurface

fun LazyListScope.ExtensionCommandResults(
    commands: List<ExtensionCommandResult>,
    highlightedItem: ExtensionCommandResult?,
    reverse: Boolean,
    onCommandClick: (ExtensionCommandResult) -> Unit,
) {
    if (commands.isEmpty()) return
    items(
        count = commands.size,
        key = { index ->
            val cmd = commands[index]
            "ext-cmd-${cmd.extensionId}-${cmd.commandId}-${cmd.id}"
        },
        contentType = { "ext-cmd" },
    ) { index ->
        val cmd = commands[index]
        val isHighlighted = highlightedItem != null &&
            highlightedItem.extensionId == cmd.extensionId &&
            highlightedItem.commandId == cmd.commandId &&
            highlightedItem.id == cmd.id
        ListItemSurface(
            isFirst = index == 0,
            isLast = index == commands.lastIndex,
            reverse = reverse,
            isExpanded = isHighlighted,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onCommandClick(cmd) }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(
                            if (isHighlighted) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.secondaryContainer
                            }
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    ExtensionIcon(
                        extensionId = cmd.extensionId,
                        iconRef = cmd.icon ?: "extension",
                        size = 22.dp,
                        tint = if (isHighlighted) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        },
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = cmd.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!cmd.subtitle.isNullOrBlank()) {
                        Text(
                            text = cmd.subtitle!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = cmd.extensionName.ifBlank {
                            stringResource(ExtensionsR.string.extensions_search_command_label)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
