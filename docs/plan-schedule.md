# Configuração do plano e escala 12×36

Este documento descreve a parte desacoplada da issue #6 (`feature/plan`), preparada sem alterar as branches dos PRs #16 (#4) e #17 (#5).

## Modelo de calendário e recorrência

Para manter compatibilidade com `minSdk = 23` mesmo antes do merge do PR #16 (`coreLibraryDesugaring`), o módulo usa `epochDay: Long` puro (`IsoEpochDate`, conversão ISO `AAAA-MM-DD` com validação exata de anos bissextos).

### Modo semanal (`WEEKLY`)

- Bitmask de 7 bits alinhado ao dia da semana ISO: bit `0` (`1`) = segunda-feira até bit `6` (`64`) = domingo.
- `readingDaysMask` deve estar em `1..127` (pelo menos um dia selecionado).
- `cyclePattern` e `cycleAnchorEpochDay` permanecem `null` no contrato persistido.

### Modo cíclico (`CYCLIC`) e escala 12×36

- `pattern`: string composta apenas por `'1'` (dia de leitura) e `'0'` (dia de folga), contendo pelo menos um `'1'`.
- `anchorEpochDay`: data-âncora (`AAAA-MM-DD`). O padrão repete simetricamente antes e depois da âncora usando módulo não negativo.
- **Presets 12×36 (`ReadingSchedule.shift12x36`):**
  - Lê no dia de plantão: `pattern = "10"`.
  - Lê no dia de folga: `pattern = "01"`.

Exemplo com âncora `2024-03-04`:

| Data | Offset | `"10"` (plantão) | `"01"` (folga) |
| :--- | ---: | :---: | :---: |
| `2024-03-02` | `-2` | leitura | folga |
| `2024-03-03` | `-1` | folga | leitura |
| `2024-03-04` | `0` | leitura | folga |
| `2024-03-05` | `+1` | folga | leitura |
| `2024-03-06` | `+2` | leitura | folga |

## Validação e preservação do plano

- `PlanFormState` diferencia claramente **nenhum plano salvo** (`savedConfig == null`) de **rascunho inválido** (`errors.isNotEmpty()`).
- Entradas inválidas (data malformada, `2023-02-29`, fim < início, zero dias selecionados, padrão cíclico inválido, velocidade/limite ≤ 0, margem fora de `0..90%` ou não finita) geram mensagens por campo e **nunca apagam `savedConfig`**.
- `corpusLoaded` inicia como `false`: sem corpus verificado a tela exibe aviso honesto de que não há dataset carregado; com o corpus BLIVRE empacotado (`#3`), o container injeta `BlivreCorpusCompletenessVerifier` e o aviso desaparece após a importação verificada.

## Integração com `AdaptivePlanner` (concluída após PR #16)

`AdaptivePlanner` agora expõe uma sobrecarga compatível `plan(..., schedule: ReadingSchedule, ...)` (mantendo intacta a assinatura existente `readingDays: Set<DayOfWeek>`):

- Semanal (`ReadingSchedule.Weekly`) produz o mesmo resultado da sobrecarga `Set<DayOfWeek>`.
- Cíclico (`ReadingSchedule.Cyclic` e `ReadingSchedule.shift12x36`) usa exatamente `schedule.isReadingDay(date.toEpochDay())` em **agendamento ativo, dias de folga, prazo vencido (`DEADLINE_PASSED`), `NO_READING_DAYS` e sugestão de prazo viável (`suggestedEndDate`)**, sem aproximação semanal e preservando simetria antes e depois da data-âncora.
- `coreLibraryDesugaring` (`com.android.tools:desugar_jdk_libs:2.1.5`) já está habilitado em `main` (`6325b26`). `IsoEpochDate` é preservado por compatibilidade e possui teste direto de paridade com `java.time.LocalDate`.

## Integração com persistência e navegação (concluída após PR #17)

- `PeregrinusContainer`: instância única por processo de `PeregrinusDatabase`, `ReadingRepository` e `UserPreferencesStore`, compartilhável com as futuras telas **Hoje** (`#7`) e **Progresso** (`#8`) sem criar cópias por tela.
- `PlanPersistenceMapper`: conversão bidirecional exata entre `PlanConfiguration` e `ReadingPlanEntity` (`WEEKLY` com `cyclePattern = null` e `cycleAnchorEpochDay = null`; `CYCLIC` com `readingDaysMask = 0`, `cyclePattern` `'0'/'1'` e `cycleAnchorEpochDay`).
- `PlanConfigStateHolder`: controlador de estado puro que hidrata o plano salvo, preserva rascunhos não salvos durante emissões do banco, rejeita entradas inválidas antes de chamar `savePlan` e mantém `savedConfig` intacto em erro de validação ou persistência.
- `PlanRepositoryBridge`: conecta a aba **Plano** a `ReadingRepository.observePlan()`, `getCorpusVerses().isNotEmpty()` e `savePlan()` (que altera apenas `reading_plans`, preservando `completed_ranges` e `reading_events`), além de `UserPreferencesStore` (`themeMode` e `showEstimatedTime`).
- `MainActivity`: integra **exclusivamente** a aba **Plano** e aplica `ThemeMode` em `PeregrinusTheme`; as abas **Hoje** e **Progresso** permanecem preservadas para `#7` e `#8`.
- **No-corpus honesto:** sem corpus verificado, `corpusLoaded = false` e a tela exibe aviso explícito sem simular progresso; com o corpus BLIVRE N4 verificado, a atribuição aparece no rodapé da aba Plano.

## Estado da validação

- Testes puros Kotlin/JUnit (`AdaptivePlannerTest`, `ReadingScheduleTest`, `AdaptivePlannerScheduleTest` e `PlanConfigStateHolderTest`) executados localmente e na CI.
- `PlanPersistenceIntegrationTest`, `PeregrinusAppTest` (Robolectric/Compose), compilação Android, `lintDebug` e `assembleDebug` executados localmente e na CI.
