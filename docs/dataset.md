# Origem, limites e licença do dataset

## Política de dados bíblicos

O Peregrinus **não** incorpora, distribui nem armazena texto bíblico no aplicativo ou no repositório. A especificação ([PRODUCT_SPEC.md](PRODUCT_SPEC.md)) prevê exclusivamente um dataset estático contendo:

- identificador estável do livro (`book_id`),
- ordem canônica (`canonical_order`, cânon protestante de 66 livros),
- capítulo (`chapter`),
- versículo (`verse`),
- contagem de palavras (`word_count`).

Em produção, o aplicativo mantém `UnverifiedCorpusCompletenessVerifier` (fail-closed): mesmo que existam linhas no banco, nenhuma tela exibe porcentagens, recomendações ou permite registrar leitura até que a procedência e a completude do corpus sejam verificadas (`#3`).

## Estado atual da base ARA

- **Bloqueado por autorização humana e verificação legal (`#3`):** nenhuma fonte oficial ARA foi licenciada, baixada, copiada ou processada neste repositório.
- Não substitua silenciosamente a ARA por outra tradução nem invente contagens reais.
- Todos os testes e fixtures do repositório usam exclusivamente dados sintéticos rotulados (`tools/tests/fixtures/synthetic-test-only*.json` e fixtures em `app/src/test/`).

## Como o usuário pode providenciar uma fonte legítima e validar offline

Quando o mantenedor obtiver autorização/licença para usar uma cópia local legítima da ARA (sem publicar texto bíblico):

1. **Verifique a permissão de uso** (termos da editora/titular de direitos) antes de processar a fonte. Não faça scraping nem baixe cópias sem autorização.
2. **Mantenha os arquivos privados fora do Git** (por exemplo, em diretório local externo ou `/private-data/`, já ignorado por `.gitignore`).
3. **Prepare dois arquivos locais compatíveis com `tools/corpus_schema.json`:**
   - entrada JSON estruturada com o campo `text` (lido localmente apenas para contar palavras por whitespace);
   - manifesto JSON separado listando os 66 IDs estáveis em ordem canônica e os limites de capítulos/versículos com procedência verificada.
4. **Execute o gerador offline (`tools/generate_dataset.py`):**

```sh
python3 tools/generate_dataset.py \
  --input /caminho/local/fonte-autorizada.json \
  --manifest /caminho/local/manifesto-verificado.json \
  --output /caminho/local/peregrinus-corpus.json
```

O script não acessa a rede, não copia o texto bíblico para a saída e não exibe texto em mensagens de erro. Veja mais detalhes e o exemplo com fixture sintética em [corpus-generator.md](corpus-generator.md).

## Contrato e testes do gerador offline (integrados em `main` via PR `#13` / `#2`)

- Schema: `tools/corpus_schema.json`
- Gerador: `tools/generate_dataset.py`
- Testes sintéticos: `python3 -m unittest discover -s tools/tests`
