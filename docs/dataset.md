# Origem, limites e licença do dataset

## Política de dados bíblicos

O Peregrinus **não** incorpora, distribui nem armazena texto bíblico no aplicativo ou no repositório. O dataset versionado contém exclusivamente:

- identificador estável do livro (`book_id`),
- ordem canônica (`canonical_order`, cânon protestante de 66 livros),
- capítulo (`chapter`),
- versículo (`verse`),
- contagem de palavras (`word_count`).

## Estado atual: Bíblia Livre (BLIVRE) N4

A fonte oficial do dataset é a **Bíblia Livre (BLIVRE) 2018.2.0, variante N4** (Novo Testamento baseado em Nestle 1904, texto crítico), atualizada da tradução de João Ferreira de Almeida de 1819.

- **Autores:** Diego Santos, Mario Sérgio e Marco Teles
- **Copyright:** © 2018 Diego Santos, Mario Sérgio e Marco Teles — http://sites.google.com/site/biblialivre/ - fevereiro de 2018
- **Licença:** Creative Commons Atribuição 3.0 Brasil (CC BY 3.0 BR) — https://creativecommons.org/licenses/by/3.0/br/
- **Fonte oficial:** https://github.com/blivre/BibliaLivre/releases/tag/2018.2.0 (`bliv-n4_vpl.zip`)
- **Licença original:** https://github.com/blivre/BibliaLivre/blob/master/LICENCA.md
- **Atribuição e avisos:** `THIRD_PARTY_NOTICES.md`; a atribuição também é exibida na aba **Plano** do app.

O texto-fonte permanece **fora do Git** (por exemplo em `/tmp/opencode/blivre/` ou `/private-data/`). O repositório versiona apenas o corpus derivado `app/src/main/assets/corpus.json` (66 livros, 1.189 capítulos, 31.102 versículos, 697.247 palavras), com metadados e contagens, sem texto.

### Limites e decisões

- A ARA (Almeida Revista e Atualizada, © SBB) é obra protegida e **não** é baixada nem processada por este repositório.
- Quem lê na ARA (ou em outra tradução) usando as contagens da BLIVRE tem uma **aproximação**: a diferença tende a ser pequena no agregado por capítulo/livro, mas pode ser perceptível em versículos isolados. A BLIVRE N4 usa texto crítico no Novo Testamento, linha próxima da ARA.
- A licença **CC BY 3.0 BR** exige crédito aos autores e indicação de modificação; não exige ShareAlike. O código sob **MIT** e o corpus derivado sob **CC BY** são compatíveis, desde que o corpus não seja apresentado como MIT e o crédito seja preservado.
- 15 referências marcadas com `—` na N4 (versículos ausentes do texto crítico) recebem `word_count = 1` para satisfazer o schema positivo (`word_count >= 1`).

### Checksums verificados

- `bliv-n4_vpl.zip`: `676e8d1efea3f576f1ae716fc0b3b7b37085c3d59c5e72daaea409ae083968e5`
- `bliv-n4_vpl.txt`: `a87a783de516ade9fa5c9101c0d5648f9b16f5d08cbf453e914c5ab9517e6665`
- `app/src/main/assets/corpus.json`: `a368a0d1f592c207800541751431eb564ea70ef0aa66b8337a02a226fe866061`
- Fingerprint canônico verificado pelo app: `005c9562ce049df4ea067c23d32bb3f39cdba48d1f633164d94bbc2b5b87e7e1`

## Como reproduzir a geração offline

Baixe o release oficial `bliv-n4_vpl.zip` em diretório local fora do Git e extraia `bliv-n4_vpl.txt`. Depois, a partir da raiz do repositório:

```sh
python3 tools/prepare_blivre_source.py \
  --vpl /tmp/opencode/blivre/bliv-n4_vpl.txt \
  --source-output /tmp/opencode/blivre/source.json \
  --manifest-output /tmp/opencode/blivre/manifest.json

python3 tools/generate_dataset.py \
  --input /tmp/opencode/blivre/source.json \
  --manifest /tmp/opencode/blivre/manifest.json \
  --output app/src/main/assets/corpus.json

python3 -m unittest discover -s tools/tests
```

O primeiro comando valida os 66 códigos de livro, a ordem canônica, a contiguidade de capítulos/versículos e os totais oficiais (1.189 capítulos; 31.102 versículos), e grava os arquivos locais de entrada. O gerador não acessa a rede, não copia texto para a saída e falha sem substituir a saída existente. O `corpus.json` é compacto, determinístico e contém apenas `schema_version`, livros, capítulos, versículos e `word_count`.

## Carregamento e verificação no app

Na inicialização, `MainActivity` chama `PeregrinusContainer.ensureBundledCorpusLoaded()`. `BundledCorpus.ensureImported` lê `assets/corpus.json`, valida schema/estrutura e o fingerprint SHA-256 canônico esperado, importa para Room (`ReadingRepository.replaceCorpus`) e preserva histórico compatível. Em seguida, o container injeta `BlivreCorpusCompletenessVerifier` em Hoje, Progresso, Plano e Backup. Se o asset estiver ausente, malformado ou divergente, o app permanece fail-closed (sem percentuais, recomendações ou gravação de leitura).

## Testes

- `tools/tests/test_prepare_blivre_source.py`: parser VPL, ordem/limites, rejeição de gaps/duplicatas/texto vazio e colisão de caminhos.
- `tools/tests/test_generate_dataset.py`: contrato do gerador, cobertura, determinismo e ausência de texto.
- `app/src/test/java/org/peregrinus/app/data/BundledCorpusIntegrationTest.kt`: importa o asset real em Room, confere 66 livros, 1.189 capítulos, 31.102 versículos, ordem canônica, fingerprint, idempotência com histórico e falha fechada para corpus adulterado/sintético/malformado.
