# Estratégia de validação, estado dos testes e roteiro manual

Este documento registra o estado honesto dos testes do MVP, separando o que foi **executado**, o que está **preparado** e o que **não é observável** em Robolectric/CI (exigindo `adb`/dispositivo físico).

> Os testes de regras usam fixtures sintéticas. O teste de integração do corpus usa exclusivamente o corpus derivado da BLIVRE N4 (`app/src/main/assets/corpus.json`, apenas contagens de palavras, sem texto bíblico). A ARA não é usada.

## Gates da CI (`Android CI`)

Workflow definido em `.github/workflows/android-ci.yml`, com 3 jobs paralelos (`tests-and-coverage`, `lint-and-debug-apk`, `release-r8-check`) e o agregador `build-and-test` (todos precisam retornar `success`):

1. **`tests-and-coverage`**: `python3 -m unittest discover -s tools/tests`, `:app:testDebugUnitTest`, gate global Kover de 85% (`koverVerifyDebug`) e verificador `scripts/verify_kover_core_data.py` (com suíte `scripts/test_verify_kover_core_data.py`) exigindo 80% de cobertura de linhas em `org/peregrinus/app/data` + `org/peregrinus/app/domain`; relatórios de teste/Kover sobem em falha.
2. **`lint-and-debug-apk`**: confirma ausência de `$HOME/.android/debug.keystore`, roda `:app:lintDebug :app:assembleDebug`, verifica integridade (`unzip -t`), ausência de assinatura (`apksigner verify` deve falhar) e ausência de `META-INF/*.RSA|DSA|EC|SF|MF` em `app/build/outputs/apk/debug/app-debug-unsigned.apk`; publica `peregrinus-debug-apk` por 7 dias e o relatório de lint em falha.
3. **`release-r8-check`**: compila `:app:assembleRelease` sem assinatura com `isMinifyEnabled = true`, `isShrinkResources = true` e `app/proguard-rules.pro` (preserva `SourceFile`, `LineNumberTable` e o enum `ThemeMode`); em PRs que tocam empacotamento, executa `bash scripts/test-release-packaging.sh`; relatórios sobem em falha.
4. **`build-and-test`**: agregador que falha se qualquer um dos 3 jobs não retornar `success`.

Os jobs usam `concurrency` (cancela execuções antigas fora da `main`), caches somente leitura em PRs e `scripts/run-gradle-with-network-retry.sh` (exclusivo da CI) para até 3 tentativas em falhas transitórias de rede/HTTP 429.

Os workflows de distribuição [android-release.yml](../.github/workflows/android-release.yml) (tag SemVer) e [android-debug-dist.yml](../.github/workflows/android-debug-dist.yml) (`workflow_dispatch`) só executam com secrets cadastrados manualmente pelo mantenedor e não criam chaves nem releases por conta própria; o roteiro e os comandos estão em [RELEASE.md](RELEASE.md).

## Matriz de testes

| Suíte | Escopo | Status verificado | Gate responsável |
| :--- | :--- | :--- | :--- |
| `AdaptivePlannerTest`, `ReadingScheduleTest`, `AdaptivePlannerScheduleTest`, `PlanConfigStateHolderTest`, `ProgressCalculatorTest`, `TodayLogicTest`, `TodayPlanPresenterTest`, `RangeNormalizerTest` | Regras puras de planejamento, calendário 12×36, progresso ponderado, hoje e normalização | **Executado** (local e CI) | Local / GitHub Actions |
| `MvpJourneyTest` (`app/src/test/java/org/peregrinus/app/journey/`) | Jornada integrada Compose/Robolectric com rotas e repositórios reais, Room/DataStore em arquivo (reopen offline), recálculo, progresso ponderado, `DEADLINE_PASSED`/`COMPLETE`, export/import e rollback, tema escuro, `fontScale = 1.5f` e rótulos semânticos; caminhos sem corpus/verificador continuam fail-closed | **Executado: 6/6 passaram** | Local / GitHub Actions |
| `BundledCorpusIntegrationTest` | Importação do asset BLIVRE N4 em Room: 66 livros, 1.189 capítulos, 31.102 versículos, ordem canônica, total de 697.247 palavras, fingerprint SHA-256, idempotência com histórico e rejeição fail-closed de corpus adulterado/sintético/malformado | **Executado: 3/3 passaram** | Local / GitHub Actions |
| `PeregrinusAppTest`, `TodayRepositoryIntegrationTest`, `PlanPersistenceIntegrationTest`, `ProgressRepositoryIntegrationTest`, `ReadingRepositoryIntegrationTest`, `BackupRepositoryIntegrationTest`, `BackupActionsComposeTest` | Testes existentes Room/DataStore/Compose/Backup | **Executados** | Local / GitHub Actions |
| Python `tools/tests` | Preparação VPL BLIVRE, contrato/cobertura/determinismo do gerador, ausência de texto | **Executado: 15/15 passaram** | Local / GitHub Actions |
| Python `scripts/test_verify_kover_core_data.py` | Verificador Kover de `data/` + `domain/`: contagem por pacote, piso padrão 80%, XML inválido, relatório ausente e `--minimum` inválido | **Executado: 8/8 passaram** | `tests-and-coverage` |
| `scripts/test-release-packaging.sh` | Resolvers SemVer/debug, rejeição de config parcial no Gradle sem vazamento, keystores descartáveis, build e empacotamento release/debug e negativos | **Executado na CI** | `release-r8-check` (PRs de empacotamento) |
| `connectedDebugAndroidTest` / `adb` | Dispositivo real / emulador Android | **Não executado** (sem emulador/dispositivo neste ambiente) | Validação manual futura |

Total Android em `:app:testDebugUnitTest`: **133/133 testes** (0 falhas, 0 erros), incluindo `MvpJourneyTest` e `BundledCorpusIntegrationTest`.

## O que `MvpJourneyTest` cobre (sem alterar código de produção)

1. **`defaultProductionPathsRemainFailClosedWithoutCorpusOrWithUnverifiedSixtySixBooks`:** valida `PeregrinusApp()` (Hoje, Progresso e Plano com seção **Backup local (JSON)** visível, sem `%`, sem recomendações e sem formulário de registro) e `PlanRepositoryBridge.hasLoadedCorpus` retornando `false` mesmo com 66 livros sintéticos não verificados.
2. **`createEditPlanTo12x36AndReopenFileBackedStorageOfflinePreservesHistoryAndPreferences`:** cria plano semanal, altera para escala **12×36**, salva preferências (`ThemeMode.DARK`, `showEstimatedTime = false`), fecha e reabre Room SQLite **em arquivo** + DataStore **em arquivo** confirmando persistência offline sem perder histórico.
3. **`endToEndJourneyRecordsRecalculatesShowsWeightedProgressReopensAndUndoes`:** usa verificador sintético explícito **somente no teste**, fuso `America/Rio_Branco` (`UTC-5`), registra `synthetic_a 1:2` (`50/500 = 10.0%`), valida recálculo em Hoje e capítulo **Parcial** em Progresso, reabre banco/DataStore do disco e desfaz (`Desfazer` → `0.0%`).
4. **`overdueAndCompletedStatesRenderHonestCopyWithoutFalseNoReadingDays`:** valida `DEADLINE_PASSED` (`"Prazo vencido — redistribuído"`, sem `"Sem dias de leitura"`) e `COMPLETE` (`"Plano concluído"`, `100.0%`).
5. **`darkThemeAndLargeFontScalePreserveVerifiableSemanticLabelsAndControls`:** valida `contentDescription` verificáveis e alcance por rolagem em `TodayScreen`, `ProgressScreen` e `PlanConfigScreen` (incluindo `BackupActionsContent`) sob tema escuro e `fontScale = 1.5f`.
6. **`backupExportImportRoundTripAfterReopenPreservesPlanProgressUndoAndRollsBackOnError`:** exportação fail-closed sem verificador; exporta/importa plano **12×36** + leituras recente/retroativa com verificador sintético; confirma `CORPUS_UNVERIFIED` no default, `OVERWRITE_CONFIRMATION_REQUIRED`, restauração de `30.0%`, `undoLastEvent()` para `20.0%` e rollback integral via trigger SQLite (`STORAGE_ERROR`).

## O que `BundledCorpusIntegrationTest` cobre

- `app/src/main/assets/corpus.json` não contém campo `text` nem referência à ARA.
- `BundledCorpus.ensureImported` lê o asset real, importa para Room e valida: 66 livros, 1.189 capítulos, 31.102 versículos, ordinais contíguos, ordem canônica, primeiro `genesis 1:1`, último `revelation 22:21` e total de 697.247 palavras.
- `BlivreCorpusCompletenessVerifier` aceita o corpus esperado e rejeita corpus sintético, vazio ou com um único `word_count` adulterado; `PlanRepositoryBridge.hasLoadedCorpus` só retorna `true` com o verificador real injetado.
- Reimportar é idempotente e preserva `reading_events`/`completed_ranges` existentes.

## Limitações conhecidas e o que Robolectric/CI não comprovam

- **Dataset BLIVRE N4 (`#3`):** contagens derivadas de licença aberta (CC BY 3.0 BR); 15 referências marcadas como `—` na N4 entram com `word_count = 1`. Quem lê na ARA usa uma aproximação de esforço.
- **Dispositivo físico:** testes Robolectric/Compose **não comprovam** e **não devem ser reportados como validação** de:
  - **TalkBack / leitores de tela reais:** ordem efetiva de foco auditivo, anúncios de `liveRegion` e gestos de acessibilidade.
  - **SAF nativo (`CreateDocument`/`OpenDocument`):** seletor de arquivos real do Android, permissões de URI concedidas pelo sistema e provedores OEM/nuvem. Em testes, a E/S é exercitada sobre streams de arquivo via `BackupStreamIo`, **não** via activity nativa SAF.
  - **Renderização real em hardware:** cortes de tela (notch/cutouts), barras do sistema, teclados IME reais, fontes OEM e `fontScale` além do cálculo lógico de `Density`.
  - **Ciclo de vida real Android / ART:** `minSdk 23` em runtime com `coreLibraryDesugaring`, morte de processo pelo SO, Doze/restrições de bateria e tempo real de quadros.

## Roteiro para teste manual

> Não instale nem distribua APK sem assinatura em contexto de produção; para distribuição assinada use os fluxos de [RELEASE.md](RELEASE.md) com suas próprias keystores fora do repositório.

1. **Primeiro arranque com corpus BLIVRE:**
   - Abra **Hoje**: sem plano salvo, confirme orientação para configurar o plano na aba Plano (sem dados fictícios).
   - Abra **Progresso**: confirme o corpus carregado (0% de progresso, livros/capítulos listados; sem estado de dataset indisponível).
   - Abra **Plano**: confirme que o aviso "Nenhum dataset de leitura carregado" **não** aparece e que o crédito da **Bíblia Livre (BLIVRE) — CC BY 3.0 Brasil** aparece no rodapé.
2. **Plano e preferências offline:**
   - Em **Plano**, informe data inicial/final válidas, teste recorrência semanal e o preset **12×36**, ajuste limite diário/margem e salve.
   - Alterne tema (**Sistema** / **Claro** / **Escuro**) e *"Mostrar tempo estimado"*.
   - Feche completamente o app e reabra em modo avião → confirme que plano e preferências persistiram e o corpus foi reconhecido sem rede.
3. **Leitura, recálculo e progresso:**
   - Em **Hoje**, registre uma leitura recomendada e/ou uma leitura manual retroativa; confirme recálculo discreto, progresso e tempo estimado.
   - Em **Progresso**, confirme percentual ponderado, capítulo **Parcial/Lido** e histórico; teste **Desfazer** e confirme que o progresso volta.
4. **Backup local JSON via SAF:**
   - Em **Plano → Backup local (JSON)**, toque em **Exportar backup**, escolha um local no seletor nativo SAF e confirme sucesso.
   - Inspecione o `.json` salvo e confirme que **não** contém texto bíblico nem `word_count`.
   - Alterne uma leitura/plano, importe o backup e confirme o diálogo **Confirmar importação**; teste **Cancelar** (nada muda) e **Confirmar importação** (estado restaurado).
   - Teste cancelar o seletor SAF e confirme feedback neutro sem crash.
5. **Acessibilidade e legibilidade:**
   - Aumente o tamanho da fonte do sistema e alterne tema claro/escuro; confira rolagem e ausência de sobreposição nas três abas.
   - Se possível, teste navegação básica com **TalkBack** nos botões **Salvar plano**, **Exportar backup** e **Importar backup**.

## Notas de escopo e fixtures

- Nenhum provider fake ou flag de teste foi exposto em produção; verificadores sintéticos são injetados **exclusivamente** nos testes de `app/src/test/`.
- O texto-fonte da BLIVRE não é versionado; apenas `app/src/main/assets/corpus.json` (contagens) e o crédito em `THIRD_PARTY_NOTICES.md`/UI.
- Detalhes de proveniência, licença e reprodução estão em [dataset.md](dataset.md) e [corpus-generator.md](corpus-generator.md).
