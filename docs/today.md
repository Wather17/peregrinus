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

## Plano de integração após #16 (#4), #17 (#5) e #19 (#6)

Não há persistência nem motor de planejamento reimplementados neste PR. Pendente para fechar #7:

1. Criar `ViewModel` que combine `ReadingRepository` (`getCorpusVerses`, `observePlan`, `observeCompletedRanges`, `observeReadingEvents`, `recordReading`, `undoEvent`), `UserPreferencesStore` (`showEstimatedTime`) e `AdaptivePlanner` (`#16`).
2. Adaptar `TodayRecommendedSegment` diretamente de `PlannedReading` preservando múltiplas faixas por data.
3. Ligar `TodayScreen` na navegação de `MainActivity.kt`, adicionar testes Compose/Robolectric (`:app:testDebugUnitTest`, `:app:lintDebug`, `:app:assembleDebug`) e linkar `docs/today.md` em `docs/README.md`.

## Estado da validação

- Testes puros Kotlin/JUnit em `app/src/test/java/org/peregrinus/app/feature/today/TodayLogicTest.kt` executados com Kotlin 1.9.22 + JUnit 4.13.2 pré-instalados e fixtures sintéticas (zero rede/Gradle, zero ARA).
- Compilação Compose de `TodayScreen.kt`, `lintDebug` e `assembleDebug` estão **NOT RUN** no AGY Remote (`HTTP/2 429` no Maven Central).
