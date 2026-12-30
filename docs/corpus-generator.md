# Gerador local de contagens por versículo

`tools/generate_dataset.py` usa somente a biblioteca padrão do Python. Recebe uma fonte JSON estruturada local e um manifesto separado com os limites de capítulos e versículos. O manifesto precisa listar os 66 IDs estáveis na ordem canônica; seus limites são a referência explícita para cobertura e validação. O repositório não fornece contagens de limites nem uma fonte de tradução.

O campo `text` da fonte é separado por whitespace para contar palavras. O texto não é copiado para a saída. Erros não mostram texto de entrada; a saída JSON compacta contém apenas versão do schema, livro, ordem, capítulo, versículo e contagem positiva.

## Executar a fixture sintética

```sh
python3 tools/generate_dataset.py \
  --input tools/tests/fixtures/synthetic-test-only.json \
  --manifest tools/tests/fixtures/synthetic-test-only-manifest.json \
  --output /tmp/peregrinus-synthetic-corpus.json
```

O comando deve imprimir apenas o caminho de saída. O JSON contém 66 livros, cada qual com uma entrada sintética de capítulo e versículo. Tanto a fonte quanto o manifesto da fixture declaram que os valores são inventados para teste; eles não representam cânon, ARA ou outra tradução e não devem ser usados no produto.

Para uma fonte autorizada, forneça localmente um manifesto completo cujos limites tenham procedência apropriada e use caminhos locais para os dois arquivos de entrada. Mantenha ambos fora do Git quando sua licença ou permissão não autorizar redistribuição. A execução não acessa a rede. O caminho de saída precisa ser diferente dos caminhos da fonte e do manifesto, inclusive quando caminhos ou symlinks resolvem para o mesmo arquivo. Uma saída existente só é substituída depois de validação completa e escrita temporária bem-sucedida no mesmo diretório.

## Validar

```sh
python3 -m unittest discover -s tools/tests
```

O teste cobre ordem e quantidade de IDs, cobertura integral contra o manifesto de fixture, limites, duplicatas, entrada vazia/inválida, determinismo, ausência de texto na saída/logs e preservação do arquivo anterior em erro ou colisão de caminhos.
