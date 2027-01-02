package de.mm20.launcher2.widgets

import android.content.Context
import de.mm20.launcher2.database.entities.PartialWidgetEntity
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

@Serializable
data class DynamicExtensionWidgetConfig(
    val extensionId: String,
    val label: String,
    val heightDp: Int = 168,
)

data class DynamicExtensionWidget(
    override val id: UUID,
    val config: DynamicExtensionWidgetConfig,
) : Widget() {

    override fun toDatabaseEntity(): PartialWidgetEntity {
        return PartialWidgetEntity(
            id = id,
            type = Type,
            config = Json.encodeToString(config),
        )
    }

    override fun getLabel(context: Context): String = config.label

    companion object {
        const val Type = "extension"
    }
}
