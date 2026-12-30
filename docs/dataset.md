# Origem, limites e licença do dataset

## Política de dados bíblicos

O Peregrinus **não** incorpora, distribui nem armazena texto bíblico no aplicativo ou no repositório. A especificação ([PRODUCT_SPEC.md](PRODUCT_SPEC.md)) prevê exclusivamente um dataset estático contendo:

- identificador estável do livro (`book_id`),
- ordem canônica (`canonical_order`, cânon protestante de 66 livros),
- capítulo (`chapter`),
- versículo (`verse`),
- contagem de palavras (`word_count`).

## Estado atual da base ARA

- **Bloqueado por autorização humana (issue #3):** nenhuma fonte oficial ARA foi licenciada, baixada, copiada ou processada neste repositório.
- Não substitua silenciosamente a ARA por outra tradução nem invente contagens reais.
- Até que a issue #3 seja desbloqueada pelo mantenedor com uma fonte local autorizada, **todos os testes e fixtures usam exclusivamente dados sintéticos rotulados** (não representam contagens reais nem o texto ARA).

## Contrato e gerador offline (issue #2 / PR #13)

O contrato JSON v1 e o gerador offline em Python stdlib ficam em `tools/` (PR #13, pendente de integração):

- Schema: `tools/corpus_schema.json`
- Gerador: `tools/generate_dataset.py`
- Testes sintéticos: `python3 -m unittest discover -s tools/tests`
