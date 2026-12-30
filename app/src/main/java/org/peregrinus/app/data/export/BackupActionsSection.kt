package org.peregrinus.app.data.export

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.peregrinus.app.feature.progress.CorpusCompletenessVerifier
import org.peregrinus.app.feature.progress.UnverifiedCorpusCompletenessVerifier

/**
 * SAF + Compose adapter receiving a shared [LocalBackupRepository] from PeregrinusContainer.
 *
 * Uses ActivityResultContracts.CreateDocument / OpenDocument with "application/json"
 * exclusively on the user-selected URI (zero broad storage permissions in manifest).
 */
@Composable
fun BackupActionsSection(
    backupRepository: LocalBackupRepository,
    modifier: Modifier = Modifier,
    completenessVerifier: CorpusCompletenessVerifier = UnverifiedCorpusCompletenessVerifier,
    onImportCompleted: (BackupImportSummary) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val holder = remember(backupRepository) { BackupActionsStateHolder() }
    var uiState by remember(backupRepository) { mutableStateOf(holder.state) }

    fun sync() {
        uiState = holder.state
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) {
            holder.onExportCancelled()
            sync()
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            try {
                val result = exportToSelectedUri(
                    context = context,
                    uri = uri,
                    backupRepository = backupRepository,
                    completenessVerifier = completenessVerifier,
                )
                when (result) {
                    is BackupResult.Success -> holder.onExportSucceeded()
                    is BackupResult.Failure -> holder.onExportFailed(result.message)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                holder.onExportFailed("Falha ao exportar backup: ${error.message ?: "erro inesperado"}.")
            }
            sync()
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) {
            holder.onImportCancelled()
            sync()
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            try {
                val readResult = withContext(Dispatchers.IO) {
                    readFromSelectedUri(context, uri)
                }
                when (readResult) {
                    is BackupResult.Failure -> holder.onImportFailed(readResult.message)
                    is BackupResult.Success -> {
                        val rawJson = readResult.value
                        val importResult = withContext(Dispatchers.IO) {
                            backupRepository.importBackup(
                                rawJson = rawJson,
                                confirmOverwriteExisting = false,
                                completenessVerifier = completenessVerifier,
                            )
                        }
                        holder.onImportAttemptResult(rawJson, importResult)
                        if (importResult is BackupResult.Success) {
                            onImportCompleted(importResult.value)
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                holder.onImportFailed("Falha ao importar backup: ${error.message ?: "erro inesperado"}.")
            }
            sync()
        }
    }

    BackupActionsContent(
        state = uiState,
        onExportClick = {
            if (!holder.beginExport()) return@BackupActionsContent
            sync()
            try {
                exportLauncher.launch(holder.defaultBackupFileName())
            } catch (error: Exception) {
                holder.onExportFailed("Não foi possível abrir o seletor de arquivo: ${error.message ?: "erro"}.")
                sync()
            }
        },
        onImportClick = {
            if (!holder.beginImport()) return@BackupActionsContent
            sync()
            try {
                importLauncher.launch(arrayOf("application/json"))
            } catch (error: Exception) {
                holder.onImportFailed("Não foi possível abrir o seletor de arquivo: ${error.message ?: "erro"}.")
                sync()
            }
        },
        onConfirmPendingImport = {
            val rawJson = holder.beginConfirmedImport() ?: return@BackupActionsContent
            sync()
            scope.launch {
                try {
                    val importResult = withContext(Dispatchers.IO) {
                        backupRepository.importBackup(
                            rawJson = rawJson,
                            confirmOverwriteExisting = true,
                            completenessVerifier = completenessVerifier,
                        )
                    }
                    holder.onImportAttemptResult(rawJson, importResult)
                    if (importResult is BackupResult.Success) {
                        onImportCompleted(importResult.value)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    holder.onImportFailed("Falha ao aplicar importação: ${error.message ?: "erro inesperado"}.")
                }
                sync()
            }
        },
        onCancelPendingImport = {
            holder.cancelPendingImport()
            sync()
        },
        modifier = modifier,
    )
}

@Composable
fun BackupActionsContent(
    state: BackupUiState,
    onExportClick: () -> Unit,
    onImportClick: () -> Unit,
    onConfirmPendingImport: () -> Unit,
    onCancelPendingImport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Backup local (JSON)",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = "Salva ou restaura apenas configuração do plano e histórico mínimo, sem texto bíblico nem permissões amplas de armazenamento.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (state.isBusy) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics {
                            contentDescription = state.busyLabel ?: "Processando backup"
                        },
                )
                state.busyLabel?.let { label ->
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onExportClick,
                    enabled = !state.isBusy,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Exportar backup")
                }
                OutlinedButton(
                    onClick = onImportClick,
                    enabled = !state.isBusy,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Importar backup")
                }
            }

            state.feedbackMessage?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.isError) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
    }

    state.pendingImport?.let { pending ->
        AlertDialog(
            onDismissRequest = onCancelPendingImport,
            title = { Text("Confirmar importação") },
            text = { Text(pending.message) },
            confirmButton = {
                TextButton(
                    onClick = onConfirmPendingImport,
                    enabled = !state.isBusy,
                ) {
                    Text("Confirmar importação")
                }
            },
            dismissButton = {
                TextButton(onClick = onCancelPendingImport) {
                    Text("Cancelar")
                }
            },
        )
    }
}

private suspend fun exportToSelectedUri(
    context: Context,
    uri: Uri,
    backupRepository: LocalBackupRepository,
    completenessVerifier: CorpusCompletenessVerifier,
): BackupResult<Unit> = withContext(Dispatchers.IO) {
    // Export and validate BEFORE opening the output stream so failures never write partial/invalid files.
    val exported = when (val result = backupRepository.exportBackup(completenessVerifier)) {
        is BackupResult.Success -> result.value
        is BackupResult.Failure -> return@withContext result
    }
    val outputStream = try {
        context.contentResolver.openOutputStream(uri)
    } catch (error: Exception) {
        return@withContext BackupResult.Failure(
            BackupErrorCode.STORAGE_ERROR,
            "Não foi possível abrir o destino selecionado: ${error.message ?: "erro de E/S"}.",
        )
    } ?: return@withContext BackupResult.Failure(
        BackupErrorCode.STORAGE_ERROR,
        "Não foi possível abrir o destino selecionado para escrita.",
    )
    outputStream.use { stream ->
        BackupStreamIo.writeUtf8(stream, exported)
    }
}

private fun readFromSelectedUri(
    context: Context,
    uri: Uri,
): BackupResult<String> {
    val inputStream = try {
        context.contentResolver.openInputStream(uri)
    } catch (error: Exception) {
        return BackupResult.Failure(
            BackupErrorCode.STORAGE_ERROR,
            "Não foi possível abrir o arquivo selecionado: ${error.message ?: "erro de E/S"}.",
        )
    } ?: return BackupResult.Failure(
        BackupErrorCode.STORAGE_ERROR,
        "Não foi possível ler o arquivo selecionado.",
    )
    return inputStream.use { stream ->
        BackupStreamIo.readUtf8Bounded(stream)
    }
}
