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

## Desenho da importação em transação única (pendente)

Ao integrar com `ReadingRepository`:

1. Ler bytes da URI selecionada respeitando o limite `MAX_BACKUP_BYTES` (interromper leitura se ultrapassar).
2. Executar `BackupJsonCodec.decode(...)` fora do banco.
3. Em `database.withTransaction`:
   - Carregar `corpus_verses` atuais e executar `BackupJsonCodec.validateForImport(...)` com o verificador real.
   - Se falhar, abortar antes de qualquer escrita (estado anterior 100% preservado).
   - Se válido: substituir `reading_plans` (se `plan != null`), limpar e reinserir `reading_events` e substituir `completed_ranges` pela união normalizada — tudo na mesma transação atômica (rollback automático em qualquer erro).

## Desenho SAF sem permissão ampla (pendente)

- Exportar: `ActivityResultContracts.CreateDocument("application/json")` → gravar exclusivamente na `Uri` escolhida via `ContentResolver.openOutputStream(uri)`.
- Importar: `ActivityResultContracts.OpenDocument()` com `arrayOf("application/json")` → ler exclusivamente da `Uri` escolhida via `ContentResolver.openInputStream(uri)`.
- Não declarar `READ_EXTERNAL_STORAGE`, `WRITE_EXTERNAL_STORAGE` nem `MANAGE_EXTERNAL_STORAGE`.

## Estado da validação

- Testes puros Kotlin/JUnit em `app/src/test/java/org/peregrinus/app/data/export/BackupJsonCodecTest.kt` executados com Kotlin 1.9.22 + JUnit 4.13.2 pré-instalados e fixtures sintéticas (zero rede/Gradle, zero ARA).
- Integração transacional com `ReadingRepository`, UI/SAF na aba **Plano**, `lintDebug` e `assembleDebug` estão **NOT RUN** no AGY Remote (`HTTP/2 429` no Maven Central) e pendentes após merge dos PRs #20 (`#8`) e #21 (`#7`).
