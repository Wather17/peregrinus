# Avisos de terceiros

## Código do aplicativo

O código-fonte do Peregrinus é distribuído sob a licença **MIT** (ver `LICENSE`).

## Dataset de contagens de palavras — Bíblia Livre (BLIVRE)

O arquivo `app/src/main/assets/corpus.json` é uma **obra derivada** da Bíblia Livre (BLIVRE): contém exclusivamente metadados canônicos e contagens de palavras por versículo, sem texto bíblico. Ele **não** é relicenciado sob MIT; permanece sob a licença da obra original.

- **Obra original:** Bíblia Livre (BLIVRE), atualizada da tradução de João Ferreira de Almeida de 1819
- **Edição/versão:** 2018.2.0, variante **N4** (Novo Testamento baseado em Nestle 1904, texto crítico)
- **Autores:** Diego Santos, Mario Sérgio e Marco Teles
- **Copyright:** © 2018 Diego Santos, Mario Sérgio e Marco Teles — http://sites.google.com/site/biblialivre/ - fevereiro de 2018
- **Licença:** Creative Commons Atribuição 3.0 Brasil (CC BY 3.0 BR) — https://creativecommons.org/licenses/by/3.0/br/
- **Fonte oficial:** https://github.com/blivre/BibliaLivre/releases/tag/2018.2.0 (`bliv-n4_vpl.zip`)
- **Arquivo de licença original:** https://github.com/blivre/BibliaLivre/blob/master/LICENCA.md

### Crédito e modificação

> Bíblia Livre (BLIVRE), Copyright © 2018 Diego Santos, Mario Sérgio e Marco Teles, http://sites.google.com/site/biblialivre/ - fevereiro de 2018. Licença Creative Commons Atribuição 3.0 Brasil (http://creativecommons.org/licenses/by/3.0/br/). Obra derivada modificada para o Peregrinus: contagem de palavras por versículo (`word_count`), sem armazenar nem distribuir o texto bíblico. 15 referências marcadas com `—` na N4 foram contabilizadas como 1 palavra para cumprir o schema positivo.

### Integridade da geração

- `bliv-n4_vpl.zip` SHA-256: `676e8d1efea3f576f1ae716fc0b3b7b37085c3d59c5e72daaea409ae083968e5`
- `bliv-n4_vpl.txt` SHA-256: `a87a783de516ade9fa5c9101c0d5648f9b16f5d08cbf453e914c5ab9517e6665`
- `app/src/main/assets/corpus.json` SHA-256: `a368a0d1f592c207800541751431eb564ea70ef0aa66b8337a02a226fe866061`
- Fingerprint canônico verificado pelo app (SHA-256 sobre `ordinal\tbook_id\tbook_order\tchapter\tverse\tword_count\n`): `005c9562ce049df4ea067c23d32bb3f39cdba48d1f633164d94bbc2b5b87e7e1`

O texto-fonte da BLIVRE não é versionado neste repositório; apenas o corpus derivado de contagens é armazenado em `app/src/main/assets/corpus.json`.

## ARA (Almeida Revista e Atualizada)

A ARA é obra protegida por direitos autorais da Sociedade Bíblica do Brasil (SBB) e **não** é usada, baixada ou processada por este repositório.
