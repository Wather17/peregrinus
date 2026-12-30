# Tela Hoje (recomendação e registro)

Este documento descreve a parte desacoplada da issue #7 (`feature/today`), preparada sem alterar as branches dos PRs #16 (#4), #17 (#5), #19 (#6) e #20 (#8).

## Estados explícitos

| Estado | Comportamento |
| :--- | :--- |
| `NO_CORPUS` | Dataset ausente ou incompleto: oculta métricas, progresso, estimativas e formulário de registro (zero recomendação fictícia, sem alegação ARA). |
| `NO_PLAN` | Exibe progresso real do corpus carregado (se houver) e orienta configurar o plano na aba Plano. |
| `ACTIVE` | Mostra aviso discreto se `recalculated = true`, progresso geral, esforço (`palavras` + `~min` se `showEstimatedTime = true`) e checklist preservando **todas** as múltiplas faixas não contíguas da data. |
| `REST_DAY` | Dia de folga (sem culpa/penalidade), informando a próxima data agendada quando disponível. |
| `NO_READING_DAYS` | Nenhum dia disponível selecionado para a janela atual. |
| `OVER_LIMIT` | Distingue versículo maior que o limite (`minimumDailyWordLimit != null`, sem prazo enganoso) de excesso resolvível por prazo (`suggestedEndEpochDay`). |
| `DEADLINE_PASSED` | Indica recálculo discreto sem acumular atrasos, exibindo o próximo dia válido e o novo prazo viável sugerido. |
| `COMPLETE` | Confirma conclusão do corpus disponível, sem gamificação/streaks. |

## Registro adicional / retroativo e não inflação

- Permite registrar leitura por intervalo canônico (`livro`, `capítulo`, `versículo` inicial e final opcional) e data real (`AAAA-MM-DD`).
- **Validações obrigatórias:**
  - Corpus completo carregado.
  - Data válida ISO `AAAA-MM-DD` (incluindo anos bissextos) e **datas futuras explicitamente proibidas** (`readEpochDay > todayEpochDay`).
  - Referências existentes no corpus e em ordem canônica (`endOrdinal >= startOrdinal`).
- **Não inflar progresso:** `TodayLogic.validateManualReading` calcula `newlyReadWords` e `alreadyReadWords` contra os intervalos já normalizados; leituras totalmente duplicadas informam que o progresso não foi alterado.
- **Desfazer:** `TodayUndoBanner` carrega `eventId` compatível com `ReadingRepository.undoEvent(eventId: Long): Boolean` (PR #17).

## Adapter real e rota Compose (após PR #16, #17 e #19)

- `TodayPlanPresenter`: reutiliza diretamente `AdaptivePlanner.plan(..., schedule = plan.schedule, ...)` e `AdaptivePlanner.normalize(...)` sem duplicar lógica:
  - Respeita `plan.startEpochDay`: se `todayEpochDay < plan.startEpochDay`, não emite recomendações antes do início (exibe `REST_DAY` com próxima data válida em `[start, end]`, ou `NO_READING_DAYS` se a janela futura não tiver dias válidos).
  - Suporta calendário semanal e cíclico **12×36** exato, múltiplas faixas não contíguas por data, folga (`REST_DAY`), prazo vencido (`DEADLINE_PASSED` com recálculo discreto), `OVER_LIMIT` (distinguindo `minimumDailyWordLimit` sem prazo enganoso de `suggestedEndEpochDay`) e `COMPLETE`.
- `TodayRepositoryBridge`:
  - Combina reativamente `ReadingRepository.observePlan()`, `observeCompletedRanges()`, `observeReadingEvents()` e `UserPreferencesStore.preferences` (`showEstimatedTime`), convertendo `ReadingPlanEntity` via `toPlanConfiguration()` (`#19`).
  - `recordSegment` e `recordManualReading` validam limites, datas futuras proibidas e não duplicam registros (`AlreadyRead` não insere nova linha em `reading_events`).
  - `undoEvent(eventId)` delega a `ReadingRepository.undoEvent(eventId)` e recomputa o plano automaticamente.
  - **Fail-closed compartilhado (`#20`):** usa `CorpusCompletenessVerifier` com default `UnverifiedCorpusCompletenessVerifier` (`false` até `#3`); tanto `observeTodayState` quanto `recordSegment` e `recordManualReading` bloqueiam leitura/gravação quando o corpus não está verificado.
- `TodayRoute(repository, preferencesStore, ...)`: rota Compose conectada na aba **Hoje** de `MainActivity.kt` usando o `PeregrinusContainer` único (preservando **Plano** e **Progresso**), com:
  - resolução da data atual no fuso horário local do dispositivo (`zoneId = ZoneId.systemDefault()`, sem UTC fixo) via `TodayRepositoryBridge.localEpochDay(clockMillis(), zoneId)`;
  - proteção contra double-submit, `draftRevision` contra corrida entre digitação e salvamento assíncrono e preservação de `CancellationException`.

Alinhamento mínimo em **Plano** (`#6`):

- `PlanRepositoryBridge.hasLoadedCorpus(repository, completenessVerifier = UnverifiedCorpusCompletenessVerifier)` passou a usar o mesmo verificador fail-closed compartilhado de `#20`, evitando sinalizar corpus disponível sem comprovação.

Pendente após desbloqueio de `#3`:

1. Quando `#3` for resolvida com fonte ARA autorizada, injetar o verificador real no composition root (`PeregrinusContainer`).

## Estado da validação

- Testes puros Kotlin/JUnit (`TodayLogicTest`, `TodayPlanPresenterTest` e suítes de `#4`/`#6`) executados com Kotlin 1.9.22 + JUnit 4.13.2 pré-instalados e fixtures sintéticas (zero rede/Gradle, zero ARA).
- `TodayRepositoryIntegrationTest`, `PlanPersistenceIntegrationTest`, `PeregrinusAppTest` (Compose/Robolectric), `lintDebug` e `assembleDebug` estão **NOT RUN** no AGY Remote (`HTTP/2 429` no Maven Central).
