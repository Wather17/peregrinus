# Testes da jornada MVP e limites do runner

Este documento registra o estado honesto dos testes da issue `#10`, separando o que foi **executado**, o que está **preparado (pendente de runner/CI)** e o que **não é observável** em Robolectric (exigindo `adb`/dispositivo físico).

> Fixtures utilizadas nos testes são **exclusivamente sintéticas**. A fonte ARA real (`#3`) permanece bloqueada; em produção o app usa `UnverifiedCorpusCompletenessVerifier` (fail-closed).

## Matriz de testes

| Suíte | Escopo | Status no AGY Remote | Gate responsável |
| :--- | :--- | :--- | :--- |
| `AdaptivePlannerTest`, `ReadingScheduleTest`, `AdaptivePlannerScheduleTest`, `PlanConfigStateHolderTest`, `ProgressCalculatorTest`, `TodayLogicTest`, `TodayPlanPresenterTest`, `RangeNormalizerTest` | Regras puras de planejamento, calendário 12×36, progresso ponderado, hoje e normalização | **Executado** (Kotlin `1.9.22` + JUnit `4.13.2` pré-instalados, sem rede/Gradle) | Local / Codex Cloud |
| `MvpJourneyTest` (`app/src/test/java/org/peregrinus/app/journey/`) | Jornada integrada Compose/Robolectric com rotas e repositórios reais, Room/DataStore em arquivo (reopen offline), no-corpus padrão, recálculo, progresso ponderado, `DEADLINE_PASSED`/`COMPLETE`, tema escuro, `fontScale = 1.5f` e rótulos semânticos | **Preparado — NOT RUN** (Maven Central `HTTP/2 429` no AGY Remote; sem jars Android/Robolectric/Compose locais) | Codex Cloud / GitHub Actions |
| `PeregrinusAppTest`, `TodayRepositoryIntegrationTest`, `PlanPersistenceIntegrationTest`, `ProgressRepositoryIntegrationTest`, `ReadingRepositoryIntegrationTest` | Testes existentes Room/DataStore/Compose | Validados em `main` (`a70ad5d`) pelo Codex Cloud (`99/99`); **NOT RUN** no AGY Remote | Codex Cloud / GitHub Actions |
| Instrumentação (`connectedDebugAndroidTest` / `adb`) | Dispositivo real / emulador Android | **Não executado** (sem emulador no AGY Remote nem uso de dispositivo pessoal/Acer) | Validação manual futura |

## O que `MvpJourneyTest` cobre (sem alterar código de produção)

1. **`defaultProductionPathsRemainFailClosedWithoutCorpusOrWithUnverifiedSixtySixBooks`:** valida `PeregrinusApp()` (Hoje, Progresso e Plano sem `%`, sem recomendações e sem formulário de registro) e `PlanRepositoryBridge.hasLoadedCorpus` retornando `false` mesmo com 66 livros sintéticos não verificados.
2. **`createEditPlanTo12x36AndReopenFileBackedStorageOfflinePreservesHistoryAndPreferences`:** cria plano semanal, altera para escala **12×36**, salva preferências (`ThemeMode.DARK`, `showEstimatedTime = false`), fecha e reabre Room SQLite **em arquivo** + DataStore **em arquivo** confirmando persistência offline sem perder histórico.
3. **`endToEndJourneyRecordsRecalculatesShowsWeightedProgressReopensAndUndoes`:** usa verificador sintético explícito **somente no teste**, fuso `America/Rio_Branco` (`UTC-5` em `2024-03-05T02:00:00Z` → `2024-03-04` local), registra `synthetic_a 1:2` (`50/500 = 10.0%`), valida recálculo em Hoje e capítulo **Parcial** em Progresso, reabre banco/DataStore do disco e desfaz (`Desfazer` → `0.0%`).
4. **`overdueAndCompletedStatesRenderHonestCopyWithoutFalseNoReadingDays`:** valida `DEADLINE_PASSED` (`"Prazo vencido — redistribuído"`, sem `"Sem dias de leitura"`) e `COMPLETE` (`"Plano concluído"`, `100.0%`).
5. **`darkThemeAndLargeFontScalePreserveVerifiableSemanticLabelsAndControls`:** valida `contentDescription` verificáveis e alcance por rolagem em `TodayScreen`, `ProgressScreen` e `PlanConfigScreen` sob tema escuro e `fontScale = 1.5f`.

## Limites de Robolectric vs `adb` / dispositivo físico

Os testes em `app/src/test/` **não comprovam** e **não devem ser reportados como validação** de:

- **TalkBack / leitores de tela reais:** ordem efetiva de foco auditivo, anúncios de `liveRegion` e gestos de acessibilidade.
- **SAF nativo (`CreateDocument`/`OpenDocument`):** seletor de arquivos do sistema, permissões persistidas de URI e provedores de armazenamento OEM/nuvem.
- **Renderização real em hardware:** cortes de tela (notch/cutouts), barras do sistema, teclados IME reais, fontes OEM e `fontScale` além do cálculo lógico de `Density`.
- **Ciclo de vida real Android / ART:** `minSdk 23` em runtime com `coreLibraryDesugaring`, morte de processo pelo SO, Doze/restrições de bateria e tempo real de quadros.

## Plano pós-merge do PR `#22` (`#9` Backup)

Enquanto o PR `#22` aguarda gate no Codex Cloud, `MvpJourneyTest` **não** executa export/import de backup nem importa classes de `data/export`. Após o merge do PR `#22` em `main`:

1. Adicionar caso de jornada `backupExportImportRoundTripAfterReopen()` em `MvpJourneyTest` usando `LocalBackupRepository` + `BackupStreamIo` sobre Room **em arquivo**:
   - Criar plano 12×36, registrar leitura recente e leitura retroativa por último.
   - Exportar JSON via `exportBackup(completenessVerifier = syntheticVerifier)` + `BackupStreamIo.writeUtf8`.
   - Fechar e abrir um segundo banco Room em arquivo limpo (com o mesmo corpus sintético).
   - Importar via `BackupStreamIo.readUtf8Bounded` + `importBackup(..., confirmOverwriteExisting = false)` → confirmar `OVERWRITE_CONFIRMATION_REQUIRED`.
   - Reimportar com `confirmOverwriteExisting = true` usando o mesmo `rawJson` → confirmar plano, progresso ponderado e `undoLastEvent()` revertendo o evento retroativo.
2. Avaliar somente o **seam mínimo** se necessário para testar `BackupActionsSection` com `ContentResolver` fake em Robolectric, **sem** expor providers fake ou flags de teste em produção.

## Nota de integração de docs

- `docs/README.md` **não** foi editado nesta branch para evitar conflito com os PRs abertos `#22` (`#9`) e `#18` (`#11`). O link para `docs/testing.md` deve ser consolidado após o merge de `#22`/`#18`.
