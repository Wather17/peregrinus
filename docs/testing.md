# Testes da jornada MVP e limites do runner

Este documento registra o estado honesto dos testes da issue `#10`, separando o que foi **executado**, o que está **preparado (pendente de runner/CI)** e o que **não é observável** em Robolectric (exigindo `adb`/dispositivo físico).

> Fixtures utilizadas nos testes são **exclusivamente sintéticas**. A fonte ARA real (`#3`) permanece bloqueada; em produção o app usa `UnverifiedCorpusCompletenessVerifier` (fail-closed).

## Matriz de testes

| Suíte | Escopo | Status no AGY Remote | Gate responsável |
| :--- | :--- | :--- | :--- |
| `AdaptivePlannerTest`, `ReadingScheduleTest`, `AdaptivePlannerScheduleTest`, `PlanConfigStateHolderTest`, `ProgressCalculatorTest`, `TodayLogicTest`, `TodayPlanPresenterTest`, `RangeNormalizerTest` | Regras puras de planejamento, calendário 12×36, progresso ponderado, hoje e normalização | **Executado** (Kotlin `1.9.22` + JUnit `4.13.2` pré-instalados, sem rede/Gradle) | Local / Codex Cloud |
| `MvpJourneyTest` (`app/src/test/java/org/peregrinus/app/journey/`) | Jornada integrada Compose/Robolectric com rotas e repositórios reais, Room/DataStore em arquivo (reopen offline), no-corpus padrão, recálculo, progresso ponderado, `DEADLINE_PASSED`/`COMPLETE`, **export/import via `LocalBackupRepository` + `BackupStreamIo` + rollback**, tema escuro, `fontScale = 1.5f` e rótulos semânticos | **Executado no Codex Cloud: 6/6 passaram** (incluídos na suíte Android com 130/130 testes totais); instrumentação não executada | Codex Cloud / GitHub Actions |
| `PeregrinusAppTest`, `TodayRepositoryIntegrationTest`, `PlanPersistenceIntegrationTest`, `ProgressRepositoryIntegrationTest`, `ReadingRepositoryIntegrationTest`, `BackupRepositoryIntegrationTest`, `BackupActionsComposeTest` | Testes existentes Room/DataStore/Compose/Backup | **Executados no Codex Cloud: passaram**; conjunto anterior em `main` (`47a893b`) tinha 124/124, agora a suíte total com `MvpJourneyTest` teve 130/130 | Codex Cloud / GitHub Actions |
| Instrumentação (`connectedDebugAndroidTest` / `adb`) | Dispositivo real / emulador Android | **Não executado** (sem emulador no AGY Remote nem no Cloud; sem uso de dispositivo pessoal/Acer) | Validação manual futura |

## Gate do PR #23 no Codex Cloud

- `python3 -m unittest discover -s tools/tests`: **10/10 passou**.
- `:app:testDebugUnitTest`: **130 testes, 0 falhas, 0 erros**, incluindo `MvpJourneyTest` (**6/6**).
- `:app:lintDebug` e `:app:assembleDebug`: passaram.
- APK gerado como `app-debug-unsigned.apk`; `unzip -t` passou e `apksigner verify` confirmou que não tem assinatura. Nenhuma chave de debug foi criada.
- `adb`/platform-tools não está disponível/aceito neste runner. Não foram executados testes instrumentados, validação física, TalkBack real ou SAF nativo.

## Verificação local (31/12/2026)

- `python3 -m unittest discover -s tools/tests`: **10/10 passou**.
- `:app:testDebugUnitTest`: **130 testes, 0 falhas, 0 erros**, incluindo `MvpJourneyTest` (**6/6**).
- `:app:lintDebug` e `:app:assembleDebug`: passaram.
- APK `app-debug-unsigned.apk` verificado com `unzip -t` e `apksigner verify`: **unsigned**, sem `META-INF` de assinatura.
- Instrumentação, TalkBack real, SAF nativo e dispositivo físico continuam **não validados**.

## O que `MvpJourneyTest` cobre (sem alterar código de produção)

1. **`defaultProductionPathsRemainFailClosedWithoutCorpusOrWithUnverifiedSixtySixBooks`:** valida `PeregrinusApp()` (Hoje, Progresso e Plano com seção **Backup local (JSON)** visível, sem `%`, sem recomendações e sem formulário de registro) e `PlanRepositoryBridge.hasLoadedCorpus` retornando `false` mesmo com 66 livros sintéticos não verificados.
2. **`createEditPlanTo12x36AndReopenFileBackedStorageOfflinePreservesHistoryAndPreferences`:** cria plano semanal, altera para escala **12×36**, salva preferências (`ThemeMode.DARK`, `showEstimatedTime = false`), fecha e reabre Room SQLite **em arquivo** + DataStore **em arquivo** confirmando persistência offline sem perder histórico.
3. **`endToEndJourneyRecordsRecalculatesShowsWeightedProgressReopensAndUndoes`:** usa verificador sintético explícito **somente no teste**, fuso `America/Rio_Branco` (`UTC-5` em `2024-03-05T02:00:00Z` → `2024-03-04` local), registra `synthetic_a 1:2` (`50/500 = 10.0%`), valida recálculo em Hoje e capítulo **Parcial** em Progresso, reabre banco/DataStore do disco e desfaz (`Desfazer` → `0.0%`).
4. **`overdueAndCompletedStatesRenderHonestCopyWithoutFalseNoReadingDays`:** valida `DEADLINE_PASSED` (`"Prazo vencido — redistribuído"`, sem `"Sem dias de leitura"`) e `COMPLETE` (`"Plano concluído"`, `100.0%`).
5. **`darkThemeAndLargeFontScalePreserveVerifiableSemanticLabelsAndControls`:** valida `contentDescription` verificáveis e alcance por rolagem em `TodayScreen`, `ProgressScreen` e `PlanConfigScreen` (incluindo `BackupActionsContent`) sob tema escuro e `fontScale = 1.5f`.
6. **`backupExportImportRoundTripAfterReopenPreservesPlanProgressUndoAndRollsBackOnError`:**
   - Exportação com verificador default fail-closed falha (`CORPUS_UNVERIFIED`) sem gerar arquivo.
   - Exporta plano **12×36** + leitura recente (`0..0`, `100` palavras) + leitura **retroativa inserida por último** (`1..1`, `50` palavras) via `LocalBackupRepository` + `BackupStreamIo.writeUtf8` em arquivo temporário.
   - Abre segundo banco Room **em arquivo** com dados prévios, lê via `BackupStreamIo.readUtf8Bounded`, confirma que verificador default falha fechado (`CORPUS_UNVERIFIED`), confirma que importação sem confirmação retorna `OVERWRITE_CONFIRMATION_REQUIRED` preservando o banco, guarda o payload exato em `BackupActionsStateHolder`, confirma com o mesmo `rawJson` e reabre o banco do disco.
   - Valida plano 12×36 restaurado, progresso ponderado `30.0%` (`150/500` palavras, `Cap. 1: Lido`) em `ProgressRoute`, `undoLastEvent()` revertendo exatamente o evento retroativo (`20.0%`, `Cap. 1: Parcial`) e rollback integral via trigger SQLite (`STORAGE_ERROR`) preservando plano, intervalos e eventos intactos.

## Limites de Robolectric vs `adb` / dispositivo físico (ausente no Cloud)

Os testes em `app/src/test/` **não comprovam** e **não devem ser reportados como validação** de:

- **TalkBack / leitores de tela reais:** ordem efetiva de foco auditivo, anúncios de `liveRegion` e gestos de acessibilidade.
- **SAF nativo (`CreateDocument`/`OpenDocument`):** seletor de arquivos real do Android, permissões de URI concedidas pelo sistema e provedores OEM/nuvem. Em `MvpJourneyTest`, a E/S é exercitada sobre streams de arquivo via `BackupStreamIo`, **não** via activity nativa SAF.
- **Renderização real em hardware:** cortes de tela (notch/cutouts), barras do sistema, teclados IME reais, fontes OEM e `fontScale` além do cálculo lógico de `Density`.
- **Ciclo de vida real Android / ART:** `minSdk 23` em runtime com `coreLibraryDesugaring`, morte de processo pelo SO, Doze/restrições de bateria e tempo real de quadros.

## Notas de escopo e fixtures

- Nenhum provider fake ou flag de teste foi exposto em produção; o verificador sintético é injetado **exclusivamente** nos testes de `app/src/test/`.
- A fonte ARA real (`#3`) permanece bloqueada; nenhuma contagem bíblica real ou texto bíblico é usado.
- `docs/testing.md` está linkado em `docs/README.md`.
