# Gerador local de contagens por versículo

`tools/generate_dataset.py` usa somente a biblioteca padrão do Python. Recebe uma fonte JSON estruturada local e um manifesto separado com os limites de capítulos e versículos. O manifesto precisa listar os 66 IDs estáveis na ordem canônica; seus limites são a referência explícita para cobertura e validação. O repositório não versiona a fonte de texto; versiona apenas o corpus derivado de contagens.

O campo `text` da fonte é separado por whitespace para contar palavras. O texto não é copiado para a saída. Erros não mostram texto de entrada; a saída JSON compacta contém apenas versão do schema, livro, ordem, capítulo, versículo e contagem positiva.

## Preparar a fonte oficial BLIVRE N4

`tools/prepare_blivre_source.py` converte o VPL oficial `bliv-n4_vpl.txt` (release 2018.2.0) para os dois arquivos locais esperados pelo gerador:

```sh
python3 tools/prepare_blivre_source.py \
  --vpl /tmp/opencode/blivre/bliv-n4_vpl.txt \
  --source-output /tmp/opencode/blivre/source.json \
  --manifest-output /tmp/opencode/blivre/manifest.json
```

Os dois arquivos de saída contêm texto bíblico e devem permanecer **fora do Git**. O script valida 66 livros, 1.189 capítulos, 31.102 versículos, ordem canônica e contiguidade; nunca imprime texto em erros.

## Gerar o corpus versionado

```sh
python3 tools/generate_dataset.py \
  --input /tmp/opencode/blivre/source.json \
  --manifest /tmp/opencode/blivre/manifest.json \
  --output app/src/main/assets/corpus.json
```

O resultado atual tem 66 livros, 1.189 capítulos, 31.102 versículos e 697.247 palavras. As 15 referências marcadas com `—` na N4 entram como 1 palavra. A saída deve ser byte-idêntica em execuções repetidas (SHA-256 `a368a0d1f592c207800541751431eb564ea70ef0aa66b8337a02a226fe866061`).

## Executar a fixture sintética

```sh
python3 tools/generate_dataset.py \
  --input tools/tests/fixtures/synthetic-test-only.json \
  --manifest tools/tests/fixtures/synthetic-test-only-manifest.json \
  --output /tmp/peregrinus-synthetic-corpus.json
```

O comando deve imprimir apenas o caminho de saída. O JSON contém 66 livros, cada qual com uma entrada sintética de capítulo e versículo. Tanto a fonte quanto o manifesto da fixture declaram que os valores são inventados para teste; eles não representam cânon, BLIVRE ou outra tradução e não devem ser usados no produto.

## Regras de segurança

A execução não acessa a rede. O caminho de saída precisa ser diferente dos caminhos da fonte e do manifesto, inclusive quando caminhos ou symlinks resolvem para o mesmo arquivo. Uma saída existente só é substituída depois de validação completa e escrita temporária bem-sucedida no mesmo diretório.

## Validar

```sh
python3 -m unittest discover -s tools/tests
```

Os testes cobrem preparação VPL, ordem e quantidade de IDs, cobertura integral contra o manifesto, limites, duplicatas, entrada vazia/inválida, determinismo, ausência de texto na saída/logs e preservação do arquivo anterior em erro ou colisão de caminhos.
