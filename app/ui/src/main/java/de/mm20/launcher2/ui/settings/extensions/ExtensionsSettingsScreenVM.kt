package de.mm20.launcher2.ui.settings.extensions

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import de.mm20.launcher2.extensions.ExtensionManager
import de.mm20.launcher2.extensions.model.AuditMode
import de.mm20.launcher2.extensions.model.ExtensionAuditSession
import de.mm20.launcher2.extensions.model.ExtensionIntegrityException
import de.mm20.launcher2.extensions.model.InstalledExtensionRecord
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

sealed class ExtensionAuditUiState {
    data object Idle : ExtensionAuditUiState()
    data object Loading : ExtensionAuditUiState()
    data class Ready(val session: ExtensionAuditSession) : ExtensionAuditUiState()
    data class Error(val message: String) : ExtensionAuditUiState()
}

data class ExtensionFeedback(
    val mode: AuditMode? = null,
    val extensionName: String = "",
    val removed: Boolean = false,
    val customError: String? = null,
)

class ExtensionsSettingsScreenVM : ViewModel(), KoinComponent {
    private val extensionManager: ExtensionManager by inject()

    val extensions: StateFlow<List<InstalledExtensionRecord>> = extensionManager.extensions

    private val _auditState = MutableStateFlow<ExtensionAuditUiState>(ExtensionAuditUiState.Idle)
    val auditState: StateFlow<ExtensionAuditUiState> = _auditState.asStateFlow()

    private val _feedback = MutableStateFlow<ExtensionFeedback?>(null)
    val feedback: StateFlow<ExtensionFeedback?> = _feedback.asStateFlow()

    fun importKpack(uri: Uri) {
        viewModelScope.launch {
            _auditState.value = ExtensionAuditUiState.Loading
            try {
                val session = extensionManager.inspectFromUri(uri)
                _auditState.value = ExtensionAuditUiState.Ready(session)
            } catch (e: Exception) {
                _auditState.value = ExtensionAuditUiState.Error(
                    e.message ?: e::class.simpleName ?: "Unknown error"
                )
            }
        }
    }

    fun startReapproval(extensionId: String) {
        viewModelScope.launch {
            _auditState.value = ExtensionAuditUiState.Loading
            try {
                val session = extensionManager.prepareReapprovalAudit(extensionId)
                _auditState.value = ExtensionAuditUiState.Ready(session)
            } catch (e: Exception) {
                _auditState.value = ExtensionAuditUiState.Error(
                    e.message ?: e::class.simpleName ?: "Unknown error"
                )
            }
        }
    }

    fun confirmAudit() {
        val current = _auditState.value as? ExtensionAuditUiState.Ready ?: return
        viewModelScope.launch {
            _auditState.value = ExtensionAuditUiState.Loading
            try {
                val record = extensionManager.confirmAudit(current.session)
                _auditState.value = ExtensionAuditUiState.Idle
                _feedback.value = ExtensionFeedback(
                    mode = current.session.report.mode,
                    extensionName = record.manifest.name,
                )
            } catch (e: Exception) {
                _auditState.value = ExtensionAuditUiState.Error(
                    e.message ?: e::class.simpleName ?: "Unknown error"
                )
            }
        }
    }

    fun dismissAudit() {
        _auditState.value = ExtensionAuditUiState.Idle
    }

    fun setEnabled(extensionId: String, enabled: Boolean) {
        viewModelScope.launch {
            try {
                extensionManager.setEnabled(extensionId, enabled)
            } catch (e: ExtensionIntegrityException) {
                _feedback.value = ExtensionFeedback(
                    customError = e.message,
                )
            } catch (e: Exception) {
                _feedback.value = ExtensionFeedback(
                    customError = e.message ?: "Failed to update extension",
                )
            }
        }
    }

    fun removeExtension(record: InstalledExtensionRecord) {
        viewModelScope.launch {
            try {
                extensionManager.remove(record.id)
                _feedback.value = ExtensionFeedback(
                    extensionName = record.manifest.name,
                    removed = true,
                )
            } catch (e: Exception) {
                _feedback.value = ExtensionFeedback(
                    customError = e.message ?: "Failed to remove extension",
                )
            }
        }
    }

    fun clearFeedback() {
        _feedback.value = null
    }
}
