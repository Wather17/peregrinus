# Progresso por livro, histórico e estimativa

Este documento descreve a parte desacoplada da issue #8 (`feature/progress`), preparada sem alterar as branches dos PRs #16 (#4), #17 (#5) e #19 (#6).

## Estado indisponível (sem corpus ou incompleto)

- Se o corpus estiver vazio (`MISSING`), explicitamente incompleto (`corpusComplete = false`) ou contiver dados/intervalos inválidos, `ProgressCalculator.calculate(...)` retorna `ProgressSnapshot.Unavailable`.
- Nenhum percentual, contagem de fixture ou estimativa é exibido nesse estado; não há afirmação sobre dados ARA reais enquanto a issue #3 estiver bloqueada.

## Métricas e agregações

- **Percentual total:** `totalReadWords / totalWords` (sempre ponderado por palavras, nunca por quantidade de capítulos ou versículos).
- **Dupla contagem:** intervalos de eventos ativos (`reverted = false`) são normalizados antes da contagem (`normalizeRanges`).
- **Estado por capítulo:**
  - `UNREAD` (`Não lido`): 0 versículos lidos.
  - `PARTIAL` (`Parcial`): ao menos 1 versículo lido, mas menos que o total do capítulo (inclusive leituras com lacunas).
  - `COMPLETED` (`Lido`): todos os versículos do capítulo lidos.
- **Acessibilidade:** a tela `ProgressScreen` sempre exibe o estado textual (`Não lido`, `Parcial`, `Lido`) e descrições semânticas (`contentDescription`), sem depender apenas de cor.

## Histórico de leitura

- Ordenado pela **data real de leitura** (`readEpochDay` decrescente), com desempate por `recordedAtEpochMillis` e `eventId`.
- Eventos com `readEpochDay` anterior à data local derivada de `recordedAtEpochMillis` são marcados como `isRetroactive = true` e exibidos com `(Retroativo)`. O bridge/rota usa `ZoneId.systemDefault()` por padrão; o cálculo puro aceita uma zona explícita e usa UTC determinística por padrão.
- Eventos revertidos (`reverted = true`) são excluídos do histórico ativo, dos totais e da estimativa.
- Exibe apenas referências canônicas (`bookId cap:vers–cap:vers`), nunca texto bíblico.

## Política de estimativa no ritmo real

- **Janela móvel:** `[todayEpochDay - (windowDays - 1), todayEpochDay]`, padrão `30` dias.
- **Deduplicação na estimativa:** cada ordinal lido é creditado uma única vez à **primeira** data ativa cronológica (`readEpochDay`, `recordedAtEpochMillis`, `id`). Assim, registros duplicados em outro dia não inflam o ritmo nem criam dias ativos artificiais.
- **Mínimo de histórico:** exige pelo menos `3` dias distintos com novas palavras dentro da janela (`DEFAULT_MINIMUM_ACTIVE_DAYS = 3`). Abaixo disso, retorna `CompletionEstimate.InsufficientHistory` com a contagem exata de dias disponíveis.
- **Cálculo:** o ritmo ativo para contextualizar leituras é `averageWordsPerActiveDay = windowUniqueWords / activeDaysInWindow`. A previsão de data usa dias corridos: `averageWordsPerCalendarDay = windowUniqueWords / windowDays`; `remainingCalendarDaysEstimate = ceil(remainingWords / averageWordsPerCalendarDay)`; `estimatedCompletionEpochDay = todayEpochDay + remainingCalendarDaysEstimate`. Isso evita tratar dias ativos como dias consecutivos do calendário.
- **Concluído:** quando `remainingWords == 0`, retorna `CompletionEstimate.Complete`.

## Adapter real e rota Compose (após PR #16 e PR #17)

- `ProgressRepositoryBridge`:
  - Converte `CorpusVerseEntity` e `ReadingEventEntity` para os DTOs puros de `ProgressCalculator` (zero mudança de schema Room).
  - `observeProgress(repository, todayEpochDay, ...)` recalcula o `ProgressSnapshot` reativamente a cada emissão de `observeReadingEvents()`, recarregando `getCorpusVerses()` e preservando `CancellationException`.
  - **Contrato explícito de completude/proveniência (`CorpusCompletenessVerifier`):** ter `66` IDs de livros (ex.: 1 linha por livro) **não** prova completude nem autorização ARA. Em produção, `observeProgress` e `ProgressRoute` usam **`UnverifiedCorpusCompletenessVerifier` por padrão** (sempre retorna `false` até a issue `#3` fornecer verificação real com manifesto autorizado). Assim, banco vazio retorna `Unavailable(MISSING)` e qualquer dataset não verificado (inclusive com 66 livros) retorna `Unavailable(INCOMPLETE)` sem percentual nem estimativa.
  - Verificadores/fakes que retornam `true` são permitidos **exclusivamente em testes sintéticos** via injeção explícita (`completenessVerifier`).
  - Reusável pelas telas **Hoje** (`#7`) e **Plano** (`#6`) após merge.
  - Falhas de leitura/banco são convertidas em `Unavailable(INCOMPLETE)` honesto.
- `ProgressRoute(repository = ...)`: conectada na aba **Progresso** de `MainActivity.kt` usando o `PeregrinusContainer.readingRepository` compartilhado (preservando **Plano** e o placeholder de **Hoje** para `#7`), com `LocalDate.now().toEpochDay()` e `UnverifiedCorpusCompletenessVerifier` por padrão.

Pendente apenas após desbloqueio da issue `#3`:

1. Quando a issue `#3` for resolvida pelo mantenedor com fonte ARA autorizada, implementar o `CorpusCompletenessVerifier` real (conferindo manifesto e proveniência verificados) e injetá-lo no composition root (`PeregrinusContainer`).

## Estado da validação

- Testes puros Kotlin/JUnit em `app/src/test/java/org/peregrinus/app/feature/progress/ProgressCalculatorTest.kt` executados com Kotlin 1.9.22 + JUnit 4.13.2 pré-instalados e fixtures sintéticas (zero rede/Gradle, zero ARA).
- `ProgressRepositoryIntegrationTest`, `PeregrinusAppTest` (Robolectric/Compose), compilação Android de `MainActivity.kt` / `ProgressRoute.kt` / `ProgressScreen.kt`, `lintDebug` e `assembleDebug` estão **NOT RUN** no AGY Remote (`HTTP/2 429` no Maven Central).
