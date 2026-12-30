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

## Plano de integração após #16 (#4) e #17 (#5)

Os DTOs `ProgressCorpusVerse` e `ProgressReadingEvent` espelham diretamente `CorpusVerse` (#16) / `CorpusVerseEntity` (#17) e `ReadingEventEntity` (#17).

Pendente para fechar #8 após merge de #16 e #17:

1. Ligar `ProgressScreen` a um `ViewModel` que combine `ReadingRepository.getCorpusVerses()` e `observeReadingEvents()`.
2. Integrar `ProgressScreen` na navegação de `MainActivity.kt` e adicionar testes Compose/Robolectric (`:app:testDebugUnitTest`, `:app:lintDebug`, `:app:assembleDebug`).
3. Linkar `docs/progress.md` em `docs/README.md` (evitado agora para zero conflito com PR #17).

## Estado da validação

- Testes puros Kotlin/JUnit em `app/src/test/java/org/peregrinus/app/feature/progress/ProgressCalculatorTest.kt` executados com Kotlin 1.9.22 + JUnit 4.13.2 pré-instalados e fixtures sintéticas (zero rede/Gradle, zero ARA).
- Compilação Compose de `ProgressScreen.kt`, `lintDebug` e `assembleDebug` estão **NOT RUN** no AGY Remote (`HTTP/2 429` no Maven Central).
