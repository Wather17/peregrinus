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
- Eventos com `readEpochDay < recordedEpochDay` (em UTC) são marcados como `isRetroactive = true` e exibidos com `(Retroativo)`.
- Eventos revertidos (`reverted = true`) são excluídos do histórico ativo, dos totais e da estimativa.
- Exibe apenas referências canônicas (`bookId cap:vers–cap:vers`), nunca texto bíblico.

## Política de estimativa no ritmo real

- **Janela móvel:** `[todayEpochDay - (windowDays - 1), todayEpochDay]`, padrão `30` dias.
- **Deduplicação na estimativa:** cada ordinal lido é creditado uma única vez à **primeira** data ativa cronológica (`readEpochDay`, `recordedAtEpochMillis`, `id`). Assim, registros duplicados em outro dia não inflam o ritmo nem criam dias ativos artificiais.
- **Mínimo de histórico:** exige pelo menos `3` dias distintos com novas palavras dentro da janela (`DEFAULT_MINIMUM_ACTIVE_DAYS = 3`). Abaixo disso, retorna `CompletionEstimate.InsufficientHistory` com a contagem exata de dias disponíveis.
- **Cálculo:** `averageWordsPerActiveDay = windowUniqueWords / activeDaysInWindow`; `remainingDaysEstimate = ceil(remainingWords / averageWordsPerActiveDay)`; `estimatedCompletionEpochDay = todayEpochDay + remainingDaysEstimate`.
- **Concluído:** quando `remainingWords == 0`, retorna `CompletionEstimate.Complete`.

## Adapter real e rota Compose (após PR #16 e PR #17)

- `ProgressRepositoryBridge`:
  - Converte `CorpusVerseEntity` e `ReadingEventEntity` para os DTOs puros de `ProgressCalculator` (zero mudança de schema Room).
  - `observeProgress(repository, todayEpochDay, ...)` recalcula o `ProgressSnapshot` reativamente a cada emissão de `observeReadingEvents()`, recarregando `getCorpusVerses()` e preservando `CancellationException`.
  - **Verificação conservadora de completude:** `isCompleteCanonicalCorpus` exige os `66` livros canônicos (`bookOrder` `1..66`). Um corpus vazio retorna `Unavailable(MISSING)` e um subconjunto parcial retorna `Unavailable(INCOMPLETE)` sem percentual fictício.
  - Falhas de leitura/banco são convertidas em `Unavailable(INCOMPLETE)` honesto.
- `ProgressRoute(repository = ...)`: rota Compose reutilizável que recebe `ReadingRepository` por parâmetro (pronta para `PeregrinusContainer.readingRepository` após merge do PR #19) e usa `LocalDate.now().toEpochDay()` por padrão.

Pendente após merge do PR #19 (`#6`):

1. Conectar `ProgressRoute(repository = container.readingRepository)` na aba **Progresso** de `MainActivity.kt`.
2. Linkar `docs/progress.md` em `docs/README.md` (mantido fora agora para evitar conflito com PR #19).

## Estado da validação

- Testes puros Kotlin/JUnit em `app/src/test/java/org/peregrinus/app/feature/progress/ProgressCalculatorTest.kt` executados com Kotlin 1.9.22 + JUnit 4.13.2 pré-instalados e fixtures sintéticas (zero rede/Gradle, zero ARA).
- `ProgressRepositoryIntegrationTest` (Robolectric/Room), compilação Compose de `ProgressRoute.kt` / `ProgressScreen.kt`, `lintDebug` e `assembleDebug` estão **NOT RUN** no AGY Remote (`HTTP/2 429` no Maven Central).
