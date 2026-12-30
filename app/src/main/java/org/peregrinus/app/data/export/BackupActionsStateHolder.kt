package org.peregrinus.app.data.export

/**
 * Holds the exact already-read backup JSON pending explicit user overwrite confirmation,
 * ensuring confirmation never reopens a different URI or loses the validated payload.
 */
data class PendingBackupImport(
    val rawJson: String,
    val hasPlan: Boolean,
    val eventCount: Int,
    val activeEventCount: Int,
    val revertedEventCount: Int,
    val rangeCount: Int,
    val hasProgressOrHistory: Boolean,
    val message: String,
)

data class BackupUiState(
    val isBusy: Boolean = false,
    val busyLabel: String? = null,
    val pendingImport: PendingBackupImport? = null,
    val feedbackMessage: String? = null,
    val isError: Boolean = false,
)

/**
 * Pure Kotlin state holder coordinating SAF export/import feedback, double-submit protection,
 * cancellation safety, and exact-payload overwrite confirmation.
 */
class BackupActionsStateHolder(
    initialState: BackupUiState = BackupUiState(),
) {
    var state: BackupUiState = initialState
        private set

    fun defaultBackupFileName(): String = "peregrinus-backup.json"

    fun beginExport(): Boolean {
        if (state.isBusy) return false
        state = state.copy(
            isBusy = true,
            busyLabel = "Exportando backup…",
            pendingImport = null,
            feedbackMessage = null,
            isError = false,
        )
        return true
    }

    fun onExportSucceeded(message: String = "Backup exportado com sucesso.") {
        state = BackupUiState(
            isBusy = false,
            feedbackMessage = message,
            isError = false,
        )
    }

    fun onExportFailed(message: String) {
        state = BackupUiState(
            isBusy = false,
            feedbackMessage = message,
            isError = true,
        )
    }

    fun onExportCancelled() {
        state = BackupUiState(
            isBusy = false,
            feedbackMessage = "Exportação cancelada. Nenhum arquivo foi gravado.",
            isError = false,
        )
    }

    fun beginImport(): Boolean {
        if (state.isBusy) return false
        state = state.copy(
            isBusy = true,
            busyLabel = "Importando backup…",
            pendingImport = null,
            feedbackMessage = null,
            isError = false,
        )
        return true
    }

    fun onImportFailed(message: String) {
        state = BackupUiState(
            isBusy = false,
            feedbackMessage = message,
            isError = true,
        )
    }

    fun onImportCancelled() {
        state = BackupUiState(
            isBusy = false,
            feedbackMessage = "Importação cancelada. Nenhum dado foi alterado.",
            isError = false,
        )
    }

    fun onImportAttemptResult(
        rawJson: String,
        result: BackupResult<BackupImportSummary>,
    ) {
        when (result) {
            is BackupResult.Success -> {
                val summary = result.value
                val message = when {
                    summary.historyPreserved && summary.planUpdated ->
                        "Plano importado com sucesso. O histórico de leitura existente foi preservado."
                    summary.historyPreserved ->
                        "Backup vazio validado. O histórico existente foi preservado."
                    summary.importedEvents > 0 ->
                        "Backup importado com sucesso (${summary.importedEvents} eventos, ${summary.normalizedRangeCount} intervalos)."
                    summary.planUpdated ->
                        "Plano importado com sucesso."
                    else ->
                        "Backup vazio validado com sucesso."
                }
                state = BackupUiState(
                    isBusy = false,
                    feedbackMessage = message,
                    isError = false,
                )
            }
            is BackupResult.Failure -> {
                if (result.code == BackupErrorCode.OVERWRITE_CONFIRMATION_REQUIRED) {
                    val pending = buildPendingImport(rawJson, result.message)
                    if (pending == null) {
                        state = BackupUiState(
                            isBusy = false,
                            feedbackMessage = "Não foi possível preparar a confirmação do backup selecionado.",
                            isError = true,
                        )
                    } else {
                        state = BackupUiState(
                            isBusy = false,
                            pendingImport = pending,
                            feedbackMessage = null,
                            isError = false,
                        )
                    }
                } else {
                    state = BackupUiState(
                        isBusy = false,
                        feedbackMessage = result.message,
                        isError = true,
                    )
                }
            }
        }
    }

    /**
     * Locks the controller against double-submit and returns the exact pending JSON payload
     * so confirmation never reopens a URI or loses the previously validated payload.
     */
    fun beginConfirmedImport(): String? {
        if (state.isBusy) return null
        val pending = state.pendingImport ?: return null
        state = state.copy(
            isBusy = true,
            busyLabel = "Aplicando importação…",
            pendingImport = null,
            feedbackMessage = null,
            isError = false,
        )
        return pending.rawJson
    }

    fun cancelPendingImport() {
        state = BackupUiState(
            isBusy = false,
            pendingImport = null,
            feedbackMessage = "Importação cancelada. Nenhum dado foi alterado.",
            isError = false,
        )
    }

    private fun buildPendingImport(rawJson: String, fallbackMessage: String): PendingBackupImport? {
        val decoded = BackupJsonCodec.decode(rawJson) as? BackupResult.Success ?: return null
        val payload = decoded.value
        val activeCount = payload.readingEvents.count { !it.reverted }
        val revertedCount = payload.readingEvents.size - activeCount
        val message = if (payload.hasProgressOrHistory) {
            "Este backup contém ${payload.readingEvents.size} eventos ($activeCount ativos, $revertedCount revertidos) e ${payload.completedRanges.size} intervalos. Confirmar substituirá os dados locais atuais."
        } else if (payload.plan != null) {
            "Este backup contém apenas a configuração do plano. O histórico de leitura existente será preservado."
        } else {
            fallbackMessage
        }
        return PendingBackupImport(
            rawJson = rawJson,
            hasPlan = payload.plan != null,
            eventCount = payload.readingEvents.size,
            activeEventCount = activeCount,
            revertedEventCount = revertedCount,
            rangeCount = payload.completedRanges.size,
            hasProgressOrHistory = payload.hasProgressOrHistory,
            message = message,
        )
    }
}
