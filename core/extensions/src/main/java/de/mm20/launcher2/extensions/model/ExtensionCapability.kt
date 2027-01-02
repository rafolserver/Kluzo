package de.mm20.launcher2.extensions.model

import de.mm20.launcher2.services.shizuku.ShizukuPackageAction
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class CapabilityRiskLevel {
    LOW,
    MEDIUM,
    HIGH,
    CRITICAL,
}

@Serializable
sealed class ExtensionCapability {
    abstract val type: String
    abstract val reason: String
    abstract val riskLevel: CapabilityRiskLevel

    abstract fun scopeLines(): List<String>

    abstract fun scopeKey(): String

    @Serializable
    @SerialName("storage:self")
    data class StorageSelf(
        override val reason: String,
    ) : ExtensionCapability() {
        override val type: String get() = TYPE
        override val riskLevel: CapabilityRiskLevel get() = CapabilityRiskLevel.LOW
        override fun scopeLines(): List<String> = emptyList()
        override fun scopeKey(): String = ""

        companion object {
            const val TYPE = "storage:self"
        }
    }

    @Serializable
    @SerialName("notifications:local")
    data class NotificationsLocal(
        override val reason: String,
    ) : ExtensionCapability() {
        override val type: String get() = TYPE
        override val riskLevel: CapabilityRiskLevel get() = CapabilityRiskLevel.LOW
        override fun scopeLines(): List<String> = emptyList()
        override fun scopeKey(): String = ""

        companion object {
            const val TYPE = "notifications:local"
        }
    }

    @Serializable
    @SerialName("contacts:read")
    data class ContactsRead(
        override val reason: String,
    ) : ExtensionCapability() {
        override val type: String get() = TYPE
        override val riskLevel: CapabilityRiskLevel get() = CapabilityRiskLevel.MEDIUM
        override fun scopeLines(): List<String> = emptyList()
        override fun scopeKey(): String = ""

        companion object {
            const val TYPE = "contacts:read"
        }
    }

    @Serializable
    @SerialName("calendar:read")
    data class CalendarRead(
        override val reason: String,
    ) : ExtensionCapability() {
        override val type: String get() = TYPE
        override val riskLevel: CapabilityRiskLevel get() = CapabilityRiskLevel.MEDIUM
        override fun scopeLines(): List<String> = emptyList()
        override fun scopeKey(): String = ""

        companion object {
            const val TYPE = "calendar:read"
        }
    }

    @Serializable
    @SerialName("intent:open")
    data class IntentOpen(
        val packages: List<String>,
        val schemes: List<String>,
        override val reason: String,
    ) : ExtensionCapability() {
        override val type: String get() = TYPE
        override val riskLevel: CapabilityRiskLevel get() = CapabilityRiskLevel.MEDIUM
        override fun scopeLines(): List<String> = listOf(
            "packages: ${packages.joinToString(", ")}",
            "schemes: ${schemes.joinToString(", ")}",
        )
        override fun scopeKey(): String =
            "packages=${packages.sorted().joinToString(",")}|schemes=${schemes.sorted().joinToString(",")}"

        companion object {
            const val TYPE = "intent:open"
        }
    }

    @Serializable
    @SerialName("termux:run")
    data class TermuxRun(
        val scripts: List<String>,
        val allowBackground: Boolean = false,
        override val reason: String,
    ) : ExtensionCapability() {
        override val type: String get() = TYPE
        override val riskLevel: CapabilityRiskLevel get() = CapabilityRiskLevel.HIGH
        override fun scopeLines(): List<String> = listOf(
            "scripts: ${scripts.joinToString(", ")}",
            "allowBackground: $allowBackground",
        )
        override fun scopeKey(): String =
            "scripts=${scripts.sorted().joinToString(",")}|allowBackground=$allowBackground"

        companion object {
            const val TYPE = "termux:run"
        }
    }

    @Serializable
    @SerialName("shizuku:activity")
    data class ShizukuActivity(
        val components: List<String>,
        override val reason: String,
    ) : ExtensionCapability() {
        override val type: String get() = TYPE
        override val riskLevel: CapabilityRiskLevel get() = CapabilityRiskLevel.CRITICAL
        override fun scopeLines(): List<String> = listOf(
            "components: ${components.joinToString(", ")}",
        )
        override fun scopeKey(): String =
            "components=${components.sorted().joinToString(",")}"

        companion object {
            const val TYPE = "shizuku:activity"
        }
    }

    @Serializable
    @SerialName("shizuku:package_control")
    data class ShizukuPackageControl(
        val actions: List<ShizukuPackageAction>,
        val packages: List<String>,
        override val reason: String,
    ) : ExtensionCapability() {
        override val type: String get() = TYPE
        override val riskLevel: CapabilityRiskLevel get() = CapabilityRiskLevel.CRITICAL
        override fun scopeLines(): List<String> = listOf(
            "actions: ${actions.joinToString(", ") { it.name.lowercase() }}",
            "packages: ${packages.joinToString(", ")}",
        )
        override fun scopeKey(): String =
            "actions=${actions.map { it.name }.sorted().joinToString(",")}|packages=${packages.sorted().joinToString(",")}"

        companion object {
            const val TYPE = "shizuku:package_control"
        }
    }

    @Serializable
    @SerialName("app_provider:read")
    data class AppProviderRead(
        val authorities: List<String>,
        override val reason: String,
    ) : ExtensionCapability() {
        override val type: String get() = TYPE
        override val riskLevel: CapabilityRiskLevel get() = CapabilityRiskLevel.HIGH
        override fun scopeLines(): List<String> = listOf(
            "authorities: ${authorities.joinToString(", ")}",
            "SIGNATURE_MATCH required",
        )
        override fun scopeKey(): String =
            "authorities=${authorities.sorted().joinToString(",")}"

        companion object {
            const val TYPE = "app_provider:read"
        }
    }

    @Serializable
    @SerialName("app_provider:action")
    data class AppProviderAction(
        val authorities: List<String>,
        override val reason: String,
    ) : ExtensionCapability() {
        override val type: String get() = TYPE
        override val riskLevel: CapabilityRiskLevel get() = CapabilityRiskLevel.HIGH
        override fun scopeLines(): List<String> = listOf(
            "authorities: ${authorities.joinToString(", ")}",
            "SIGNATURE_MATCH required",
        )
        override fun scopeKey(): String =
            "authorities=${authorities.sorted().joinToString(",")}"

        companion object {
            const val TYPE = "app_provider:action"
        }
    }
}
