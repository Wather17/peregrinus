package org.peregrinus.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.peregrinus.app.data.ThemeMode
import org.peregrinus.app.data.UserPreferences
import org.peregrinus.app.data.export.BackupActionsSection
import org.peregrinus.app.feature.plan.PlanConfigScreen
import org.peregrinus.app.feature.plan.PlanConfigStateHolder
import org.peregrinus.app.feature.plan.PlanFormState
import org.peregrinus.app.feature.plan.PlanPreferencesUiState
import org.peregrinus.app.feature.plan.PlanRepositoryBridge
import org.peregrinus.app.feature.progress.CorpusAvailability
import org.peregrinus.app.feature.progress.ProgressRoute
import org.peregrinus.app.feature.progress.ProgressScreen
import org.peregrinus.app.feature.progress.ProgressSnapshot
import org.peregrinus.app.feature.today.TodayLogic
import org.peregrinus.app.feature.today.TodayRoute
import org.peregrinus.app.feature.today.TodayScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = PeregrinusContainer.getInstance(this)
        lifecycleScope.launch {
            try {
                container.ensureBundledCorpusLoaded()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Fail closed: screens keep the verified-corpus requirement and show unavailable states.
            }
            setContent {
                val preferences by container.userPreferencesStore.preferences
                    .collectAsState(initial = UserPreferences())
                PeregrinusTheme(themeMode = preferences.themeMode) {
                    PeregrinusApp(container = container)
                }
            }
        }
    }
}

private enum class Destination(val label: String) {
    Today("Hoje"),
    Progress("Progresso"),
    Plan("Plano"),
}

@Composable
fun PeregrinusApp() {
    val context = LocalContext.current
    val container = remember(context) { PeregrinusContainer.getInstance(context) }
    PeregrinusApp(container = container)
}

@Composable
fun PeregrinusApp(container: PeregrinusContainer) {
    // Keep persistence work alive while the user switches tabs; it is cancelled only
    // when the app composition itself leaves, not when PlanRoute is temporarily removed.
    val appScope = rememberCoroutineScope()
    PeregrinusScaffold(
        todayContent = {
            TodayRoute(
                repository = container.readingRepository,
                preferencesStore = container.userPreferencesStore,
                completenessVerifier = container.corpusCompletenessVerifier,
            )
        },
        progressContent = {
            ProgressRoute(
                repository = container.readingRepository,
                completenessVerifier = container.corpusCompletenessVerifier,
            )
        },
        planContent = { PlanRoute(container = container, appScope = appScope) },
    )
}

@Composable
private fun PeregrinusScaffold(
    todayContent: @Composable () -> Unit,
    progressContent: @Composable () -> Unit,
    planContent: @Composable () -> Unit,
) {
    var selectedDestination by rememberSaveable { mutableStateOf(Destination.Today) }

    Scaffold(
        bottomBar = {
            NavigationBar {
                Destination.entries.forEach { destination ->
                    NavigationBarItem(
                        selected = selectedDestination == destination,
                        onClick = { selectedDestination = destination },
                        icon = {},
                        label = { Text(destination.label) },
                    )
                }
            }
        },
    ) { contentPadding ->
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding),
            color = MaterialTheme.colorScheme.background,
        ) {
            when (selectedDestination) {
                Destination.Today -> todayContent()
                Destination.Progress -> progressContent()
                Destination.Plan -> planContent()
            }
        }
    }
}

@Composable
private fun PlanRoute(
    container: PeregrinusContainer,
    appScope: CoroutineScope,
) {
    val repository = container.readingRepository
    val preferencesStore = container.userPreferencesStore
    val holder = remember(repository) { PlanConfigStateHolder() }
    var formState by remember(repository) { mutableStateOf(holder.state) }
    val preferences by remember(preferencesStore) {
        PlanRepositoryBridge.observePreferences(preferencesStore)
    }.collectAsState(initial = PlanPreferencesUiState())
    var isSaving by remember(repository) { mutableStateOf(false) }

    LaunchedEffect(repository) {
        val corpusLoaded = try {
            PlanRepositoryBridge.hasLoadedCorpus(
                repository = repository,
                completenessVerifier = container.corpusCompletenessVerifier,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        holder.onCorpusLoadedChanged(corpusLoaded)
        formState = holder.state
        try {
            PlanRepositoryBridge.observePlanConfigurations(repository).collect { saved ->
                holder.onHydrateFromStorage(saved, corpusLoaded = corpusLoaded)
                formState = holder.state
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            holder.onSaveFailed(error.message ?: "erro ao carregar o plano salvo")
            formState = holder.state
        }
    }

    PlanConfigScreen(
        state = formState,
        onStartDateChange = { holder.updateStartDate(it); formState = holder.state },
        onEndDateChange = { holder.updateEndDate(it); formState = holder.state },
        onScheduleModeChange = { holder.updateScheduleMode(it); formState = holder.state },
        onToggleWeekday = { holder.toggleWeekday(it); formState = holder.state },
        onCyclePatternChange = { holder.updateCyclePattern(it); formState = holder.state },
        onCycleAnchorDateChange = { holder.updateCycleAnchorDate(it); formState = holder.state },
        onApplyShift12x36 = { holder.applyShift12x36Preset(it); formState = holder.state },
        onWordsPerMinuteChange = { holder.updateWordsPerMinute(it); formState = holder.state },
        onDailyWordLimitChange = { holder.updateDailyWordLimit(it); formState = holder.state },
        onMarginPercentChange = { holder.updateMarginPercent(it); formState = holder.state },
        onSaveClick = {
            if (isSaving) return@PlanConfigScreen
            val validated = holder.prepareSave()
            formState = holder.state
            if (validated != null) {
                val submittedRevision = holder.currentDraftRevision()
                isSaving = true
                appScope.launch {
                    try {
                        PlanRepositoryBridge.savePlan(
                            repository = repository,
                            config = validated,
                            updatedAtEpochMillis = System.currentTimeMillis(),
                        )
                        holder.onSaveSucceeded(validated, submittedRevision)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        holder.onSaveFailed(error.message ?: "erro ao salvar no armazenamento local")
                    }
                    isSaving = false
                    formState = holder.state
                }
            }
        },
        preferences = preferences,
        isSaving = isSaving,
        onThemeModeChange = { option ->
            appScope.launch {
                try {
                    PlanRepositoryBridge.setThemeMode(preferencesStore, option)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    holder.onSaveFailed(error.message ?: "erro ao salvar tema")
                    formState = holder.state
                }
            }
        },
        onShowEstimatedTimeChange = { show ->
            appScope.launch {
                try {
                    PlanRepositoryBridge.setShowEstimatedTime(preferencesStore, show)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    holder.onSaveFailed(error.message ?: "erro ao salvar preferência")
                    formState = holder.state
                }
            }
        },
        trailingContent = {
            BackupActionsSection(
                backupRepository = container.localBackupRepository,
                completenessVerifier = container.corpusCompletenessVerifier,
                onImportCompleted = { summary ->
                    if (summary.planUpdated) {
                        appScope.launch {
                            try {
                                val latestPlan = PlanRepositoryBridge.observePlanConfigurations(repository).first()
                                holder.onExternalPlanImported(
                                    savedConfig = latestPlan,
                                    corpusLoaded = holder.state.corpusLoaded,
                                )
                                formState = holder.state
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                // Existing observePlanConfigurations collector surfaces storage errors.
                            }
                        }
                    }
                },
            )
        },
    )
}

@Composable
private fun PeregrinusTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val useDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val colorScheme = if (useDark) darkColorScheme() else lightColorScheme()
    MaterialTheme(colorScheme = colorScheme, content = content)
}

@Preview(showBackground = true)
@Composable
private fun PeregrinusAppPreview() {
    PeregrinusTheme {
        PeregrinusScaffold(
            todayContent = {
                TodayScreen(
                    state = TodayLogic.buildNoCorpusState(todayEpochDay = 0L),
                    onToggleSegment = {},
                    onManualDraftChange = {},
                    onSubmitManualReading = {},
                    onUndoEvent = {},
                )
            },
            progressContent = {
                ProgressScreen(
                    snapshot = ProgressSnapshot.Unavailable(
                        reason = "Nenhum dataset de leitura carregado.",
                        availability = CorpusAvailability.MISSING,
                    ),
                )
            },
            planContent = {
                PlanConfigScreen(
                    state = PlanFormState(),
                    onStartDateChange = {},
                    onEndDateChange = {},
                    onScheduleModeChange = {},
                    onToggleWeekday = {},
                    onCyclePatternChange = {},
                    onCycleAnchorDateChange = {},
                    onApplyShift12x36 = {},
                    onWordsPerMinuteChange = {},
                    onDailyWordLimitChange = {},
                    onMarginPercentChange = {},
                    onSaveClick = {},
                )
            },
        )
    }
}
