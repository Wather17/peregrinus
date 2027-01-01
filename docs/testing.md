# Estratégia de validação, estado dos testes e roteiro manual

Este documento registra o estado honesto dos testes do MVP, separando o que foi **executado**, o que está **preparado** e o que **não é observável** em Robolectric/CI (exigindo `adb`/dispositivo físico).

> Fixtures utilizadas nos testes são **exclusivamente sintéticas**. A fonte ARA real (`#3`) permanece bloqueada; em produção o app usa `UnverifiedCorpusCompletenessVerifier` (fail-closed).

## Gates da CI (`Android CI`)

Workflow definido em `.github/workflows/android-ci.yml`:

1. `python3 -m unittest discover -s tools/tests`
2. Confirma ausência de `$HOME/.android/debug.keystore`
3. `./gradlew --no-daemon --max-workers=1 :app:testDebugUnitTest :app:lintDebug :app:assembleDebug`
4. Verifica integridade (`unzip -t`), ausência de assinatura (`apksigner verify` deve falhar) e ausência de `META-INF/*.RSA|DSA|EC|SF|MF` em `app/build/outputs/apk/debug/app-debug-unsigned.apk`
5. Publica `peregrinus-debug-apk` por 7 dias

## Matriz de testes

| Suíte | Escopo | Status verificado | Gate responsável |
| :--- | :--- | :--- | :--- |
| `AdaptivePlannerTest`, `ReadingScheduleTest`, `AdaptivePlannerScheduleTest`, `PlanConfigStateHolderTest`, `ProgressCalculatorTest`, `TodayLogicTest`, `TodayPlanPresenterTest`, `RangeNormalizerTest` | Regras puras de planejamento, calendário 12×36, progresso ponderado, hoje e normalização | **Executado** (JVM local e CI) | Local / GitHub Actions |
| `MvpJourneyTest` (`app/src/test/java/org/peregrinus/app/journey/`) | Jornada integrada Compose/Robolectric com rotas e repositórios reais, Room/DataStore em arquivo (reopen offline), no-corpus padrão, recálculo, progresso ponderado, `DEADLINE_PASSED`/`COMPLETE`, **export/import via `LocalBackupRepository` + `BackupStreamIo` + rollback**, tema escuro, `fontScale = 1.5f` e rótulos semânticos | **Executado: 6/6 passaram** (incluídos na suíte Android com 130/130 testes totais) | Local / GitHub Actions |
| `PeregrinusAppTest`, `TodayRepositoryIntegrationTest`, `PlanPersistenceIntegrationTest`, `ProgressRepositoryIntegrationTest`, `ReadingRepositoryIntegrationTest`, `BackupRepositoryIntegrationTest`, `BackupActionsComposeTest` | Testes existentes Room/DataStore/Compose/Backup | **Executados**: suíte total com `MvpJourneyTest` teve 130/130 | Local / GitHub Actions |
| Instrumentação (`connectedDebugAndroidTest` / `adb`) | Dispositivo real / emulador Android | **Não executado** (sem emulador/dispositivo neste ambiente) | Validação manual futura |

## Estado verificado dos gates

| Referência | Escopo | Resultado verificado |
| :--- | :--- | :--- |
| **`main` (`bee038e`, após PR `#23` / `#10`)** | Jornada MVP offline + acessibilidade + infraestrutura de CI | **130/130** testes Android + **10/10** Python + `lintDebug` + `assembleDebug` unsigned; CI `Android CI` verde |
| **Workflow `Android CI` (GitHub Actions)** | CI remota | **Ativo**; execução verde no PR `#23` (`run 53061764740`) |
| **Build local** | Validação reproduzível em JDK 21 / Android SDK 36 | Mesmos 130 testes, lint, build unsigned e verificação `apksigner`/`unzip` verdes |
| **Instrumentação (`connectedDebugAndroidTest` / `adb`)** | Emulador / dispositivo físico | **Não executado** (sem `adb`/dispositivo) |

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

## Limitações conhecidas e o que Robolectric/CI não comprovam

- **Dataset ARA (`#3`):** bloqueado por autorização/licença. Nenhum teste atual valida contagens ARA reais; o app permanece fail-closed em produção.
- **Dispositivo físico:** testes Robolectric/Compose **não comprovam** e **não devem ser reportados como validação** de:
  - **TalkBack / leitores de tela reais:** ordem efetiva de foco auditivo, anúncios de `liveRegion` e gestos de acessibilidade.
  - **SAF nativo (`CreateDocument`/`OpenDocument`):** seletor de arquivos real do Android, permissões de URI concedidas pelo sistema e provedores OEM/nuvem. Em `MvpJourneyTest`, a E/S é exercitada sobre streams de arquivo via `BackupStreamIo`, **não** via activity nativa SAF.
  - **Renderização real em hardware:** cortes de tela (notch/cutouts), barras do sistema, teclados IME reais, fontes OEM e `fontScale` além do cálculo lógico de `Density`.
  - **Ciclo de vida real Android / ART:** `minSdk 23` em runtime com `coreLibraryDesugaring`, morte de processo pelo SO, Doze/restrições de bateria e tempo real de quadros.

## Roteiro para teste manual

> Não instale nem distribua APK sem assinatura em contexto de produção; para instalar manualmente no seu aparelho, assine externamente com sua própria keystore fora do repositório (ver [build.md](build.md)). **Não** use nem busque texto ARA sem permissão/licença verificada.

1. **Estado inicial sem corpus (fail-closed):**
   - Abra **Hoje** → confirme estado *"Dataset indisponível"* (sem `%`, sem recomendações, sem botão de registro).
   - Abra **Progresso** → confirme *"Progresso indisponível"* (sem `%`).
   - Abra **Plano** → confirme aviso *"Nenhum dataset de leitura carregado"*.
2. **Plano e preferências offline:**
   - Em **Plano**, informe data inicial/final válidas, teste recorrência semanal e o preset **12×36**, ajuste limite diário/margem e salve.
   - Alterne tema (**Sistema** / **Claro** / **Escuro**) e *"Mostrar tempo estimado"*.
   - Feche completamente o app e reabra em modo avião → confirme que plano e preferências persistiram.
3. **Backup local JSON via SAF (somente plano sem corpus):**
   - Em **Plano → Backup local (JSON)**, toque em **Exportar backup**, escolha um local no seletor nativo SAF e confirme feedback de sucesso.
   - Inspecione o `.json` salvo e confirme que **não** contém texto bíblico nem `word_count`.
   - Altere uma data no plano, salve, e toque em **Importar backup** selecionando o arquivo salvo:
     - confirme que o diálogo **Confirmar importação** aparece;
     - toque em **Cancelar** e confirme que o plano atual **não** mudou;
     - repita, toque em **Confirmar importação** e confirme que os campos do plano voltaram ao valor do backup.
   - Teste cancelar o seletor SAF e confirme feedback neutro sem crash.
4. **Acessibilidade e legibilidade:**
   - Aumente o tamanho da fonte do sistema e alterne entre tema claro e escuro; confira rolagem e ausência de sobreposição nas três abas.
   - Se possível, teste navegação básica com **TalkBack** nos botões **Salvar plano**, **Exportar backup** e **Importar backup**.
5. **Preparação legal legítima para `#3`:**
   - Antes de qualquer geração de dataset real, confirme formalmente a licença/autorização da fonte ARA e dos limites de capítulos/versículos. Mantenha os arquivos fora do Git e use `tools/generate_dataset.py` conforme [dataset.md](dataset.md).

## Notas de escopo e fixtures

- Nenhum provider fake ou flag de teste foi exposto em produção; o verificador sintético é injetado **exclusivamente** nos testes de `app/src/test/`.
- A fonte ARA real (`#3`) permanece bloqueada; nenhuma contagem bíblica real ou texto bíblico é usado.
- `docs/testing.md` está linkado em `docs/README.md`.
