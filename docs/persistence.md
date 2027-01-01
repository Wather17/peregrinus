# Persistência local (Room e DataStore)

O Peregrinus persiste dados exclusivamente no dispositivo, sem conta, backend ou permissão de rede.

## Tabelas Room (versão 1)

| Tabela | Propósito | Observações |
| :--- | :--- | :--- |
| `corpus_verses` | Metadados e contagem de palavras por versículo | Índices únicos em `(book_id, chapter, verse)` e `(book_order, chapter, verse)`. Nunca armazena texto bíblico. |
| `reading_plans` | Configuração ativa do plano (`id = 1`) | Datas salvas como `epoch_day: Long` para compatibilidade com `minSdk = 23` sem exigir `java.time` (API 26+). Suporta `WEEKLY` (bitmask 7 dias) e `CYCLIC` (padrão `'0'/'1'` + data-âncora). |
| `completed_ranges` | Intervalos inclusivos normalizados | Sem sobreposição ou adjacência; leituras duplicadas não contam duas vezes. |
| `reading_events` | Histórico mínimo de leitura | Permite data retroativa (`read_epoch_day`) e desfazer sem perda (`reverted = true` seguido de reconstrução transacional de `completed_ranges`). |

## Exportação de schema e migrações

- `app/build.gradle.kts` configura `ksp { arg("room.schemaLocation", "$projectDir/schemas") }`.
- `PeregrinusDatabase` usa `exportSchema = true` e mantém `MIGRATIONS` explícito (sem `fallbackToDestructiveMigration()`).
- Ao evoluir `version`, adicione a `Migration(n, n + 1)` correspondente e versione o JSON gerado em `app/schemas/`.

## Integridade na substituição do corpus (`replaceCorpus`)

- Valida ordinais contíguos a partir de `0`, correspondência unívoca entre `book_order` e `book_id` e ordenação estritamente crescente por `(book_order, chapter, verse)`.
- Dentro da mesma transação Room (`withTransaction`), se houver qualquer registro em `reading_events` (inclusive revertidos) ou `completed_ranges`, a substituição só é aceita quando o tamanho total e todo mapeamento `ordinal -> (book_id, book_order, chapter, verse)` permanecem idênticos (permitindo apenas atualização de `word_count` sem deslocar histórico ou progresso).
- Entradas menores, maiores, fora de ordem ou remapeadas são rejeitadas antes de alterar qualquer tabela, preservando plano, corpus, intervalos e eventos.

## Preferências (DataStore)

`UserPreferencesStore` armazena apenas opções simples de interface (`theme_mode` e `show_estimated_time`) em `peregrinus_preferences`.

## Validação

```sh
./gradlew --no-daemon --max-workers=1 :app:testDebugUnitTest
./gradlew --no-daemon --max-workers=1 :app:lintDebug
```

Os testes em `app/src/test/java/org/peregrinus/app/data/` usam corpus sintético para regras unitárias e o corpus BLIVRE versionado (somente contagens, sem texto) para integração do carregamento e fingerprint.
