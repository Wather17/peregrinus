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

## Política fail-closed na importação

`BackupJsonCodec.validateForImport(...)` mantém o ponto mínimo de injeção `isCorpusVerifiedComplete: (List<BackupCorpusReference>) -> Boolean = DEFAULT_CORPUS_VERIFIED_COMPLETE` (sempre `false` até merge do PR #20 e desbloqueio da issue #3):

- Sem progresso/histórico: permitido sem corpus.
- Com progresso/histórico: exige `corpus_fingerprint`, corpus local presente, verificação positiva de completude/proveniência (`CORPUS_UNVERIFIED` por padrão), correspondência exata do SHA-256 (`FINGERPRINT_MISMATCH`) e todos os ordinais dentro dos limites (`RANGE_OUT_OF_BOUNDS`).
- Após merge do PR #20 (`#8`), substituir a lambda padrão pelo contrato `CorpusCompletenessVerifier` / `UnverifiedCorpusCompletenessVerifier`.

## Camada transacional Room (`LocalBackupRepository` — implementada)

Adições mínimas em `PeregrinusDao` (zero alteração em métodos existentes e zero mudança de schema em `app/schemas/`):

- `getAllReadingEventsInInsertionOrder()` (`ORDER BY id ASC`)
- `insertReadingEvents(events)`
- `clearReadingEvents()`

Regras implementadas em `LocalBackupRepository`:

1. **`exportBackup(isCorpusVerifiedComplete = DEFAULT_CORPUS_VERIFIED_COMPLETE)`:** executa dentro de `database.withTransaction` para gerar snapshot consistente:
   - Sem histórico/progresso permite backup somente de plano/vazio (`corpus_fingerprint = null`) sem exigir corpus ou chamar `isCorpusVerifiedComplete`.
   - Com histórico/progresso (incluindo apenas eventos revertidos) **falha fechado** (`CORPUS_UNVERIFIED` por padrão até PR `#20`/`#3`) sem produzir JSON, exige corpus local (`CORPUS_REQUIRED`), calcula o SHA-256 das referências, valida limites de **todos** os eventos (inclusive revertidos) e `completed_ranges` armazenados (`INVALID_VALUE`/`RANGE_OUT_OF_BOUNDS`) e verifica coerência entre `completed_ranges` e eventos ativos (`INCOHERENT_RANGES`).
   - **Semântica de ordem:** exporta `reading_events` na ordem original de inserção (`ORDER BY id ASC`), **sem** exportar IDs de banco nem reordenar por `read_epoch_day`/`recorded_at_epoch_millis`. Isso preserva a semântica de `undoLastEvent()` (`ORDER BY id DESC LIMIT 1`) mesmo quando um evento retroativo foi inserido por último, mantendo a exibição cronológica por data na UI (`observeReadingEvents()`).
2. **`importBackup(rawJson, confirmOverwriteExisting = false, isCorpusVerifiedComplete = DEFAULT_CORPUS_VERIFIED_COMPLETE)`:**
   - Decodifica estritamente (`BackupJsonCodec.decode`) **antes** da transação.
   - Dentro da **mesma** `database.withTransaction`:
     - Exige `confirmOverwriteExisting = true` quando houver histórico/progresso existente (para backup com progresso) ou quando substituir um plano existente (`OVERWRITE_CONFIRMATION_REQUIRED`).
     - Revalida contra o corpus vivo usando `isCorpusVerifiedComplete` (padrão fail-closed `{ false }` até PR `#20`/`#3`) e SHA-256 das referências.
     - Backup **somente de plano ou vazio** **nunca** apaga `reading_events` ou `completed_ranges` existentes (`historyPreserved = true`).
     - Com progresso/histórico validado: atualiza `reading_plans` (se `plan != null`), substitui `reading_events` inserindo **exatamente na ordem da lista JSON** (sem sort/dedup que altere a posição semântica; novos IDs gerados automaticamente preservam a ordem para `undoLastEvent`) e reconstrói `completed_ranges` deterministicamente com `RangeNormalizer.normalize`.
     - Qualquer falha no meio da transação executa rollback completo e retorna `STORAGE_ERROR`.
   - Não altera preferências do `DataStore` (fora do escopo do backup v1).

## Desenho SAF sem permissão ampla (pendente)

- Exportar: `ActivityResultContracts.CreateDocument("application/json")` → gravar exclusivamente na `Uri` escolhida via `ContentResolver.openOutputStream(uri)`.
- Importar: `ActivityResultContracts.OpenDocument()` com `arrayOf("application/json")` → ler exclusivamente da `Uri` escolhida via `ContentResolver.openInputStream(uri)`.
- Não declarar `READ_EXTERNAL_STORAGE`, `WRITE_EXTERNAL_STORAGE` nem `MANAGE_EXTERNAL_STORAGE`.

## Pendente após merge dos PRs #20 (`#8`) e #21 (`#7`)

1. Substituir `DEFAULT_CORPUS_VERIFIED_COMPLETE` pelo `CorpusCompletenessVerifier` / `UnverifiedCorpusCompletenessVerifier` do PR `#20`.
2. Conectar ações Exportar/Importar com **SAF** e diálogo explícito de confirmação na aba **Plano**, e linkar `docs/backup.md` em `docs/README.md`.

## Estado da validação

- Testes puros Kotlin/JUnit (`BackupJsonCodecTest` e `RangeNormalizerTest`) executados com Kotlin 1.9.22 + JUnit 4.13.2 pré-instalados e fixtures sintéticas (zero rede/Gradle, zero ARA).
- `BackupRepositoryIntegrationTest` (Robolectric/Room, incluindo rollback real via trigger SQLite), `lintDebug` e `assembleDebug` estão **NOT RUN** no AGY Remote (`HTTP/2 429` no Maven Central).
