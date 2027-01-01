# Backup local (exportação e importação JSON v1)

Este documento descreve a parte desacoplada da issue #9 (`data/export`), preparada sem alterar `ReadingRepository`, o schema Room (`app/schemas/`), `MainActivity.kt` ou as branches dos PRs #20 (`#8`) e #21 (`#7`).

## Schema JSON v1 (`schema_version = 1`)

O formato contém **exclusivamente** configuração do plano, histórico mínimo de leitura, intervalos normalizados e o fingerprint SHA-256 opcional das referências canônicas. **Nunca** inclui texto bíblico, contagens de palavras (`word_count`) ou PII.

```json
{
  "schema_version": 1,
  "corpus_fingerprint": "<sha256-hex-64-chars | null>",
  "plan": {
    "start_epoch_day": 19786,
    "end_epoch_day": 20088,
    "schedule_mode": "WEEKLY",
    "reading_days_mask": 21,
    "cycle_pattern": null,
    "cycle_anchor_epoch_day": null,
    "words_per_minute": 200,
    "daily_word_limit": 3000,
    "margin_fraction": 0.15,
    "updated_at_epoch_millis": 1000
  },
  "reading_events": [],
  "completed_ranges": []
}
```

### Limites e validação estrita (`BackupJsonCodec`)

- Tamanho máximo verificado **antes** do parse: `2 MiB` UTF-8 (`MAX_BACKUP_BYTES`), `100_000` eventos, `100_000` intervalos e profundidade máxima `8`.
- Rejeita **campos desconhecidos** (ex.: `text`, `word_count`, e-mail), **chaves duplicadas**, **tipos incorretos** (ex.: boolean/float/string para inteiro), **JSON malformado/lixo residual/vírgula final**, **versões futuras** (`FUTURE_VERSION`) e **valores inválidos** de plano ou eventos.
- **Coerência obrigatória:** `completed_ranges` deve estar ordenado, sem sobreposição/adjacência e ser **idêntico** à união normalizada dos eventos ativos (`reverted = false`) em `reading_events`.

## Fingerprint determinístico das referências (`CorpusReferenceFingerprint`)

Quando há qualquer evento (inclusive revertido) ou intervalo concluído, `corpus_fingerprint` é obrigatório:

- Hash **SHA-256 hexadecimal minúsculo (64 caracteres)** calculado sobre UTF-8:
  ```text
  peregrinus-corpus-refs-v1\n
  <ordinal>\t<bookId>\t<bookOrder>\t<chapter>\t<verse>\n
  ```
- Não inclui texto bíblico nem `word_count`, permitindo correções de contagem de palavras sem quebrar compatibilidade quando as referências canônicas forem idênticas.
- Backup **apenas de plano** (ou vazio) é permitido sem corpus (`corpus_fingerprint = null`).

## Política fail-closed (verificador compartilhado `#20`)

`LocalBackupRepository` usa o contrato compartilhado `CorpusCompletenessVerifier` (default fail-closed `UnverifiedCorpusCompletenessVerifier`; produção injeta `BlivreCorpusCompletenessVerifier` via `PeregrinusContainer`), avaliando diretamente as entidades `CorpusVerseEntity` vivas dentro da transação Room — sem duplicar lógica de verificação. `BackupJsonCodec.validateForImport(...)` mantém o ponto de injeção puro (sem dependência Android) para testes isolados do codec.

- Sem progresso/histórico: permitido sem corpus.
- Com progresso/histórico: exige `corpus_fingerprint`, corpus local presente, verificação positiva de completude/proveniência (`CORPUS_UNVERIFIED` quando não verificado), correspondência exata do SHA-256 (`FINGERPRINT_MISMATCH`) e todos os ordinais dentro dos limites (`RANGE_OUT_OF_BOUNDS`).

## Camada transacional Room (`LocalBackupRepository` — implementada)

Adições mínimas em `PeregrinusDao` (zero alteração em métodos existentes e zero mudança de schema em `app/schemas/`):

- `getAllReadingEventsInInsertionOrder()` (`ORDER BY id ASC`)
- `insertReadingEvents(events)`
- `clearReadingEvents()`

Regras implementadas em `LocalBackupRepository`:

1. **`exportBackup(completenessVerifier = UnverifiedCorpusCompletenessVerifier)`:** executa dentro de `database.withTransaction` para gerar snapshot consistente:
   - Sem histórico/progresso permite backup somente de plano/vazio (`corpus_fingerprint = null`) sem exigir corpus ou chamar `completenessVerifier`.
   - Com histórico/progresso (incluindo apenas eventos revertidos) **falha fechado** (`CORPUS_UNVERIFIED` por padrão até `#3`) sem produzir JSON, exige corpus local (`CORPUS_REQUIRED`), calcula o SHA-256 das referências, valida limites de **todos** os eventos (inclusive revertidos) e `completed_ranges` armazenados (`INVALID_VALUE`/`RANGE_OUT_OF_BOUNDS`) e verifica coerência entre `completed_ranges` e eventos ativos (`INCOHERENT_RANGES`).
   - **Semântica de ordem:** exporta `reading_events` na ordem original de inserção (`ORDER BY id ASC`), **sem** exportar IDs de banco nem reordenar por `read_epoch_day`/`recorded_at_epoch_millis`. Isso preserva a semântica de `undoLastEvent()` (`ORDER BY id DESC LIMIT 1`) mesmo quando um evento retroativo foi inserido por último, mantendo a exibição cronológica por data na UI (`observeReadingEvents()`).
2. **`importBackup(rawJson, confirmOverwriteExisting = false, completenessVerifier = UnverifiedCorpusCompletenessVerifier)`:**
   - Decodifica estritamente (`BackupJsonCodec.decode`) **antes** da transação.
   - Dentro da **mesma** `database.withTransaction`:
     - Exige `confirmOverwriteExisting = true` quando houver histórico/progresso existente (para backup com progresso) ou quando substituir um plano existente (`OVERWRITE_CONFIRMATION_REQUIRED`).
     - Revalida contra as entidades `CorpusVerseEntity` vivas usando `completenessVerifier` (uma única avaliação) e SHA-256 das referências.
     - Backup **somente de plano ou vazio** **nunca** apaga `reading_events` ou `completed_ranges` existentes (`historyPreserved = true`).
     - Com progresso/histórico validado: atualiza `reading_plans` (se `plan != null`), substitui `reading_events` inserindo **exatamente na ordem da lista JSON** (sem sort/dedup que altere a posição semântica; novos IDs gerados automaticamente preservam a ordem para `undoLastEvent`) e reconstrói `completed_ranges` deterministicamente com `RangeNormalizer.normalize`.
     - Qualquer falha no meio da transação executa rollback completo e retorna `STORAGE_ERROR`.
   - Não altera preferências do `DataStore` (fora do escopo do backup v1).

## Adapter SAF e integração na aba Plano (`BackupActionsSection`)

- **`PeregrinusContainer.localBackupRepository`:** instancia `LocalBackupRepository(database)` reutilizando o único `PeregrinusDatabase` do processo (zero nova instância de banco).
- **`BackupStreamIo`:** lê em blocos com teto estrito de `2 MiB` (`MAX_BACKUP_BYTES`) **antes** de alocar/exceder o stream (no máximo `maxBytes + 1` byte de sonda), decodifica/codifica UTF-8 em modo estrito (`CodingErrorAction.REPORT`, rejeitando sequências inválidas sem caractere substituto) e mapeia `IOException` para `STORAGE_ERROR`.
- **`BackupActionsStateHolder`:** guarda `isBusy` (bloqueia double-submit em export/import/confirmação), feedback de loading/sucesso/erro e `pendingImport` contendo exatamente o `rawJson` já lido/validado — confirmar substituição **nunca** reabre outra URI nem perde o payload; cancelar limpa sem gravar nada.
- **`BackupActionsSection` / `BackupActionsContent`:** usa `ActivityResultContracts.CreateDocument("application/json")` e `ActivityResultContracts.OpenDocument()` (`arrayOf("application/json")`), acessando exclusivamente a `Uri` escolhida pelo usuário via `ContentResolver` (nenhuma permissão ampla no `AndroidManifest.xml`), com `contentDescription` no indicador de progresso e `LiveRegionMode.Polite` no feedback. Na exportação, o arquivo de saída só é aberto após `exportBackup` retornar `Success`.
- **Coerência pós-importação:** conectada no slot `trailingContent` de `PlanConfigScreen` dentro de `PlanRoute` (`MainActivity.kt`), preservando **Hoje**, **Progresso** e a guarda de corrida `draftRevision`/`submittedRevision` do `#19`. Quando `summary.planUpdated == true`, `PlanConfigStateHolder.onExternalPlanImported(...)` sincroniza os campos do formulário com o plano recém-importado e incrementa `draftRevision` para proteger contra saves antigos em voo.

## Integração com o corpus BLIVRE (`#3`)

1. `MainActivity` carrega o corpus BLIVRE verificado e injeta `BlivreCorpusCompletenessVerifier` em `BackupActionsSection`; o default continua fail-closed (`UnverifiedCorpusCompletenessVerifier`).

## Estado da validação

- Testes puros Kotlin/JUnit (`RangeNormalizerTest`, `BackupJsonCodecTest`, `BackupStreamIoTest`, `BackupActionsStateHolderTest`, `PlanConfigStateHolderTest`) executados localmente e na CI com fixtures sintéticas.
- `BackupRepositoryIntegrationTest`, `BackupActionsComposeTest`, `PeregrinusAppTest` (Room/Robolectric/Compose), `lintDebug` e `assembleDebug` executados localmente e na CI.
